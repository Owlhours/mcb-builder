package mcbc;

import mcb.build.ItemInfo;
import mcb.build.StateInfo;
import mcb.mc.BlockFacts;
import mcb.schem.Schem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Read-mostly bridge from Tactical View's schematic panel to the builder. Like {@link McbcPort} it shares this
 * package to read package-private state. Every action goes through
 * the builder's own {@code /mcbc} commands, so its dry-run confirmation, safety checks and logging stay exactly as
 * they are. Client thread only.
 */
public final class McbcBridge {
    private McbcBridge() { }

    /** A loaded schematic as the builder will place it ({@link Schem#keepingHeight()} applied). */
    public record Info(String name, int sx, int sy, int sz, long blocks, int offX, int offY, int offZ,
                       Map<Item, Integer> need, String error) { }

    /** What was read of a file, and the file's time and size then: another file under the same name is read again. */
    private record Read(Info info, Schem schem, long time, long size) { }

    private static final Map<String, Read> CACHE = new HashMap<>();
    private static final Map<String, Long> LOOKED = new HashMap<>();
    /** The panel asks on every frame: a file is looked at once in so many milliseconds. */
    static long lookEveryMs = 1000;

    public static boolean usable() {
        return true;
    }

    public static Info info(String name) {
        return read(name).info;
    }

