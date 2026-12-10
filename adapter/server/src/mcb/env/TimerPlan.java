package mcb.env;

/**
 * (timer, MCB_TIMER) How many ticks a timer client sends per server tick: a model of a client-side timer module, which runs
 * the client's tick loop faster than 20 per second. Each client tick moves the player once, looks once and sends at most
 * one click; the server and the world (mobs, day/night, block ticks) still tick 20 times a second.
 *
 * Deterministic, no wall clock: virtual time is counted in server ticks. A client tick at multiplier m costs 1/m of a
 * server tick, and a server tick follows the client tick during which the virtual time reaches the next whole tick.
 * Multipliers are at least 1, so at most one server tick follows a client tick.
 *
 * Specs (env MCB_TIMER):
 * <ul>
 * <li>unset, "", "0", "off": no timer (the caller keeps its old code path; {@link #parse} returns null);</li>
 * <li>{@code const:<m>}: a fixed multiplier m &gt;= 1 ({@code const:1} = the timer code path at normal speed);</li>
 * <li>{@code customv2[:boost=<m>x<n>,recharge=<m>x<n>,unit=client|server]}: alternating phases, a boost of n ticks at
 *     multiplier m, then a recharge of n ticks at multiplier m (defaults: boost 12x6, recharge 1.43x2, unit client: the
 *     owner's 9b9t settings, 12-10). unit says whether a phase's tick count is in client ticks (sent ticks) or in server
 *     ticks (virtual time). The adaptive part of the real module is not modelled (see /work/STATUS.md).</li>
 * </ul>
 * This is a description of observed settings, not a copy of any module's code.
 */
public final class TimerPlan {
    public final String spec;
    private final double[] mult;     // multiplier of each phase
    private final double[] len;      // length of each phase, in client ticks (unit client) or server ticks (unit server)
    private final boolean serverUnit;

    private int phase;
    private double inPhase;          // client ticks (unit client) or virtual server ticks (unit server) spent in the phase
    /** Virtual time in server ticks: the whole part is the number of server ticks run so far. */
    private double vtime;
    private long serverTicks, clientTicks;

    private TimerPlan(String spec, double[] mult, double[] len, boolean serverUnit) {
        this.spec = spec; this.mult = mult; this.len = len; this.serverUnit = serverUnit;
        for (double m : mult) if (!(m >= 1.0) || Double.isInfinite(m)) throw new IllegalArgumentException("MCB_TIMER: multiplier must be >= 1: " + spec);
        for (double l : len) if (!(l > 0.0) || Double.isInfinite(l)) throw new IllegalArgumentException("MCB_TIMER: phase length must be > 0: " + spec);
    }

    /** The plan for a spec, or null for "no timer". */
    public static TimerPlan parse(String s) {
        if (s == null) return null;
        s = s.trim();
        if (s.isEmpty() || s.equals("0") || s.equalsIgnoreCase("off")) return null;
        String name = s, args = "";
        int c = s.indexOf(':');
        if (c >= 0) { name = s.substring(0, c); args = s.substring(c + 1); }
        switch (name.toLowerCase()) {
            case "const": {
                double m = Double.parseDouble(args);
                return new TimerPlan(s, new double[] {m}, new double[] {1}, false);
            }
            case "customv2": {
                double bm = 12.0, bn = 6, rm = 1.43, rn = 2;
                boolean server = false;
                for (String kv : args.split(",")) {
                    kv = kv.trim();
                    if (kv.isEmpty()) continue;
                    int e = kv.indexOf('=');
                    if (e < 0) throw new IllegalArgumentException("MCB_TIMER: expected key=value: " + kv);
                    String k = kv.substring(0, e).trim(), v = kv.substring(e + 1).trim();
                    switch (k) {
                        case "boost": { double[] p = pair(v); bm = p[0]; bn = p[1]; break; }
                        case "recharge": { double[] p = pair(v); rm = p[0]; rn = p[1]; break; }
                        case "unit": {
                            if (v.equals("server")) server = true;
                            else if (!v.equals("client")) throw new IllegalArgumentException("MCB_TIMER: unit is client or server: " + v);
                            break;
                        }
                        default: throw new IllegalArgumentException("MCB_TIMER: unknown key " + k);
                    }
                }
                return new TimerPlan(s, new double[] {bm, rm}, new double[] {bn, rn}, server);
            }
            default: throw new IllegalArgumentException("MCB_TIMER: unknown timer " + s);
        }
    }

    private static double[] pair(String v) {
        int x = v.indexOf('x');
        if (x < 0) throw new IllegalArgumentException("MCB_TIMER: expected <mult>x<ticks>: " + v);
        return new double[] {Double.parseDouble(v.substring(0, x)), Double.parseDouble(v.substring(x + 1))};
    }

    /** The multiplier in effect for the next client tick. */
    public double multiplier() { return mult[phase]; }

    /**
     * Counts one client tick. True if a server tick follows it (the virtual time reached the next whole server tick
     * during this client tick); the caller then runs exactly one server tick.
     */
    public boolean clientTick() {
        double m = mult[phase];
        double cost = 1.0 / m;
        long before = (long) Math.floor(vtime);
        vtime += cost;
        clientTicks++;
        inPhase += serverUnit ? cost : 1.0;
        if (inPhase >= len[phase] - 1e-9) { inPhase = Math.max(0, inPhase - len[phase]); phase = (phase + 1) % mult.length; }
        boolean server = (long) Math.floor(vtime + 1e-9) > before;
        if (server) { serverTicks++; vtime = Math.max(vtime, serverTicks); }
        return server;
    }

    /** Virtual wall time in ms since the start (server ticks x 50): the clock the client mod's break pacing reads. */
    public double nowMs() { return vtime * 50.0; }

    public long serverTicks() { return serverTicks; }
    public long clientTicks() { return clientTicks; }

    /** Client ticks per server tick over one full cycle of the phases (the long-run speed). */
    public double meanSpeed() {
        double client = 0, server = 0;
        for (int i = 0; i < mult.length; i++) {
            if (serverUnit) { server += len[i]; client += len[i] * mult[i]; }
            else { client += len[i]; server += len[i] / mult[i]; }
        }
        return client / server;
    }

    @Override public String toString() { return spec; }
}
