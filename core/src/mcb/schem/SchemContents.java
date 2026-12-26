package mcb.schem;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.zip.GZIPInputStream;
import mcb.schem.Nbt.CompoundTag;
import mcb.schem.Nbt.ListTag;
import mcb.schem.Nbt.NumericTag;
import mcb.schem.Nbt.StringTag;

/**
 * What a schematic file holds beside its blocks: the block entities (what is in a chest, a dispenser, a jukebox, the
 * text of a sign) and the entities (minecarts, item frames, animals), from all four formats. {@link SchemIO} drops
 * both; this class reads them on its own and changes nothing of what a {@link Schem} is. {@link Contents} says what is
 * to be made of them.
 *
 * <p><b>Coordinates</b> are the file's, the ones {@link Schem#offX} is about: cell (x, y, z) here is cell
 * (x - offX, y - offY, z - offZ) of the {@code Schem} read from the same file.
 *
 * <p>It does not lay the build out in memory: a cell's block is looked up in the file's packed data when asked for
 * ({@link #state}), in the normal form of {@link PaletteResolver}. So a build of 400 million cells costs little more
 * than its file.
 *
 * <p>A damaged file ends in an {@link IOException} or in fewer entries, never in another exception: values of the
 * wrong type read as missing, entries outside the box are counted and left out, and both the size of a file (unpacked)
 * and the number of entries are bounded.
 */
public final class SchemContents {
    /** More block entities, or entities, than this are not read ({@link #cut} says so). */
    public static final int MAX_ENTRIES = 1 << 20;
    /** Litematica files with more regions than this are refused (real ones have some tens). */
    static final int MAX_REGIONS = 4096;
    /** An unpacked file larger than this is refused (a small gzip file can unpack to any size). */
    public static final long MAX_BYTES = 3L << 30;

    /**
     * A block entity.
     * @param state the block in its cell ({@link #state}); null when the file's palette does not say
     * @param id the block entity's own id as the file has it ("" without one): {@code minecraft:dispenser}, or {@code Trap} before 1.11
     */
    public record BlockEntry(int x, int y, int z, String state, String id, CompoundTag nbt) { }

    /**
     * An entity.
     * @param type its id as the file has it: {@code minecraft:hopper_minecart}, or {@code MinecartHopper} before 1.11
     * @param riding it sits in or on another entity of the file
     * @param placed its position lies in the build (or within a block of it); if not, x, y and z are the file's raw numbers
     */
    public record EntityEntry(double x, double y, double z, String type, CompoundTag nbt, boolean riding, boolean placed) { }

    /** The format, as in {@link Schem#format}, and the version of the game that wrote the file (0: not said). */
    public final String format;
    public final int dataVersion;
    /** One entry at most for a cell (the file's last, as in the game). */
    public final List<BlockEntry> blocks;
    public final List<EntityEntry> entities;
    /** Block entities left out because their position is missing or outside the build. */
    public final int outside;
    /** There were more than {@link #MAX_ENTRIES}. */
    public final boolean cut;
    /** How this file's entity positions were understood, and what speaks for it. */
    public final Positions positions;
    /** The version of the Sponge format (0 in the others). */
    public final int spongeVersion;
    /** WorldEdit left its marks in the file (its positions differ from other writers'). */
    public final boolean worldEdit;
    /** Some Litematica region has a negative size: only there do its two origins differ. */
    public final boolean negativeSize;

    /**
     * Formats and writers do not agree on what an entity's position is measured from, so a file's possible origins are all tried and
     * one is taken for the whole file: that which puts the most entities into their region (or a block beside it), then the most
     * carts on rails, then the likeliest. The numbers are kept for every origin, so that a corpus shows whether the choice was right: under
     * the right origin nearly all carts are on rails, under a wrong one nearly none.
     *
     * @param origins the possible origins that differ in this file, the likeliest first; none without entities
     * @param chosen the one taken
     * @param entities how many the file has (riders not counted)
     * @param inside for each origin how many of them lie in their region or a block beside it
     * @param carts how many of them are minecarts, and for each origin how many of those are on rails
     * @param framesInWorld frames and paintings whose position is that of the block they name themselves ({@code TileX}): that block is
     *     always in the world's coordinates when a game wrote it, so the position is too. {@code framesApart}: it is not, so the position was
     *     moved, or the block was. (The rest name none.)
     */
    public record Positions(List<String> origins, int chosen, int entities, int[] inside, int carts, int[] onRails, int framesInWorld, int framesApart) { }

    /** The state string at a cell of the box, or null. */
    private interface Cells { String at(int x, int y, int z); }
    /** How many cells hold a block that {@code which} takes, each palette entry asked once, in one pass over the file's data. */
    private interface Count { long of(Predicate<String> which); }
    private final Count count;

    /** The cells with a container in them ({@link Contents#isContainer}): each should have a block entity. (Where regions overlap, a cell counts for each.) */
    public long containers() { return count.of(Contents::isContainer); }

