package mcbc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

/**
 * The supply containers the player named ({@link Driver#supplies}), remembered for each world and dimension, also over a
 * restart of the game (config/mcb-supplies.txt; the chests the bot put down itself carry "own" there). Before that there was one list until the game ended: the coordinates of
 * one world's chests went along into the next. The chests a run puts down itself are on the list too;
 * they belong to the site they were made for, and a build elsewhere leaves them out ({@link #elsewhere}).
 */
public final class SupplyBook {
    private SupplyBook() { }

    private static ClientLevel level;
    /** The world and dimension the list is for; null before the first. */
    private static String place;
    private static List<String> saved = List.of();
    private static final Set<BlockPos> OWN = new HashSet<>();
    /** The bot's own ones of the places left in this session. */
    private static final java.util.Map<String, Set<BlockPos>> OWNED = new java.util.HashMap<>();
    private static int t;

    /** How far beside a build the bot's own chest still belongs to it. */
    private static final int SITE = 16;
    /** So far off a supply container may be named while it is out of sight: whoever sets this walks there for what is in it,
     *  the builder does not. 0: only one in sight. */
    public static volatile int far;
    /** Beyond this beside a build, a supply container that is not in sight is not the builder's. */
    public static final int BUILDER_REACH = 64;

    /** A chest the bot put down for a build is a supply container, for that site. */
    public static void addOwn(BlockPos p) {
        if (!Driver.supplies.contains(p)) { Driver.supplies.add(p.immutable()); OWN.add(p.immutable()); }
    }

    /** The player named it: it is theirs from now on. */
    static void byPlayer(BlockPos p) { OWN.remove(p); }

    public static boolean isOwn(BlockPos p) { return OWN.contains(p); }

    /** The bot's own chest of another site than the build at ox oy oz (sx by sy by sz): that build neither needs it nor is held up by it
     *  (seen: the second build of a game said "I can't get to" the first one's chest and did not start). */
    public static boolean elsewhere(BlockPos p, int ox, int oy, int oz, int sx, int sy, int sz) {
        if (!OWN.contains(p)) return false;
        int dx = Math.max(ox - p.getX(), p.getX() - (ox + sx - 1)), dz = Math.max(oz - p.getZ(), p.getZ() - (oz + sz - 1));
        return dx > SITE || dz > SITE || p.getY() < oy - 1 || p.getY() > oy + sy + 4;
    }

    /** The supply list as it counts for the build there. */
    public static List<BlockPos> at(List<BlockPos> list, BlockPos origin, int sx, int sy, int sz) {
        List<BlockPos> out = new ArrayList<>(list);
        out.removeIf(p -> elsewhere(p, origin.getX(), origin.getY(), origin.getZ(), sx, sy, sz));
        // (one far off, not even in sight: the builder does not walk there, see {@link #far})
        Minecraft mc = Minecraft.getInstance();
        if (far > 0 && mc.level != null) out.removeIf(p -> !LocalClient.loaded(mc.level, p.getX(), p.getZ())
            && Math.max(Math.max(origin.getX() - p.getX(), p.getX() - (origin.getX() + sx - 1)), Math.max(origin.getZ() - p.getZ(), p.getZ() - (origin.getZ() + sz - 1))) > BUILDER_REACH);
        return out;
    }

    static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("mcb-supplies.txt"); }

    /** Every client tick, before anything uses the list. */
    static void tick(Minecraft mc) {
        if (mc.level == null) return;
        if (mc.level != level) {
            level = mc.level;
            String now = mcbc.tactical.WorldKey.of(mc);
            // (not told which world it is: a list of its own, which nobody remembers)
            if (now == null) now = "?" + System.identityHashCode(level);
            if (!now.equals(place)) {
                boolean first = place == null;
                if (!first) OWNED.put(place, new HashSet<>(OWN));
                place = now;
                if (!first || Driver.supplies.isEmpty()) { Driver.supplies.clear(); OWN.clear(); }
                Map<String, Set<BlockPos>> own = new java.util.HashMap<>();
                for (BlockPos p : read(own).getOrDefault(place, List.of())) if (!Driver.supplies.contains(p)) Driver.supplies.add(p);
                OWN.addAll(own.getOrDefault(place, Set.of()));
                for (BlockPos p : OWNED.getOrDefault(place, Set.of())) addOwn(p);
                saved = lines(place, Driver.supplies, OWN);
            }
        }
        // one that was broken or taken away (seen from near, for 5 s: a chunk just come may still be filled in)
        if (++t % 100 == 0 && Driver.job == null && Hooks.busy() == null && !Hooks.moving()) {
            Set<BlockPos> gone = new HashSet<>();
            for (BlockPos p : Driver.supplies) if (LocalClient.loaded(mc.level, p.getX(), p.getZ()) && !McbcMod.isContainer(mc.level.getBlockState(p))) gone.add(p);
            GONE.retainAll(gone);
            Driver.supplies.removeAll(GONE);
            OWN.removeAll(GONE);
            GONE.clear();
            GONE.addAll(gone);
        }
        OWN.retainAll(Driver.supplies);
        List<String> now = lines(place, Driver.supplies, OWN);
        if (now.equals(saved)) return;
        saved = now;
        if (place.startsWith("?")) return;
        Map<String, Set<BlockPos>> own = new java.util.HashMap<>();
        Map<String, List<BlockPos>> all = read(own);
        if (now.isEmpty()) all.remove(place); else all.put(place, new ArrayList<>(Driver.supplies));
        own.put(place, new HashSet<>(OWN));
        write(all, own);
    }

    private static final Set<BlockPos> GONE = new HashSet<>();

    private static List<String> lines(String place, List<BlockPos> list, Set<BlockPos> own) {
        List<String> out = new ArrayList<>();
        for (BlockPos p : list) out.add(place + "\t" + p.getX() + " " + p.getY() + " " + p.getZ() + (own.contains(p) ? " own" : ""));
        return out;
    }

    /** Place -> containers; a line is "place, tab, x y z", with " own" for the bot's own (those also go into {@code own}). What can't be read is left out. */
    static Map<String, List<BlockPos>> read(Map<String, Set<BlockPos>> own) {
        Map<String, List<BlockPos>> out = new LinkedHashMap<>();
        try {
            if (!Files.isRegularFile(file())) return out;
            for (String l : Files.readAllLines(file())) {
                int i = l.lastIndexOf('\t');
                String[] c = i < 0 ? new String[0] : l.substring(i + 1).trim().split(" ");
                if (c.length != 3 && !(c.length == 4 && c[3].equals("own"))) continue;
                try {
                    BlockPos p = new BlockPos(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]));
                    out.computeIfAbsent(l.substring(0, i), k -> new ArrayList<>()).add(p);
                    if (c.length == 4) own.computeIfAbsent(l.substring(0, i), k -> new HashSet<>()).add(p);
                }
                catch (NumberFormatException e) { /* not one of ours */ }
            }
        } catch (IOException | RuntimeException e) { McbcMod.LOG.warn("[mcbc] supply containers not read: " + e); }
        return out;
    }

    private static void write(Map<String, List<BlockPos>> all, Map<String, Set<BlockPos>> own) {
        List<String> lines = new ArrayList<>();
        all.forEach((k, v) -> lines.addAll(lines(k, v, own.getOrDefault(k, Set.of()))));
        try {
            Files.createDirectories(file().getParent());
            Path tmp = file().resolveSibling("mcb-supplies.txt.new");
            Files.write(tmp, lines);
            Files.move(tmp, file(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) { McbcMod.LOG.warn("[mcbc] supply containers not saved: " + e); }
    }
}
