package mcb.headless;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import mcb.bot.Filler;
import mcb.build.Fill;
import mcb.build.ItemInfo;
import mcb.env.Env;
import mcb.mc.BlockFacts;
import mcb.mc.GameItems;
import mcb.mc.GameStates;
import mcb.schem.Filling;
import mcb.schem.Schem;
import mcb.schem.SchemContents;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/**
 * The filling (mcbc.Job.fillUp) with a walking bot in a real server's world, redstone running: a small test chamber is written
 * as a structure file, read as the client mod reads it, built from chests with the client's planner settings, filled by
 * {@link Filler}, and then the world's own containers and minecarts are compared with the file.
 *
 * <p>{@code FillCheck file.nbt} only writes the chamber, for a game. Prints "fill check: PASS" (exit 0) or what is wrong (exit 1).
 */
public final class FillCheck {
    private static final ListTag PALETTE = new ListTag(), BLOCKS = new ListTag(), ENTITIES = new ListTag();

    private static CompoundTag item(int slot, String id, int n) {
        CompoundTag t = new CompoundTag();
        t.putByte("Slot", (byte) slot); t.putString("id", "minecraft:" + id); t.putInt("count", n);
        return t;
    }
    private static CompoundTag named(CompoundTag item, String name) {
        CompoundTag c = new CompoundTag();
        c.putString("minecraft:custom_name", name);
        item.put("components", c);
        return item;
    }
    private static ListTag at(int x, int y, int z) { ListTag l = new ListTag(); for (int v : new int[] {x, y, z}) l.add(IntTag.valueOf(v)); return l; }

    private static CompoundTag put(int x, int y, int z, String state, CompoundTag... items) {
        CompoundTag p = new CompoundTag(), b = new CompoundTag(), nbt = new CompoundTag();
        int k = state.indexOf('[');
        p.putString("Name", "minecraft:" + (k < 0 ? state : state.substring(0, k)));
        if (k >= 0) {
            CompoundTag props = new CompoundTag();
            for (String kv : state.substring(k + 1, state.length() - 1).split(",")) props.putString(kv.split("=")[0], kv.split("=")[1]);
            p.put("Properties", props);
        }
        PALETTE.add(p);
        b.put("pos", at(x, y, z)); b.putInt("state", PALETTE.size() - 1);
        nbt.putString("id", p.getStringOr("Name", ""));
        ListTag l = new ListTag();
        for (CompoundTag i : items) l.add(i);
        if (items.length > 0) nbt.put("Items", l);
        b.put("nbt", nbt);
        BLOCKS.add(b);
        return nbt;
    }
    private static void cart(double x, int y, double z, String kind) {
        CompoundTag e = new CompoundTag(), nbt = new CompoundTag();
        nbt.putString("id", "minecraft:" + kind);
        ListTag p = new ListTag();
        for (double v : new double[] {x, y + 0.0625, z}) p.add(DoubleTag.valueOf(v));
        e.put("pos", p); e.put("blockPos", at((int) x, y, (int) z)); e.put("nbt", nbt);
        ENTITIES.add(e);
    }

    /** One of each kind, in a room of 9 x 8 x 7. */
    static CompoundTag chamber() {
        put(0, 0, 0, "dispenser[facing=up,triggered=false]", item(0, "arrow", 64), item(4, "arrow", 10), item(8, "water_bucket", 1));
        put(2, 0, 0, "dropper[facing=up,triggered=false]", item(4, "cobblestone", 1), named(item(5, "paper", 1), "a letter"));
        CompoundTag sign = put(4, 0, 0, "oak_sign[rotation=0,waterlogged=false]"), text = new CompoundTag();
        ListTag lines = new ListTag();
        for (String s : new String[] {"filled?", "", "", ""}) lines.add(net.minecraft.nbt.StringTag.valueOf(s));
        text.put("messages", lines);
        sign.put("front_text", text);
        put(6, 0, 0, "furnace[facing=south,lit=false]", item(1, "coal", 5));
        // (out of reach from the ground)
        for (int y = 0; y < 7; y++) put(8, y, 0, "smooth_stone");
        put(8, 7, 0, "dispenser[facing=up,triggered=false]", item(3, "arrow", 3));
        // an item filter for gold, with renamed fillers
        put(0, 0, 2, "smooth_stone"); put(1, 0, 2, "smooth_stone"); put(2, 0, 2, "smooth_stone"); put(0, 1, 2, "smooth_stone");
        put(1, 1, 2, "hopper[enabled=true,facing=west]", item(0, "gold_ingot", 41), named(item(1, "stick", 1), "x"), named(item(2, "stick", 1), "x"), named(item(3, "stick", 1), "x"), named(item(4, "stick", 1), "x"));
        put(2, 1, 2, "comparator[facing=west,mode=compare,powered=true]");
        put(6, 0, 2, "chest[facing=south,type=single,waterlogged=false]", item(0, "wheat", 9));
        // a clock: two hoppers that pass redstone to and fro
        put(0, 0, 4, "hopper[enabled=true,facing=east]", item(0, "redstone", 5));
        put(1, 0, 4, "hopper[enabled=true,facing=west]", item(0, "redstone", 2));
        put(2, 0, 4, "comparator[facing=west,mode=compare,powered=false]");
        for (int x = 0; x < 6; x++) put(x, 0, 6, "rail[shape=east_west,waterlogged=false]");
        cart(1.5, 0, 6.5, "minecart");
        cart(4.5, 0, 6.5, "chest_minecart");
        CompoundTag r = new CompoundTag();
        r.put("size", at(9, 8, 7)); r.put("palette", PALETTE); r.put("blocks", BLOCKS); r.put("entities", ENTITIES); r.putInt("DataVersion", GameStates.CURRENT);
        return r;
    }

