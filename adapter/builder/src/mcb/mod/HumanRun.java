package mcb.mod;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.stream.Stream;
import mcb.build.Judge;
import mcb.build.Site;
import mcb.env.Env;
import mcb.schem.Schem;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Human mode: the same site the bot gets (the box cleared to air over grass, the same supply chests filled the same
 * way, the same world rules), but no bot - the player builds. The player starts where the bot starts, in survival
 * with an empty inventory; the clock is server ticks (it stops while a singleplayer game is paused, like the bot's).
 * If ServerReplay is installed, a chunk recording of the box runs from start to finish and is moved to
 * {@code replay_recordings/human-<schematic>__<PASS|FAIL|GAVEUP>__<date>.mcpr} next to the bot's replays. The run ends
 * by itself when the judge sees the build perfect (nothing missing, wrong or left behind), or with {@code /mcb done}.
 * Every run adds a row to {@code mcb-human-results.tsv} in the game folder.
 */
public final class HumanRun {
    /** Where every human run goes: the site record-build --repeatable uses for the bot, so the two line up. */
    static final int OX = 64, OY = -60, OZ = 64;
    static final int CHECK_EVERY = 100;

    static HumanRun current;

    final MinecraftServer server;
    final ServerLevel level;
    final Job layout;
    final String player;
    final long startTick;
    final String recName;
    final LocalDateTime started = LocalDateTime.now();
    Site site;

    private HumanRun(MinecraftServer server, ServerLevel level, Job layout, String player, long startTick, String recName) {
        this.server = server; this.level = level; this.layout = layout; this.player = player; this.startTick = startTick; this.recName = recName;
    }

    long ticks() { return server.getTickCount() - startTick; }

    static boolean replayInstalled() {
        try { return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("server-replay"); }
        catch (Throwable t) { return false; }
    }

    private static void run(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    /** Sets up the site for {@code name} and starts the clock (and the recording). */
    static String start(CommandSourceStack src, java.nio.file.Path file, Schem schem) {
        String fileName = file.getFileName().toString();
        ServerPlayer p = src.getPlayer();
        if (p == null) return "[mcb] human mode needs a player (run it in game)";
        if (Job.current != null) return "[mcb] the bot is building (" + Job.current.name + "); /mcb stop first";
        MinecraftServer server = src.getServer();
        ServerLevel level = server.overworld();
        if (current != null) finish(current, "GAVEUP", src);
        Job layout = new Job(server, level, fileName, schem, OX, OY, OZ, m -> { });
        if (!layout.fits()) return "[mcb] " + fileName + " does not fit in this world's height from y " + OY;
        layout.applyWorldRules();
        long cleared = layout.clearBox();
        Site site = new Site(layout.target, OX, OY, OZ);
        mcb.env.Depot.setUp(new Env(server, level, () -> { }), site, layout.scaffoldCount, layout.towerCount);
        String who = p.getScoreboardName();
        run(server, "time set noon");
        run(server, "gamemode survival " + who);
        run(server, "clear " + who);
        run(server, "effect clear " + who);
        // the bot's start: in front of the build's corner, beside the chest rows, facing the build (south)
        run(server, String.format("execute in minecraft:overworld run tp %s %.1f %d %.1f 0 0", who, OX + 0.5, OY, OZ - 2 + 0.5));
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
        String rec = null;
        if (replayInstalled()) {
            int cx0 = (layout.bx0 >> 4) - 1, cz0 = (layout.bz0 >> 4) - 1, cx1 = (layout.bx1 >> 4) + 1, cz1 = (layout.bz1 >> 4) + 1;
            rec = "Chunks (" + cx0 + ", " + cz0 + ") to (" + cx1 + ", " + cz1 + ")";
            run(server, "replay stop chunks named \"" + rec + "\"");   // a run that never finished (world quit) - ends its recording
            run(server, "replay start chunks from " + cx0 + " " + cz0 + " to " + cx1 + " " + cz1);
        }
        boolean overlay = LitematicaHook.available();
        if (overlay) LitematicaHook.show(file.toAbsolutePath(), fileName, OX, OY, OZ, schem.offX, schem.offY, schem.offZ);
        HumanRun h = new HumanRun(server, level, layout, who, server.getTickCount(), rec);
        h.site = site;
        current = h;
        return "[mcb] GO: " + fileName + " - " + layout.target.blocks + " blocks, " + site.stock.size() + " stacks in the chests ("
            + cleared + " blocks cleared). Clock is running" + (rec != null ? ", recording" : " (no ServerReplay: not recording)")
            + (overlay ? ". Litematica shows the build as a ghost overlay" : "")
            + ". It ends by itself when the build is perfect; /mcb done to end it now, /mcb status for progress.";
    }

    Judge.Result judge() { return Judge.judge(layout.target, site.snapshot(mcb.mc.Convert.view(level)), new mcb.mc.GameSurvival(level)); }

    private static final java.util.Set<java.util.UUID> greeted = new java.util.HashSet<>();
    private static long autotestAt = -1;

    /** New players get the build menu once they are in; -Dmcb.autotest=<schematic> runs one short human run (testing). */
    private static void greet(MinecraftServer server) {
        if (server.getTickCount() % 20 != 0) return;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (!greeted.add(p.getUUID())) continue;
            server.getCommands().performPrefixedCommand(p.createCommandSourceStack(), "mcb menu");
            String auto = System.getProperty("mcb.autotest");
            if (auto != null && autotestAt < 0) {
                autotestAt = server.getTickCount() + 600;
                server.getCommands().performPrefixedCommand(p.createCommandSourceStack(), "mcb human " + auto);
            }
        }
        if (autotestAt > 0 && server.getTickCount() >= autotestAt && current != null) {
            autotestAt = 0;
            finish(current, null, null);
        }
    }

    /**
     * The builds and the human run of a world that was left (singleplayer: each world has a server of its own) are over. No command may ask about
     * them: judging reads blocks, and a level hands that to its own server's thread, which has ended, and waits for it for good - the new world
     * stood still then. (No command comes before the new server's first tick: nobody has joined yet.)
     */
    static void leaveOtherWorlds(MinecraftServer server) {
        if (Job.current != null && Job.current.server != server) Job.current = null;
        if (Job.queued != null && Job.queued.server != server) Job.queued = null;
        if (Job.last != null && Job.last.server != server) Job.last = null;
        HumanRun h = current;
        if (h == null || h.server == server) return;
        current = null;
        h.row("GAVEUP", h.ticks(), null, "");
    }

    /** After every server tick (the mixin): ends the run once the build is perfect. */
    public static void afterTick(MinecraftServer server) {
        leaveOtherWorlds(server);
        greet(server);
        HumanRun h = current;
        if (h == null) return;
        long t = h.ticks();
        if (t <= 0 || t % CHECK_EVERY != 0) return;
        Judge.Result r = h.judge();
        if (r.missing == 0 && r.wrong == 0 && r.leftover == 0) finish(h, null, null);
    }

    /** Ends the run: judge, row in the results file, recording stopped and moved next to the bot's replays. */
    static void finish(HumanRun h, String forced, CommandSourceStack src) {
        if (current == h) current = null;
        long t = h.ticks();
        Judge.Result r = h.judge();
        String verdict = forced != null ? forced : (r.pass ? "PASS" : "FAIL");
        String msg = String.format("[mcb] %s: %s in %d ticks (%.1f min of game time) - %d of %d sections fail; missing %d, wrong %d, left behind %d.",
            h.layout.name, verdict, t, t / 1200.0, r.failedSections, r.sections, r.missing, r.wrong, r.leftover);
        h.server.getPlayerList().broadcastSystemMessage(Component.literal(msg), false);
        String stem = h.layout.name.replaceAll("\\.(schem|litematic|nbt|schematic)$", "");
        String date = h.started.format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm"));
        String replay = h.recName != null ? "human-" + stem + "__" + verdict + "__" + date + ".mcpr" : "";
        Path game = h.server.getServerDirectory();
        h.row(verdict, t, r, replay);
        if (h.recName != null) {
            long stopMs = System.currentTimeMillis();
            run(h.server, "replay stop chunks named \"" + h.recName + "\"");
            Path dir = game.resolve("recordings").resolve("chunks").resolve(h.recName);
            Path dest = game.resolve("replay_recordings").resolve(replay);
            Thread mover = new Thread(() -> moveWhenSaved(dir, dest, stopMs), "mcb-replay-mover");
            mover.setDaemon(true);
            mover.start();
            h.server.getPlayerList().broadcastSystemMessage(Component.literal("[mcb] replay: replay_recordings/" + replay + " (saving; open it from Replay Viewer)"), false);
        }
    }

    /** The run's line in the results file ({@code r} null: not judged, the cells stay empty). */
    private void row(String verdict, long t, Judge.Result r, String replay) {
        try {
            Path tsv = server.getServerDirectory().resolve("mcb-human-results.tsv");
            if (!Files.exists(tsv)) Files.writeString(tsv, "date\tschematic\tplayer\tverdict\tticks\tminutes\tblocks\tmissing\twrong\tleft_behind\treplay\n");
            Files.writeString(tsv, String.join("\t", started.toString(), layout.name, player, verdict, Long.toString(t),
                String.format("%.1f", t / 1200.0), Long.toString(layout.target.blocks), r == null ? "" : Long.toString(r.missing), r == null ? "" : Long.toString(r.wrong),
                r == null ? "" : Long.toString(r.leftover), replay) + "\n", StandardOpenOption.APPEND);
        } catch (IOException e) { McbMod.LOG.error("[mcb] results file", e); }
    }

    /** Waits (up to 10 min) for ServerReplay to write the recording, then moves it into replay_recordings. */
    private static void moveWhenSaved(Path dir, Path dest, long afterMs) {
        long until = System.currentTimeMillis() + 600_000, lastSize = -1;
        while (System.currentTimeMillis() < until) {
            try {
                Thread.sleep(1000);
                if (!Files.isDirectory(dir)) continue;
                Path newest;
                try (Stream<Path> s = Files.list(dir)) {
                    newest = s.filter(f -> f.toString().endsWith(".mcpr") && Files.isRegularFile(f))
                        .filter(f -> { try { return Files.getLastModifiedTime(f).toMillis() >= afterMs - 2000; } catch (IOException e) { return false; } })
                        .max(Comparator.comparingLong(f -> { try { return Files.getLastModifiedTime(f).toMillis(); } catch (IOException e) { return 0L; } }))
                        .orElse(null);
                }
                if (newest == null) continue;
                long size = Files.size(newest);
                if (size > 0 && size == lastSize) {
                    Files.createDirectories(dest.getParent());
                    Files.move(newest, dest, StandardCopyOption.REPLACE_EXISTING);
                    return;
                }
                lastSize = size;
            } catch (InterruptedException e) { return; }
            catch (IOException e) { McbMod.LOG.warn("[mcb] moving the replay: " + e); }
        }
        McbMod.LOG.warn("[mcb] the replay for " + dest.getFileName() + " never appeared in " + dir);
    }

    String status() {
        Judge.Result r = judge();
        long right = r.targetCells - r.missing - r.wrong;
        return String.format("[mcb] human run %s: %d ticks (%.1f min) | cells right %d / %d, wrong %d, left behind %d%s",
            layout.name, ticks(), ticks() / 1200.0, right, r.targetCells, r.wrong, r.leftover, recName != null ? " | recording" : "");
    }
}