    private static Read read(String name) {
        Read r = CACHE.get(name);
        long now = System.currentTimeMillis();
        if (r != null && now - LOOKED.get(name) < lookEveryMs) return r;
        LOOKED.put(name, now);
        Path file = McbcPort.schematicDir().resolve(name);
        long time = -1, size = -1;
        try {
            var a = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class);
            time = a.lastModifiedTime().toMillis();
            size = a.size();
        } catch (java.io.IOException e) { }   // (not there: load says so)
        if (r != null && r.time == time && r.size == size) return r;
        Schem[] schem = {null};
        Info info = load(name, file, schem);
        r = new Read(info, schem[0], time, size);
        CACHE.put(name, r);
        return r;
    }

    private static Info load(String name, Path file, Schem[] read) {
        try {
            if (!Files.isRegularFile(file)) return failed(name, "file not found");
            Schem schem = SchemFile.read(file).keepingHeight();
            read[0] = schem;
            Map<Item, Integer> need = new LinkedHashMap<>();
            if (StateInfo.N == 0) StateInfo.init();
            int[] perState = new int[StateInfo.N];
            for (char c : schem.ids) if (c < perState.length) perState[c]++;
            for (int id = 1; id < StateInfo.N; id++) {
                if (perState[id] == 0 || StateInfo.itemCount[id] == 0) continue;
                int it = StateInfo.item[id];
                if (it == ItemInfo.AIR) continue;
                need.merge(BlockFacts.item(it), perState[id] * StateInfo.itemCount[id], Integer::sum);
                int extra = StateInfo.contentItem[id];
                if (extra != ItemInfo.NONE) need.merge(BlockFacts.item(extra), perState[id], Integer::sum);
            }
            if (schem.filling != null) new mcb.build.Fill(schem, new mcb.build.Target(schem)).need().forEach((it, n) -> need.merge(BlockFacts.item(it), n, Integer::sum));
            Map<Integer, Integer> buckets = new LinkedHashMap<>();
            new mcb.build.Site(new mcb.build.Target(schem), 0, 0, 0, null).addFluidBuckets(buckets);
            buckets.forEach((it, n) -> need.merge(BlockFacts.item(it), n, Integer::sum));
            return new Info(name, schem.sx, schem.sy, schem.sz, schem.nonAir(), schem.offX, schem.offY, schem.offZ, need, null);
        } catch (Exception | LinkageError e) {
            return failed(name, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** The loaded schematic as the builder places it (blocks for the ghost), or null when it could not be read. */
    public static Schem schem(String name) {
        return read(name).schem;
    }

    /** The running (or last) build's target, for drawing the blocks still to place. */
    public static Schem jobSchem() {
        Job j = Driver.job;
        return j == null ? null : j.schem;
    }

    private static Info failed(String name, String why) {
        return new Info(name, 0, 0, 0, 0, 0, 0, 0, Map.of(), why);
    }

    /** The {@code /mcbc build} arguments that put the box's minimum corner at {@code min}. */
    public static String buildArgs(Info info, BlockPos min) {
        Info now = info(info.name());   // (saved again since it was picked: the command reads the file of now, with its offsets)
        if (now.error() == null) info = now;
        return info.name() + " " + (min.getX() - info.offX()) + " " + (min.getY() - info.offY()) + " " + (min.getZ() - info.offZ());
    }

    /** The builder's dry-run key for this placement, as {@code McbcMod.start} forms it. */
    public static String key(Info info, BlockPos min) {
        return info.name() + "@" + min.toShortString() + "#" + Driver.supplies;
    }

    /** True while a dry run for exactly this placement is waiting for its confirmation (the second build). */
    public static boolean dryRunPending(Info info, BlockPos min) {
        Preview p = Driver.preview;
        return p != null && p.live() && p.key.equals(key(info, min)) && key(info, min).equals(McbcMod.lastKey)
            && System.currentTimeMillis() - McbcMod.lastKeyMs < 60_000;
    }

    /** Still needed and carried, per item, from the pending dry run (null without one for this placement). */
    public static Preview.Plan dryRunPlan(Info info, BlockPos min) {
        Preview p = Driver.preview;
        return p != null && p.live() && p.key.equals(key(info, min)) ? p.plan : null;
    }

    /** Singleplayer with commands: the builder fills the supply containers itself when a build starts. */
    public static boolean autoFill() {
        return AutoFill.allowed(Minecraft.getInstance());
    }

    public static int supplyCount() {
        return Driver.supplies.size();
    }

    public static List<BlockPos> supplies() {
        return new ArrayList<>(Driver.supplies);
    }

    /** The other half of a double chest at p, or null. */
    public static BlockPos otherHalf(BlockPos p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        var s = mc.level.getBlockState(p);
        if (s.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
            && s.getValue(net.minecraft.world.level.block.ChestBlock.TYPE) != net.minecraft.world.level.block.state.properties.ChestType.SINGLE)
            return p.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(s));
        return null;
    }

    /** A chest, barrel or shulker box: what the builder takes as a supply container. */
    public static boolean isContainer(BlockPos p) {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && McbcMod.isContainer(mc.level.getBlockState(p));
    }

    /** The supply entry for the container at p (p, or its other half), or null when it is not a supply container. */
    public static BlockPos supplyAt(BlockPos p) {
        if (Driver.supplies.contains(p)) return p;
        BlockPos o = otherHalf(p);
        return o != null && Driver.supplies.contains(o) ? o : null;
    }

    /** Click on a container: designate it as a supply container, or take it off the list (/mcbc supply add|remove). */
    public static boolean toggleSupply(BlockPos p) {
        if (!isContainer(p)) return false;
        BlockPos at = supplyAt(p);
        if (at != null) command("supply remove " + at.getX() + " " + at.getY() + " " + at.getZ());
        else command("supply add " + p.getX() + " " + p.getY() + " " + p.getZ());
        return true;
    }

    public static int carried(Item item) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return 0;
        int n = 0;
        var inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(item)) n += s.getCount();
        }
        return n;
    }

    public static int itemId(Item item) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(item);
    }

    /** The live (or last finished) job, for the building bar. */
    public record JobView(String name, String state, String phase, String pauseReason, long placed, long total,
                          int ox, int oy, int oz, int sx, int sy, int sz, boolean finished, String endText, Boolean pass) { }

    public static JobView job() {
        Job j = Driver.job;
        boolean live = j != null;
        if (j == null) j = Driver.last;
        if (j == null) return null;
        long placed = 0;
        if (j.builder != null) placed = Math.max(0, j.builder.placed - j.builder.scaffoldPlaced);
        long total = j.wanted.blocks;
        Boolean pass = j.result == null ? null : j.result.pass;
        return new JobView(j.name, live ? j.state.name() : "DONE", j.phase, j.pauseReason, Math.min(placed, total), total,
            j.ox, j.oy, j.oz, j.target.sx, j.target.sy, j.target.sz, !live, j.endText, pass);
    }

    public static String statusLine() {
        Job j = Driver.job;
        return j == null ? null : j.status();
    }

    /** Sends one {@code /mcbc} command through the client, exactly as typed in chat. */
    public static void command(String args) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) mc.getConnection().sendCommand("mcbc " + quoted(args));
    }

    private static final java.util.regex.Pattern PLACED = java.util.regex.Pattern.compile("(build|gather) (.+)((?: -?\\d+){3})");

    /** {@link #buildArgs} has the bare name, which {@link GatherBridge#pending} compares; the command takes one with a space or a bracket only in quotes. */
    static String quoted(String args) {
        var m = PLACED.matcher(args);
        return m.matches() ? m.group(1) + " " + com.mojang.brigadier.arguments.StringArgumentType.escapeIfRequired(m.group(2)) + m.group(3) : args;
    }
}