    private final Cells cells;
    /** The cells hopper minecarts stand in. */
    private final Set<List<Integer>> hopperCarts = new HashSet<>();
    /** The box, in the file's coordinates: lowest corner and size. */
    private final long x0, y0, z0, sx, sy, sz;

    public static SchemContents read(Path file) throws IOException {
        return read(file, MAX_BYTES);
    }

    static SchemContents read(Path file, long maxBytes) throws IOException {
        CompoundTag root;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            root = Nbt.read(new DataInputStream(new BufferedInputStream(new Bounded(new GZIPInputStream(in), maxBytes), 1 << 16)));
        }
        return of(root);
    }

    /** From a file's root tag (the format is recognised as in {@link SchemIO#read}). */
    public static SchemContents of(CompoundTag root) throws IOException {
        if (root.contains("Regions")) return new Reader().litematic(root);
        if (root.contains("Schematic") || root.contains("BlockData") || root.contains("Palette") && root.contains("Width")) return new Reader().sponge(root);
        if (root.contains("Blocks") && root.contains("Width")) return root.get("Blocks").id() == Nbt.BYTE_ARRAY ? new Reader().legacy(root) : new Reader().sponge(root);
        if (root.contains("size") && (root.contains("palette") || root.contains("palettes"))) return new Reader().structure(root);
        throw new IOException("unrecognised schematic layout");
    }

    /** The block at a cell in {@link PaletteResolver}'s normal form ("minecraft:air" for air); null outside the box and
     *  where the file's palette has no name for it. Blocks of a {@code .schematic} (numbers) have their present name when
     *  {@link Contents} looks at them, the others are {@code legacy:<id>:<data>}. */
    public String state(int x, int y, int z) {
        return x < x0 || y < y0 || z < z0 || x >= x0 + sx || y >= y0 + sy || z >= z0 + sz ? null : cells.at(x, y, z);
    }

    /** The blocks around a cell, for {@link Contents}. */
    public Contents.Around around(int x, int y, int z) {
        return new Contents.Around() {
            @Override public String at(int dx, int dy, int dz) { return state(x + dx, y + dy, z + dz); }
            @Override public boolean hopperCart(int dx, int dy, int dz) { return hopperCarts.contains(List.of(x + dx, y + dy, z + dz)); }
        };
    }

    /** What {@link Contents} says of a block entity. */
    public Contents.Verdict verdict(BlockEntry b) {
        return Contents.block(b.state, b.id, b.nbt, around(b.x, b.y, b.z));
    }

    /** What {@link Contents} says of an entity. */
    public Contents.Verdict verdict(EntityEntry e) {
        return Contents.entity(e.type, e.nbt, e.placed ? around(floor(e.x), floor(e.y), floor(e.z)) : null);
    }

    private static int floor(double v) { return (int) Math.floor(v); }

    private SchemContents(Reader r, String format, int dataVersion, Cells cells, Count count) {
        this.count = count; this.format = format; this.dataVersion = dataVersion; this.cells = cells;
        x0 = r.x0; y0 = r.y0; z0 = r.z0; sx = r.sx; sy = r.sy; sz = r.sz;
        blocks = List.copyOf(r.blocks.values()); entities = List.copyOf(r.entities);
        outside = r.outside; cut = r.cut;
        positions = r.positions; spongeVersion = r.spongeVersion; worldEdit = r.worldEdit; negativeSize = r.negativeSize;
        for (EntityEntry e : entities) if (e.placed && Contents.entityName(e.type).equals("minecraft:hopper_minecart")) hopperCarts.add(List.of(floor(e.x), floor(e.y), floor(e.z)));
    }

    /** What one file gives while it is read. */
    private static final class Reader {
        long x0, y0, z0, sx, sy, sz;
        final Map<Long, BlockEntry> blocks = new LinkedHashMap<>();
        final List<EntityEntry> entities = new ArrayList<>();
        int outside;
        boolean cut;

        private void box(long x0, long y0, long z0, long sx, long sy, long sz) throws IOException {
            if (sx <= 0 || sy <= 0 || sz <= 0) throw new IOException("invalid dimensions " + sx + "x" + sy + "x" + sz);
            // (each side fits an int, but the product of three need not fit a long)
            if (sx > SchemIO.MAX_VOLUME || sy > SchemIO.MAX_VOLUME || sx * sy > SchemIO.MAX_VOLUME || sz > SchemIO.MAX_VOLUME || sx * sy * sz > SchemIO.MAX_VOLUME)
                throw new IOException("volume too large: " + sx + "x" + sy + "x" + sz);
            this.x0 = x0; this.y0 = y0; this.z0 = z0; this.sx = sx; this.sy = sy; this.sz = sz;
        }

        private void block(int[] at, String id, CompoundTag nbt, Cells cells) {
            if (at == null || !inBox(at[0], at[1], at[2])) { outside++; return; }
            long key = ((at[1] - y0) * sz + (at[2] - z0)) * sx + (at[0] - x0);
            if (blocks.size() >= MAX_ENTRIES && !blocks.containsKey(key)) { cut = true; return; }
            blocks.put(key, new BlockEntry(at[0], at[1], at[2], cells.at(at[0], at[1], at[2]), id, nbt));
        }

        /** An entity as the file has it, until it is known what its position is measured from. */
        private record Raw(double[] pos, CompoundTag tag, int region) { }
        /** @param at for each region what is added to a position to get the file's coordinates */
        private record Origin(String name, double[][] at) { }
        private final List<Raw> raw = new ArrayList<>();
        Positions positions = new Positions(List.of(), 0, 0, new int[0], 0, new int[0], 0, 0);
        int spongeVersion;
        boolean worldEdit, negativeSize;

        private void raw(double[] pos, CompoundTag t, int region) {
            if (raw.size() >= MAX_ENTRIES) cut = true; else raw.add(new Raw(pos, t, region));
        }

        /** Finds the file's origin and places all entities by it. {@code boxes}: for each region its lowest corner and size. */
        private void place(long[][] boxes, List<Origin> possible, Cells cells) {
            if (raw.isEmpty()) return;
            List<Origin> origins = new ArrayList<>();   // (those that say the same are one)
            for (Origin o : possible) if (origins.stream().noneMatch(p -> Arrays.deepEquals(p.at, o.at))) origins.add(o);
            int n = origins.size(), chosen = 0, carts = 0, inWorld = 0, apart = 0;
            int[] inside = new int[n], onRails = new int[n], exact = new int[n];
            for (Raw e : raw) {
                String type = Contents.entityName(id(e.tag));
                boolean cart = type.endsWith("minecart");
                if (cart) carts++;
                if (e.pos == null) continue;
                for (int k = 0; k < n; k++) {
                    double[] at = sum(e.pos, origins.get(k).at[e.region]);
                    if (in(boxes[e.region], at, 1)) inside[k]++;
                    if (in(boxes[e.region], at, 0)) exact[k]++;
                    if (cart && Math.abs(at[0]) < 1e9 && Math.abs(at[1]) < 1e9 && Math.abs(at[2]) < 1e9) {
                        int x = floor(at[0]), y = floor(at[1]), z = floor(at[2]);
                        if (Contents.railAt((dx, dy, dz) -> inBox(x + dx, y + dy, z + dz) ? cells.at(x + dx, y + dy, z + dz) : null) <= 0) onRails[k]++;
                    }
                }
                int[] block = type.endsWith("item_frame") || type.endsWith("painting") ? named(data(e.tag)) : null;
                if (block != null) {   // (a painting's middle may be two blocks from the one it names)
                    boolean same = true;
                    for (int i = 0; i < 3; i++) same &= Math.abs(e.pos[i] - block[i] - 0.5) <= 2.6;
                    if (same) inWorld++; else apart++;
                }
            }
            for (int k = 1; k < n; k++) {
                int d = inside[k] - inside[chosen];
                if (d == 0) d = onRails[k] - onRails[chosen];
                if (d == 0) d = exact[k] - exact[chosen];
                if (d > 0) chosen = k;
            }
            positions = new Positions(origins.stream().map(Origin::name).toList(), chosen, raw.size(), inside, carts, onRails, inWorld, apart);
            for (Raw e : raw) {
                double[] at = e.pos == null ? null : sum(e.pos, origins.get(chosen).at[e.region]);
                boolean placed = at != null && in(boxes[e.region], at, 1);
                entity(placed ? at : e.pos != null ? e.pos : new double[3], e.tag, false, placed);
            }
        }
        private static double[] sum(double[] a, double[] b) { return new double[] {a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
        private static boolean in(long[] box, double[] p, int slack) {
            for (int i = 0; i < 3; i++) if (!(p[i] >= box[i] - slack && p[i] < box[i] + box[i + 3] + slack)) return false;
            return true;
        }
        private boolean inBox(int x, int y, int z) { return x >= x0 && y >= y0 && z >= z0 && x < x0 + sx && y < y0 + sy && z < z0 + sz; }
        /** The block a frame or painting says it hangs in, or null. */
        private static int[] named(CompoundTag t) {
            if (t.contains("block_pos")) return ints(t, "block_pos");   // (since 1.21.5)
            return t.get("TileX") instanceof NumericTag x && t.get("TileY") instanceof NumericTag y && t.get("TileZ") instanceof NumericTag z ? new int[] {x.intValue(), y.intValue(), z.intValue()} : null;
        }
        private static double[][] one(double x, double y, double z) { return new double[][] {{x + 0.0, y + 0.0, z + 0.0}}; }   // (-0 is 0)

        /** The entity in t and all that rides on it (a tree no deeper than the NBT reader lets it be). */
        private void entity(double[] at, CompoundTag t, boolean riding, boolean placed) {
            if (entities.size() >= MAX_ENTRIES) { cut = true; return; }
            CompoundTag nbt = data(t);
            entities.add(new EntityEntry(at[0], at[1], at[2], id(t), nbt, riding, placed));
            for (CompoundTag from : nbt == t ? new CompoundTag[] {t} : new CompoundTag[] {t, nbt}) {
                for (Nbt.Tag p : from.getListOrEmpty("Passengers").items()) if (p instanceof CompoundTag c) entity(at, c, true, placed);
                if (from.get("Riding") instanceof CompoundTag c) entity(at, c, true, placed);   // (before 1.9 the rider holds what it rides)
            }
        }

        // ------------------------------------------------------------ Litematica
        private record Region(int x, int y, int z, int rx, int ry, int rz, int px, int py, int pz, String[] names, ListTag palette, long[] packed, int bits, CompoundTag tag) {
            /** The palette entry at a cell of the file, or -1: outside this region, or past the end of the data. */
            int entry(int cx, int cy, int cz) {
                long lx = (long) cx - x, ly = (long) cy - y, lz = (long) cz - z;
                if (lx < 0 || ly < 0 || lz < 0 || lx >= rx || ly >= ry || lz >= rz || packed == null) return -1;
                long bit = ((ly * rz + lz) * rx + lx) * bits;
                int li = (int) (bit >>> 6), off = (int) (bit & 63);
                if (li >= packed.length || off + bits > 64 && li + 1 >= packed.length) return -1;
                long v = packed[li] >>> off;
                if (off + bits > 64) v |= packed[li + 1] << (64 - off);
                return (int) (v & (1L << bits) - 1);
            }
            long count(Predicate<String> which) {
                boolean[] take = new boolean[names.length];
                boolean any = false;
                for (int i = 0; i < take.length; i++) any |= take[i] = which.test(name(i));
                if (!any || packed == null) return 0;
                long n = 0, cells = Math.min((long) rx * ry * rz, packed.length * 64L / bits), mask = (1L << bits) - 1;
                for (long i = 0, bit = 0; i < cells; i++, bit += bits) {
                    int li = (int) (bit >>> 6), off = (int) (bit & 63);
                    long v = packed[li] >>> off;
                    if (off + bits > 64) v |= packed[li + 1] << (64 - off);
                    int e = (int) (v & mask);
                    if (e < take.length && take[e]) n++;
                }
                return n;
            }
            boolean inside(int cx, int cy, int cz) { return cx >= x && cy >= y && cz >= z && (long) cx - x < rx && (long) cy - y < ry && (long) cz - z < rz; }
            String name(int entry) {
                if (entry < 0 || entry >= names.length) return null;
                if (names[entry] == null) names[entry] = word(palette.getCompoundOrEmpty(entry));
                return names[entry].isEmpty() ? null : names[entry];
            }
        }

        SchemContents litematic(CompoundTag root) throws IOException {
            List<Region> regions = new ArrayList<>();
            List<CompoundTag> noBlocks = new ArrayList<>();
            long hx = Long.MIN_VALUE, hy = Long.MIN_VALUE, hz = Long.MIN_VALUE, lx = Long.MAX_VALUE, ly = Long.MAX_VALUE, lz = Long.MAX_VALUE;
            CompoundTag all = root.getCompoundOrEmpty("Regions");
            for (String name : all.keySet()) {   // (the order SchemIO reads them in: it decides where regions overlap)
                CompoundTag r = all.getCompoundOrEmpty(name), pos = r.getCompoundOrEmpty("Position"), size = r.getCompoundOrEmpty("Size");
                int px = pos.getIntOr("x", 0), py = pos.getIntOr("y", 0), pz = pos.getIntOr("z", 0), w = size.getIntOr("x", 0), h = size.getIntOr("y", 0), d = size.getIntOr("z", 0);
                if (w == 0 || h == 0 || d == 0) { noBlocks.add(r); continue; }
                // (a side of -2^31 has no positive counterpart)
                if (w == Integer.MIN_VALUE || h == Integer.MIN_VALUE || d == Integer.MIN_VALUE) throw new IOException("invalid dimensions " + w + "x" + h + "x" + d);
                int x = w < 0 ? px + w + 1 : px, y = h < 0 ? py + h + 1 : py, z = d < 0 ? pz + d + 1 : pz;
                ListTag palette = r.getListOrEmpty("BlockStatePalette");
                Region g = new Region(x, y, z, Math.abs(w), Math.abs(h), Math.abs(d), px, py, pz, new String[palette.size()], palette, r.getLongArray("BlockStates"),
                    Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, palette.size() - 1))), r);
                regions.add(g);
                lx = Math.min(lx, x); ly = Math.min(ly, y); lz = Math.min(lz, z);
                hx = Math.max(hx, (long) x + g.rx); hy = Math.max(hy, (long) y + g.ry); hz = Math.max(hz, (long) z + g.rz);
            }
            if (regions.isEmpty()) throw new IOException("no regions");
            if (regions.size() > MAX_REGIONS) throw new IOException("too many regions: " + regions.size());   // (each is asked for each cell)
            box(lx, ly, lz, hx - lx, hy - ly, hz - lz);
            for (int number = 0; number < regions.size(); number++) {
                Region g = regions.get(number);
                // the later region's block stands where regions overlap, so an entry of a region whose block is not there is stale
                Cells own = (x, y, z) -> top(regions, x, y, z) == g ? g.name(g.entry(x, y, z)) : PaletteResolver.AIR;
                for (Nbt.Tag t : g.tag.getListOrEmpty("TileEntities").items()) if (t instanceof CompoundTag c) {
                    CompoundTag nbt = c.get("TileNBT") instanceof CompoundTag n ? n : c;   // (Litematica's first version)
                    int[] at = xyz(c);   // from the region's lowest corner
                    if (at != null && (at[0] < 0 || at[1] < 0 || at[2] < 0 || at[0] >= g.rx || at[1] >= g.ry || at[2] >= g.rz)) at = null;
                    if (at != null) { at[0] += g.x; at[1] += g.y; at[2] += g.z; }
                    if (at != null && blocks.containsKey(key(at)) && top(regions, at[0], at[1], at[2]) != g) continue;   // (the standing block's entry is in already)
                    block(at, id(nbt), nbt, own);
                }
                entities(g.tag, number);
                negativeSize |= g.x != g.px || g.y != g.py || g.z != g.pz;
            }
            // Litematica measures an entity from the region's Position, which is not the lowest corner when a size is negative
            int n = regions.size();
            double[][] position = new double[n + noBlocks.size()][], lowest = new double[n + noBlocks.size()][];
            long[][] boxes = new long[n + noBlocks.size()][];
            for (int i = 0; i < n; i++) {
                Region g = regions.get(i);
                position[i] = new double[] {g.px, g.py, g.pz}; lowest[i] = new double[] {g.x, g.y, g.z}; boxes[i] = new long[] {g.x, g.y, g.z, g.rx, g.ry, g.rz};
            }
            for (int i = 0; i < noBlocks.size(); i++) {   // (a region of size 0 may hold entities, anywhere in the build)
                CompoundTag pos = noBlocks.get(i).getCompoundOrEmpty("Position");
                position[n + i] = lowest[n + i] = new double[] {pos.getIntOr("x", 0), pos.getIntOr("y", 0), pos.getIntOr("z", 0)};
                boxes[n + i] = new long[] {x0, y0, z0, sx, sy, sz};
                entities(noBlocks.get(i), n + i);
            }
            Cells cells = (x, y, z) -> {
                Region g = top(regions, x, y, z);
                return g != null ? g.name(g.entry(x, y, z)) : PaletteResolver.AIR;
            };
            place(boxes, List.of(new Origin("Position", position), new Origin("lowest corner", lowest)), cells);
            return new SchemContents(this, "litematic", root.getIntOr("MinecraftDataVersion", 0), cells, which -> { long c = 0; for (Region g : regions) c += g.count(which); return c; });
        }
        /** A Litematica region's entities. */
        private void entities(CompoundTag region, int number) {
            for (Nbt.Tag t : region.getListOrEmpty("Entities").items()) if (t instanceof CompoundTag c) {
                double[] pos = c.contains("dx") ? new double[] {c.getDoubleOr("dx", 0), c.getDoubleOr("dy", 0), c.getDoubleOr("dz", 0)} : doubles(c, "Pos");
                raw(pos, c.get("EntityData") instanceof CompoundTag n ? n : c, number);   // (Litematica's first version keeps the data apart)
            }
        }
        private long key(int[] at) { return ((at[1] - y0) * sz + (at[2] - z0)) * sx + (at[0] - x0); }

        /** The region whose block stands at a cell: the last one with something other than air there; null for air. */
        private static Region top(List<Region> regions, int x, int y, int z) {
            for (int i = regions.size() - 1; i >= 0; i--) {
                Region g = regions.get(i);
                if (g.inside(x, y, z) && !PaletteResolver.AIR.equals(g.name(g.entry(x, y, z)))) return g;
            }
            return null;
        }

        // ------------------------------------------------------------ Sponge
        SchemContents sponge(CompoundTag root) throws IOException {
            if (root.contains("Schematic")) root = root.getCompoundOrEmpty("Schematic");
            size(root);
            CompoundTag palette;
            byte[] data;
            ListTag tiles = list(root, "BlockEntities", "TileEntities", "block_entities");   // (version 1 says Tile)
            boolean v3 = root.get("Blocks") instanceof CompoundTag;
            if (v3) {
                CompoundTag b = root.getCompoundOrEmpty("Blocks");
                palette = b.getCompoundOrEmpty("Palette"); data = b.getByteArray("Data");
                if (!b.getListOrEmpty("BlockEntities").isEmpty()) tiles = b.getListOrEmpty("BlockEntities");
            } else { palette = root.getCompoundOrEmpty("Palette"); data = root.getByteArray("BlockData"); }
            if (data == null) throw new IOException("no block data");
            Map<Integer, String> names = new HashMap<>();   // (two names with one number: the last wins, as in SchemIO)
            for (String k : palette.keySet()) names.put(palette.getIntOr(k, 0), k);
            Varints ids = new Varints(data, sx * sy * sz);
            Map<Integer, String> normal = new HashMap<>();
            Cells cells = (x, y, z) -> {
                int v = ids.get((y * sz + z) * sx + x);
                String n = names.get(v);
                return n == null ? null : normal.computeIfAbsent(v, k -> word(n));
            };
            for (Nbt.Tag t : tiles.items()) if (t instanceof CompoundTag c) {
                block(ints(c, "Pos"), id(c), data(c), cells);
            }
            for (Nbt.Tag t : list(root, "Entities", "entities").items()) if (t instanceof CompoundTag c) raw(doubles(c, "Pos"), c, 0);
            // The position is relative to the box since version 3. In version 2 WorldEdit writes the one in the world, and the box's corner
            // in the world as Offset; in version 3 that corner is its Origin and Offset together.
            CompoundTag meta = root.getCompoundOrEmpty("Metadata"), we = meta.getCompoundOrEmpty("WorldEdit");
            spongeVersion = root.getIntOr("Version", v3 ? 3 : 0);
            worldEdit = !we.isEmpty() || meta.contains("WEOffsetX");
            List<Origin> origins = new ArrayList<>(List.of(new Origin("box corner", one(0, 0, 0))));
            int[] off = ints(root, "Offset"), at = ints(we, "Origin");
            if (off != null) origins.add(v3 ? 1 : 0, new Origin("world, by Offset", one(-(double) off[0], -(double) off[1], -(double) off[2])));
            if (off != null && at != null) origins.add(new Origin("world, by Origin and Offset", one(-(double) off[0] - at[0], -(double) off[1] - at[1], -(double) off[2] - at[2])));
            place(new long[][] {{0, 0, 0, sx, sy, sz}}, origins, cells);
            return new SchemContents(this, "sponge", root.getIntOr("DataVersion", 0), cells, which -> {
                Set<Integer> take = new HashSet<>();
                for (var e : names.entrySet()) if (which.test(word(e.getValue()))) take.add(e.getKey());
                return take.isEmpty() ? 0 : ids.count(take);
            });
        }

        /** Sponge's cells are numbers of one or more bytes, so the n-th has to be found: from the nearest of the places kept every 64 cells. */
        private static final class Varints {
            private final byte[] data;
            private final long cells;
            private int[] starts;

            Varints(byte[] data, long cells) { this.data = data; this.cells = Math.min(cells, data.length); }

            int get(long i) {
                if (i >= cells) return -1;
                if (starts == null) index();
                int p = starts[(int) (i >> 6)];
                for (int k = (int) (i & 63); k > 0 && p < data.length; k--) p = next(p);
                int v = 0, shift = 0;
                if (p >= data.length) return -1;
                byte b;
                do { b = data[p++]; v |= (b & 0x7f) << shift; shift += 7; } while (b < 0 && p < data.length);
                return v;
            }
            long count(Set<Integer> take) {
                int top = java.util.Collections.max(take);
                BitSet t = new BitSet();
                for (int v : take) if (v >= 0) t.set(v);
                long n = 0;
                int p = 0;
                for (long i = 0; i < cells && p < data.length; i++) {
                    int v = 0, shift = 0;
                    byte b;
                    do { b = data[p++]; v |= (b & 0x7f) << shift; shift += 7; } while (b < 0 && p < data.length);
                    if (v >= 0 && v <= top && t.get(v)) n++;
                }
                return n;
            }
            private int next(int p) { while (p < data.length && data[p] < 0) p++; return p + 1; }
            private void index() {
                starts = new int[(int) (cells + 63 >> 6)];
                int p = 0;
                for (long i = 0; i < cells; i++) {
                    if ((i & 63) == 0) starts[(int) (i >> 6)] = Math.min(p, data.length);
                    if (p < data.length) p = next(p);
                }
            }
        }

        // ------------------------------------------------------------ vanilla structure
        SchemContents structure(CompoundTag root) throws IOException {
            ListTag size = root.getListOrEmpty("size");
            box(0, 0, 0, size.getIntOr(0, 0), size.getIntOr(1, 0), size.getIntOr(2, 0));
            ListTag palette = root.contains("palette") ? root.getListOrEmpty("palette") : root.getListOrEmpty("palettes").getListOrEmpty(0);
            ListTag list = root.getListOrEmpty("blocks");
            // the list has no order to rely on: cell number and place in the list, sorted (the last entry for a cell counts)
            long[] order = new long[list.size()];
            int n = 0;
            for (int i = 0; i < list.size(); i++) {
                int[] at = ints(list.getCompoundOrEmpty(i), "pos");
                if (at != null && at[0] >= 0 && at[1] >= 0 && at[2] >= 0 && at[0] < sx && at[1] < sy && at[2] < sz) order[n++] = ((at[1] * sz + at[2]) * sx + at[0]) << 32 | i;
            }
            Arrays.sort(order, 0, n);
            int used = n;
            String[] names = new String[palette.size()];
            Cells cells = (x, y, z) -> {
                long cell = (y * sz + z) * sx + x;
                int k = Arrays.binarySearch(order, 0, used, cell << 32 | 0xffffffffL);
                k = k >= 0 ? k : -k - 2;
                if (k < 0 || order[k] >>> 32 != cell) return PaletteResolver.AIR;   // (not listed: the structure leaves the cell alone)
                int e = list.getCompoundOrEmpty((int) order[k]).getIntOr("state", -1);
                if (e < 0 || e >= names.length) return null;
                if (names[e] == null) names[e] = word(palette.getCompoundOrEmpty(e));
                return names[e].isEmpty() ? null : names[e].equals("minecraft:structure_void") ? PaletteResolver.AIR : names[e];
            };
            for (int i = 0; i < list.size(); i++) {
                CompoundTag b = list.getCompoundOrEmpty(i);
                if (b.get("nbt") instanceof CompoundTag nbt) block(ints(b, "pos"), id(nbt), nbt, cells);
            }
            for (Nbt.Tag t : root.getListOrEmpty("entities").items()) if (t instanceof CompoundTag c) {
                raw(doubles(c, "pos"), c.getCompoundOrEmpty("nbt"), 0);
            }
            place(new long[][] {{0, 0, 0, sx, sy, sz}}, List.of(new Origin("box corner", one(0, 0, 0))), cells);
            return new SchemContents(this, "structure", root.getIntOr("DataVersion", 0), cells, which -> {
                boolean[] take = new boolean[palette.size()];
                for (int i = 0; i < take.length; i++) take[i] = which.test(word(palette.getCompoundOrEmpty(i)));
                long c = 0;
                for (int i = 0; i < used; i++) {
                    int e = list.getCompoundOrEmpty((int) order[i]).getIntOr("state", -1);
                    if (e >= 0 && e < take.length && take[e]) c++;
                }
                return c;
            });
        }

        // ------------------------------------------------------------ MCEdit .schematic
        SchemContents legacy(CompoundTag root) throws IOException {
            size(root);
            byte[] blocks = root.getByteArray("Blocks"), data = root.getByteArray("Data"), add = root.getByteArray("AddBlocks");
            Cells cells = (x, y, z) -> {
                int i = (int) ((y * sz + z) * sx + x);
                if (i >= blocks.length) return null;
                return numbered(number(blocks, add, i), data != null && i < data.length ? data[i] & 15 : 0);
            };
            for (Nbt.Tag t : root.getListOrEmpty("TileEntities").items()) if (t instanceof CompoundTag c) block(xyz(c), id(c), c, cells);
            for (Nbt.Tag t : root.getListOrEmpty("Entities").items()) if (t instanceof CompoundTag c) raw(doubles(c, "Pos"), c, 0);
            // MCEdit and Schematica write an entity's position from the box's corner; where WorldEdit gives the corner's place in the world, the position is the world's
            worldEdit = root.contains("WEOriginX");
            List<Origin> origins = new ArrayList<>(List.of(new Origin("box corner", one(0, 0, 0))));
            if (worldEdit) origins.add(0, new Origin("world, by WEOrigin", one(-root.getDoubleOr("WEOriginX", 0), -root.getDoubleOr("WEOriginY", 0), -root.getDoubleOr("WEOriginZ", 0))));
            place(new long[][] {{0, 0, 0, sx, sy, sz}}, origins, cells);
            return new SchemContents(this, "legacy", root.getIntOr("DataVersion", 0), cells, which -> {
                boolean[] take = new boolean[4096];
                for (int i = 0; i < take.length; i++) take[i] = which.test(numbered(i, 0));
                long c = 0;
                for (int i = 0, n = (int) Math.min(sx * sy * sz, blocks.length); i < n; i++) if (take[number(blocks, add, i)]) c++;
                return c;
            });
        }

        private static int number(byte[] blocks, byte[] add, int i) {
            int id = blocks[i] & 0xff;
            if (add != null && (i >> 1) < add.length) id |= ((i & 1) == 0 ? add[i >> 1] & 15 : add[i >> 1] >> 4 & 15) << 8;
            return id;
        }

        private void size(CompoundTag root) throws IOException {
            box(0, 0, 0, root.getShortOr("Width", (short) 0) & 0xffff, root.getShortOr("Height", (short) 0) & 0xffff, root.getShortOr("Length", (short) 0) & 0xffff);
        }
    }

    // ---------------------------------------------------------------- small readers, for entries of any type

    /** A palette entry in the normal form; "" when it has no name. */
    private static String word(CompoundTag state) {
        PaletteResolver r = new PaletteResolver();
        if (!state.contains("Name") && state.get("id") instanceof StringTag n) state = new CompoundTag().put("Name", n).put("Properties", state.getCompoundOrEmpty("Properties"));   // (since 26.3)
        int id = r.resolve(state, 0);
        return id < 0 ? "" : r.state(id);
    }
    private static String word(String spec) {
        PaletteResolver r = new PaletteResolver();
        int id = r.resolve(spec, 0);
        return id < 0 ? "" : r.state(id);
    }

    /** Sponge writes Id, and since version 3 keeps the data apart in Data, which may have an id too. */
    private static String id(CompoundTag t) {
        CompoundTag d = t.getCompoundOrEmpty("Data");
        return t.getStringOr("Id", t.getStringOr("id", d.getStringOr("id", d.getStringOr("Id", ""))));
    }
    private static CompoundTag data(CompoundTag t) { return t.get("Data") instanceof CompoundTag d ? d : t; }
    /** The first of these lists that is there and not empty. */
    private static ListTag list(CompoundTag t, String... keys) {
        for (String k : keys) if (!t.getListOrEmpty(k).isEmpty()) return t.getListOrEmpty(k);
        return new ListTag();
    }

    /** x, y and z entries, or null if one is missing. */
    private static int[] xyz(CompoundTag t) {
        return t.get("x") instanceof NumericTag x && t.get("y") instanceof NumericTag y && t.get("z") instanceof NumericTag z
            ? new int[] {x.intValue(), y.intValue(), z.intValue()} : null;
    }
    /** Three whole numbers, from an int array or a list; null if it is neither. */
    private static int[] ints(CompoundTag t, String key) {
        int[] a = t.getIntArray(key);
        if (a != null) return a.length < 3 ? null : new int[] {a[0], a[1], a[2]};
        ListTag l = t.getListOrEmpty(key);
        return l.get(0) instanceof NumericTag x && l.get(1) instanceof NumericTag y && l.get(2) instanceof NumericTag z
            ? new int[] {x.intValue(), y.intValue(), z.intValue()} : null;
    }
    /** Three finite numbers from a list, or null. */
    private static double[] doubles(CompoundTag t, String key) {
        ListTag l = t.getListOrEmpty(key);
        if (!(l.get(0) instanceof NumericTag x && l.get(1) instanceof NumericTag y && l.get(2) instanceof NumericTag z)) return null;
        double[] p = {x.doubleValue(), y.doubleValue(), z.doubleValue()};
        return Double.isFinite(p[0]) && Double.isFinite(p[1]) && Double.isFinite(p[2]) ? p : null;
    }

    private static final String[] SIX = {"down", "up", "north", "south", "west", "east"}, TURN = {"south", "west", "north", "east"};

    /** A block of a {@code .schematic}: by name if a block entity can be in it or {@link Contents} looks at it beside one. */
    private static String numbered(int id, int data) {
        String six = "[facing=" + SIX[Math.min(data & 7, 5)] + "]", n;
        switch (id) {
            case 0: n = "air"; break;
            case 20: n = "glass"; break;
            case 23: n = "dispenser" + six; break;
            case 25: n = "note_block"; break;
            case 26: n = "bed"; break;
            case 27: n = "powered_rail"; break;
            case 28: n = "detector_rail"; break;
            case 52: n = "spawner"; break;
            case 54: n = "chest" + six; break;
            case 55: n = "redstone_wire"; break;
            case 61: case 62: n = "furnace" + six; break;
            case 63: n = "oak_sign"; break;
            case 66: n = "rail"; break;
            case 68: n = "oak_wall_sign"; break;
            case 84: n = "jukebox"; break;
            case 116: n = "enchanting_table"; break;
            case 117: n = "brewing_stand"; break;
            case 130: n = "ender_chest"; break;
            case 137: n = "command_block"; break;
            case 138: n = "beacon"; break;
            case 140: n = "flower_pot"; break;
            case 144: n = "skull"; break;
            case 146: n = "trapped_chest" + six; break;
            case 149: case 150: n = "comparator[facing=" + TURN[data & 3] + "]"; break;
            case 154: n = "hopper" + six; break;
            case 157: n = "activator_rail"; break;
            case 158: n = "dropper" + six; break;
            case 176: n = "standing_banner"; break;
            case 177: n = "wall_banner"; break;
            case 210: n = "repeating_command_block"; break;
            case 211: n = "chain_command_block"; break;
            case 255: n = "structure_block"; break;
            default:
                if (id < 219 || id > 234) return "legacy:" + id + ":" + data;
                n = "shulker_box" + six;
        }
        return "minecraft:" + n;
    }

    /** Ends a file that unpacks to more than it may. */
    private static final class Bounded extends FilterInputStream {
        private long left;
        Bounded(InputStream in, long max) { super(in); left = max; }
        @Override public int read() throws IOException {
            int b = super.read();
            if (b >= 0) count(1);
            return b;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) count(n);
            return n;
        }
        private void count(int n) throws IOException { if ((left -= n) < 0) throw new IOException("unpacks to too much"); }
    }
}
