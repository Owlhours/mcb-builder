package mcb.mod;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.concurrent.Executor;
import net.minecraft.core.BlockPos;

/**
 * Human mode + Litematica: shows the schematic being built as Litematica's ghost overlay, placed so its box lines up
 * with the bot's target (the schematic's minimum corner on the site origin). All by reflection, on the client thread,
 * so the mod still loads without Litematica (dedicated servers, the headless recorder); any failure only logs.
 */
final class LitematicaHook {
    private LitematicaHook() { }

    private static Object last;     // our placement, removed when the next human run starts

    static boolean available() {
        try { return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("litematica"); }
        catch (Throwable t) { return false; }
    }

    /**
     * Litematica only accepts Sponge files whose Width/Height/Length are shorts (the format says so); many .schem files,
     * the release ones included, store ints, which the bot reads fine. Such a file gets a corrected copy in
     * {@code <game>/.mcb-overlay/} (the original is never touched); any other file is used as is.
     */
    static Path forLitematica(Path file) {
        if (!file.getFileName().toString().endsWith(".schem")) return file;
        try {
            net.minecraft.nbt.CompoundTag root = net.minecraft.nbt.NbtIo.readCompressed(file, net.minecraft.nbt.NbtAccounter.unlimitedHeap());
            net.minecraft.nbt.CompoundTag s = root.get("Schematic") instanceof net.minecraft.nbt.CompoundTag inner ? inner : root;
            boolean changed = false;
            for (String k : new String[] {"Width", "Height", "Length"}) {
                if (s.get(k) instanceof net.minecraft.nbt.IntTag it) { s.put(k, net.minecraft.nbt.ShortTag.valueOf((short) it.intValue())); changed = true; }
            }
            if (!changed) return file;
            Path dir = file.toAbsolutePath().getParent().getParent().resolve(".mcb-overlay");
            java.nio.file.Files.createDirectories(dir);
            Path out = dir.resolve(file.getFileName().toString());
            net.minecraft.nbt.NbtIo.writeCompressed(root, out);
            return out;
        } catch (Exception e) {
            McbMod.LOG.warn("[mcb] Litematica overlay: could not prepare " + file + ": " + e);
            return file;
        }
    }

    /** Called from the server thread; does the work on the client thread. */
    static void show(Path original, String name, int x, int y, int z, int offX, int offY, int offZ) {
        if (!available()) return;
        Path file = forLitematica(original);
        try {
            Object mc = Class.forName("net.minecraft.client.Minecraft").getMethod("getInstance").invoke(null);
            ((Executor) mc).execute(() -> {
                try { place(file, name, x, y, z, offX, offY, offZ); }
                catch (Throwable t) { McbMod.LOG.warn("[mcb] Litematica overlay for " + name + " failed: " + t); }
            });
        } catch (Throwable t) { McbMod.LOG.warn("[mcb] Litematica overlay: no client (" + t + ")"); }
    }

    private static void place(Path file, String name, int x, int y, int z, int offX, int offY, int offZ) throws Exception {
        Class<?> holderC = Class.forName("fi.dy.masa.litematica.data.SchematicHolder");
        Class<?> schemC = Class.forName("fi.dy.masa.litematica.schematic.LitematicaSchematic");
        Class<?> placeC = Class.forName("fi.dy.masa.litematica.schematic.placement.SchematicPlacement");
        Class<?> dataC = Class.forName("fi.dy.masa.litematica.data.DataManager");
        Object holder = holderC.getMethod("getInstance").invoke(null);
        Object schem = holderC.getMethod("getOrLoad", Path.class).invoke(holder, file);
        if (schem == null) { McbMod.LOG.warn("[mcb] Litematica could not load " + file); return; }
        Object mgr = dataC.getMethod("getSchematicPlacementManager").invoke(null);
        if (last != null) {
            mgr.getClass().getMethod("removeSchematicPlacement", placeC).invoke(mgr, last);
            last = null;
        }
        Method createFor = placeC.getMethod("createFor", schemC, BlockPos.class, String.class, boolean.class, boolean.class);
        // the bot's reader crops empty space off the schematic: its target cell (0,0,0) is at file origin + (offX, offY,
        // offZ), and that cell is what sits on the site. Litematica places the file's own origin, so it goes at site - off.
        BlockPos origin = new BlockPos(x - offX, y - offY, z - offZ);
        Object p = createFor.invoke(null, schem, origin, "mcb: " + name, true, true);
        mgr.getClass().getMethod("addSchematicPlacement", placeC, boolean.class).invoke(mgr, p, false);
        last = p;
        McbMod.LOG.info("[mcb] Litematica overlay: " + name + " at " + origin.toShortString() + " (target cell 0,0,0 on " + x + " " + y + " " + z + ", crop offset " + offX + " " + offY + " " + offZ + ")");
    }
}
