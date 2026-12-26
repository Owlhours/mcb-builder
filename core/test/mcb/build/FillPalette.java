package mcb.build;

import static mcb.build.SimplePalette.*;

import java.util.List;
import java.util.function.Function;
import mcb.schem.FileStack;
import mcb.schem.Filling;
import mcb.schem.Nbt;
import mcb.schem.Nbt.CompoundTag;
import mcb.schem.SchemContents;
import mcb.schem.Schem;

/**
 * The simple palette with a few of its states and items renamed for the tests of the filling: dispensers, hoppers, rails, buckets,
 * sticks, carts. {@link #tables()} before, {@link #restore()} after.
 */
public final class FillPalette {
    private FillPalette() { }

    public static final int DISPENSER = DOOR_SHUT, DROPPER_EAST = DOOR_OPEN, HOPPER_EAST = IRON_DOOR_SHUT, HOPPER_WEST = GATE_SHUT, HOPPER_DOWN = GATE_OPEN, RAIL = HATCH_SHUT, LIVE_RAIL = HATCH_OPEN;
    private static final int[] STATES = {DISPENSER, DROPPER_EAST, HOPPER_EAST, HOPPER_WEST, HOPPER_DOWN, RAIL, LIVE_RAIL};
    private static final String[] NAMES = {"dispenser[facing=up,triggered=false]", "dropper[facing=east,triggered=false]", "hopper[enabled=true,facing=east]", "hopper[enabled=true,facing=west]",
        "hopper[enabled=true,facing=down]", "rail[shape=north_south]", "activator_rail[powered=true,shape=north_south]"};
    /** Items: what the palette calls stone, dirt ... has these names here. */
    public static final int ARROW = I_STONE, GOLD = I_DIRT, STICK = I_GRASS, WATER_BUCKET = I_PLANKS, MINECART = I_GLASS, TNT_CART = I_SLAB, BUTTON = I_LADDER, SIGN = I_TORCH, SPRUCE_BUTTON = I_LANTERN;
    private static final int[] ITEMS = {ARROW, GOLD, STICK, WATER_BUCKET, MINECART, TNT_CART, BUTTON, SIGN, SPRUCE_BUTTON};
    private static final String[] ITEM_NAMES = {"arrow", "gold_ingot", "stick", "water_bucket", "minecart", "tnt_minecart", "oak_button", "oak_sign", "spruce_button"};
    private static final int[] MOST = {64, 64, 64, 1, 1, 1, 64, 16, 64};
    private static String[] was, wasItems;

    public static void tables() {
        SimplePalette.install();
        was = StateInfo.name.clone(); wasItems = ItemInfo.name.clone();
        for (int i = 0; i < STATES.length; i++) StateInfo.name[STATES[i]] = NAMES[i];
        for (int i = 0; i < ITEMS.length; i++) { ItemInfo.name[ITEMS[i]] = ITEM_NAMES[i]; ItemInfo.maxStack[ITEMS[i]] = MOST[i]; }
    }
    public static void restore() {
        System.arraycopy(was, 0, StateInfo.name, 0, was.length);
        System.arraycopy(wasItems, 0, ItemInfo.name, 0, wasItems.length);
        for (int it : ITEMS) ItemInfo.maxStack[it] = 64;
    }

    static final Filling.Items GAME = new Filling.Items() {
        @Override public FileStack today(CompoundTag t, int version) { return new FileStack(-1, t.getStringOr("id", ""), t.getIntOr("count", 1), t.contains("components"), 0); }
        @Override public int most(String id) { return ItemInfo.maxStack(ItemInfo.byName(id.substring(10))); }
    };

    /** A build in the making: one layer or more of blocks and what is in them. */
    public static final class Plan {
        private final int sx, sy, sz;
        private final char[] ids;
        private final Nbt.ListTag palette = new Nbt.ListTag(), blocks = new Nbt.ListTag(), entities = new Nbt.ListTag();
        public Plan(int sx, int sy, int sz) { this.sx = sx; this.sy = sy; this.sz = sz; ids = new char[sx * sy * sz]; }

        /** {@code items}: "slot count name" each, a "!" after the name for one with a name of its own. */
        public Plan put(int x, int y, int z, int state, String... items) {
            ids[(y * sz + z) * sx + x] = (char) state;
            return raw(x, y, z, StateInfo.name(state), items);
        }
        /** A comparator: in the file only (the palette has none). */
        public Plan comparator(int x, int y, int z, String facing) { return raw(x, y, z, "comparator[facing=" + facing + "]"); }
        private Plan raw(int x, int y, int z, String state, String... items) {
            CompoundTag p = tag("Name", "minecraft:" + state.replaceAll("\\[.*", "")), props = new CompoundTag();
            if (state.contains("[")) for (String kv : state.substring(state.indexOf('[') + 1, state.length() - 1).split(",")) props.put(kv.split("=")[0], new Nbt.StringTag(kv.split("=")[1]));
            p.put("Properties", props);
            palette.add(p);
            CompoundTag b = tag("pos", at(x, y, z)), nbt = new CompoundTag();
            b.put("state", Nbt.NumericTag.ofInt(palette.size() - 1));
            Nbt.ListTag l = new Nbt.ListTag();
            for (String s : items) {
                String[] w = s.split(" ");
                CompoundTag i = tag("id", "minecraft:" + w[2].replace("!", ""));
                i.put("Slot", Nbt.NumericTag.ofByte(Byte.parseByte(w[0]))); i.put("count", Nbt.NumericTag.ofInt(Integer.parseInt(w[1])));
                if (w[2].endsWith("!")) i.put("components", tag("minecraft:custom_name", "x"));
                l.add(i);
            }
            nbt.put("Items", l);
            if (items.length > 0) b.put("nbt", nbt);
            blocks.add(b);
            return this;
        }
        public Plan cart(int x, int y, int z, String kind) {
            CompoundTag e = new CompoundTag();
            Nbt.ListTag p = new Nbt.ListTag();
            for (double d : new double[] {x + 0.5, y + 0.06, z + 0.5}) p.add(Nbt.NumericTag.ofDouble(d));
            e.put("pos", p); e.put("nbt", tag("id", "minecraft:" + kind));
            entities.add(e);
            return this;
        }
        public Schem schem() {
            Schem s = new Schem(sx, sy, sz, ids);
            CompoundTag r = new CompoundTag();
            r.put("size", at(sx, sy, sz)); r.put("palette", palette); r.put("blocks", blocks); r.put("entities", entities);
            try { s.filling = Filling.of(SchemContents.of(r), GAME); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
            return s;
        }
        public Fill fill() { Schem s = schem(); return new Fill(s, new Target(s)); }

        private static CompoundTag tag(String k, Object v) { CompoundTag t = new CompoundTag(); t.put(k, v instanceof String s ? new Nbt.StringTag(s) : (Nbt.Tag) v); return t; }
        private static Nbt.ListTag at(int... c) { Nbt.ListTag l = new Nbt.ListTag(); for (int v : c) l.add(Nbt.NumericTag.ofInt(v)); return l; }
    }

    /** An item filter for gold at (x, 0, 0), read from the east. */
    public static Plan filter(Plan p, int x, String filler) {
        return p.put(x, 0, 0, HOPPER_DOWN, "0 41 gold_ingot", "1 1 " + filler, "2 1 " + filler, "3 1 " + filler, "4 1 " + filler).comparator(x + 1, 0, 0, "west");
    }
}
