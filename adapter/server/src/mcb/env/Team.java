package mcb.env;

import java.util.ArrayList;
import java.util.concurrent.locks.LockSupport;

/**
 * (multibot experiment) Several bots in one world, in lock step: each bot's planner runs on a thread of its own, but
 * only one thread runs at any time. A bot's {@link BotClient#tick()} does its client part (keys, clicks, physics),
 * then hands the turn to the next bot; after the last bot of a round the server ticks once. So one round = one game
 * tick, as with real players on one server, and the run is deterministic.
 */
public final class Team {
    private final Env env;
    final ArrayList<BotClient> members = new ArrayList<>();
    private final ArrayList<Thread> threads = new ArrayList<>();
    private volatile BotClient turn;
    public long rounds;

    public Team(Env env) { this.env = env; }

    // The game checks that the world is touched only from its main thread (else it hands the work to that thread
    // and waits: a deadlock here). Only one bot thread runs at a time, so the turn's thread becomes the main thread.
    private static java.lang.reflect.Field fServer, fChunks, fLevel, fPackets;
    private void own(Thread t) {
        try {
            if (fServer == null) {
                fServer = net.minecraft.server.MinecraftServer.class.getDeclaredField("serverThread"); fServer.setAccessible(true);
                fChunks = net.minecraft.server.level.ServerChunkCache.class.getDeclaredField("mainThread"); fChunks.setAccessible(true);
                fLevel = net.minecraft.world.level.Level.class.getDeclaredField("thread"); fLevel.setAccessible(true);
                fPackets = net.minecraft.network.PacketProcessor.class.getDeclaredField("runningThread"); fPackets.setAccessible(true);
            }
            fServer.set(env.server, t);
            fPackets.set(env.server.packetProcessor(), t);
            for (net.minecraft.server.level.ServerLevel l : env.server.getAllLevels()) { fLevel.set(l, t); fChunks.set(l.getChunkSource(), t); }
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }
    private void handTo(BotClient n) { own(n.thread); turn = n; LockSupport.unpark(n.thread); }

    public void add(BotClient c) { members.add(c); c.team = this; }

    /** Runs body.accept(k) for every member k on its own thread, in lock step; returns when all are done. */
    public void run(java.util.function.IntConsumer body) throws InterruptedException {
        java.util.List<BotClient> all = new ArrayList<>(members);
        for (int k = 0; k < all.size(); k++) {
            final int kk = k;
            final BotClient me = all.get(k);
            Thread t = new Thread(() -> {
                while (turn != me) LockSupport.park(this);
                try { body.accept(kk); }
                finally { leave(me); }
            }, "bot" + k);
            me.thread = t;
            threads.add(t);
        }
        Thread main = Thread.currentThread();
        for (Thread t : threads) t.start();
        handTo(all.get(0));
        try { for (Thread t : threads) t.join(); } finally { own(main); }
    }

    private java.util.List<net.minecraft.server.level.ServerPlayer> players() {
        ArrayList<net.minecraft.server.level.ServerPlayer> ps = new ArrayList<>(members.size());
        for (BotClient c : members) ps.add(c.player);
        return ps;
    }

    /** Called by a member's tick in place of the server tick. */
    void endTurn(BotClient me) {
        int k = members.indexOf(me);
        int next = k + 1;
        if (next >= members.size()) { env.tickTeam(players()); rounds++; next = 0; }
        BotClient n = members.get(next);
        if (n == me) return;
        handTo(n);
        while (turn != me) LockSupport.park(this);
    }

    /** A member is done (its planner returned): it leaves the rotation. */
    private void leave(BotClient me) {
        int k = members.indexOf(me);
        members.remove(k);
        me.team = null;
        if (members.isEmpty()) { turn = null; return; }
        if (k < members.size()) { handTo(members.get(k)); return; }
        // the server tick may throw (a build that is stopped): the turn goes on all the same, else the others wait for ever
        try { env.tickTeam(players()); rounds++; } finally { handTo(members.get(0)); }
    }
}