    private static final List<String> WRONG = new ArrayList<>();
    private static void check(String what, Object want, Object got) { if (!want.equals(got)) WRONG.add(what + ": " + got + ", not " + want); }

    public static void main(String[] a) throws Exception {
        if (a.length > 0) { NbtIo.writeCompressed(chamber(), Path.of(a[0])); System.out.println("written: " + a[0]); return; }
        Env env = Env.boot(Files.createTempDirectory("mcb-fill-"));
        Path file = Files.createTempFile("fillroom", ".nbt");
        NbtIo.writeCompressed(chamber(), file);
        Schem s = GameStates.reader().read(file);
        s.filling = Filling.of(SchemContents.read(file), new GameItems());
        s = s.keepingHeight();
        Schem schem = s;
        mcb.build.StateInfo.init();
        Fill[] fill = {null};
        boolean less = Boolean.getBoolean("short");   // (-Dshort=true: too few arrows and no bucket)
        ClientRun.beforeSurvey = (c, b) -> {
            Fill f = new Fill(schem, new mcb.build.Target(schem));
            f.fillers(i -> 0, i -> false);
            var need = f.need();
            for (BlockPos p : BlockPos.betweenClosed(c.player.blockPosition().offset(-24, -1, -16), c.player.blockPosition().offset(24, 4, 0))) {
                if (!(env.level.getBlockEntity(p) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity box)) continue;
                for (int i = 0; i < box.getContainerSize(); i++) if (box.getItem(i).isEmpty() && !need.isEmpty()) {
                    var e = need.entrySet().iterator().next();
                    String name = ItemInfo.name(e.getKey());
                    if (less && name.equals("water_bucket")) { need.remove(e.getKey()); i--; continue; }
                    int most = ItemInfo.maxStack(e.getKey()), n = Math.min(most, less && name.equals("arrow") ? 4 : e.getValue());
                    box.setItem(i, new ItemStack(BlockFacts.item(e.getKey()), n));
                    if (n >= e.getValue() || less && name.equals("arrow")) need.remove(e.getKey()); else need.put(e.getKey(), e.getValue() - n);
                }
            }
            if (!need.isEmpty()) WRONG.add("no room in the chests for " + need);
        };
        ClientRun.afterBuild = (c, b, site) -> {
            fill[0] = new Fill(schem, site.target);
            long t0 = c.ticks;
            new Filler(b, fill[0], site, m -> System.out.println("[t" + (c.ticks - t0) + "] " + m)).run();
            System.out.println("built in " + b.ticks + " ticks (the filling with it), filled in " + (c.ticks - t0) + " ticks: " + fill[0].done() + "; not: " + fill[0].gaps(ItemInfo::name, i -> null).text());
            System.out.println("left out: " + fill[0].left.text());
            look(env, site, fill[0], less);
        };
        ClientRun.Outcome o = ClientRun.run(env, schem);
        check("build", "done", o.status);
        check("judged", true, o.judge.passStrict);
        check("temporary blocks left", 0L, o.scaffoldLeft);
        check("died", false, o.died);
        for (String w : WRONG) System.out.println("fill check: " + w);
        System.out.println("fill check: " + (WRONG.isEmpty() ? "PASS" : "FAIL"));
        System.exit(WRONG.isEmpty() ? 0 : 1);
    }

    /** What the world holds against the file. */
    private static void look(Env env, mcb.build.Site site, Fill fill, boolean less) {
        int clock = 0;
        Map<String, String> want = new TreeMap<>(), got = new TreeMap<>();
        for (Fill.Box b : fill.boxes) {
            Container box = (Container) env.level.getBlockEntity(new BlockPos(site.ox + b.x, site.oy + b.y, site.oz + b.z));
            if (!b.ring.isEmpty()) { for (int i = 0; i < 5; i++) clock += box.getItem(i).getCount(); continue; }
            for (int i = 0; i < box.getContainerSize(); i++) if (!box.getItem(i).isEmpty()) got.put(b.x + "," + b.y + "," + b.z + "/" + i, box.getItem(i).toString());
            for (Fill.Slot w : b.slots) want.put(b.x + "," + b.y + "," + b.z + "/" + w.slot, new ItemStack(BlockFacts.item(w.item), w.want).toString());
        }
        if (less) {   // (4 arrows for three slots: one each, and one more)
            want.remove("0,0,0/8"); want.put("0,0,0/0", "2 minecraft:arrow"); want.put("0,0,0/4", "1 minecraft:arrow"); want.put("8,7,0/3", "1 minecraft:arrow");
        }
        check("containers", want, got);
        check("redstone in the clock", 7, clock);
        TreeMap<String, Integer> carts = new TreeMap<>();
        int[] l = mcb.mc.Convert.carts(env.level, site.ox, site.oy, site.oz, site.ox + 9, site.oy + 8, site.oz + 7);
        for (int k = 0; k + 3 < l.length; k += 4) carts.merge(ItemInfo.name(l[k + 3]), 1, Integer::sum);
        check("minecarts", Map.of("minecart", 1, "chest_minecart", 1), carts);
    }
}
