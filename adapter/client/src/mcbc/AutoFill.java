package mcbc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import mcb.build.Site;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Singleplayer with commands allowed: when a build starts or resumes, what it needs and the player doesn't have is
 * put into the supply containers, on the integrated server. Never on a server, never in a world without commands.
 */
final class AutoFill {
    private AutoFill() { }

    /** Temporary blocks and scaffolding to have on hand: well over the 32 and 16 a build needs to start. */
    static final int TEMP = 256, SCAFFOLDING = 64;

    static boolean allowed(Minecraft mc) {
        var server = mc.getSingleplayerServer();
        if (!Config.autoFill || server == null || mc.player == null) return false;
        var p = server.getPlayerList().getPlayer(mc.player.getUUID());
        return p != null && p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    /** The temporary block to fill in: one the builder takes for that ({@link Site}: no kind the target uses, standing already or not). Null: none is left. */
    static Item temporary(mcb.build.Target target, Map<Item, Integer> want) {
        List<String> kinds = new ArrayList<>(List.of("dirt", "netherrack", "cobblestone"));
        kinds.addAll(List.of(Site.LOOSE));
        for (String k : kinds) {
            int state = mcb.build.StateInfo.defaultState(k);
            Item t = mcb.mc.BlockFacts.item(mcb.build.StateInfo.item[state]);
            if (!Site.uses(target, state) && !want.containsKey(t)) return t;
        }
        return null;
    }

    /** What the containers and the player should hold together when the build starts. */
    static Map<Item, Integer> want(Job job, mcb.build.BlockView world) {
        Map<Item, Integer> want = new LinkedHashMap<>();
        Site site = new Site(job.target, job.ox, job.oy, job.oz, null);
        for (var e : site.stillNeeded(world).entrySet()) {
            int n = e.getValue();
            want.merge(mcb.mc.BlockFacts.item(e.getKey()), n + Math.max(4, n / 10), Integer::sum);
        }
        if (job.fill != null) job.fill.need().forEach((it, n) -> want.merge(mcb.mc.BlockFacts.item(it), n, Integer::sum));
        Item temp = temporary(job.target, want);
        if (temp != null) want.put(temp, TEMP);
        want.merge(Items.SCAFFOLDING, SCAFFOLDING, Integer::sum);
        // (the buckets it pours from; lava last, as each bucket takes a slot: short of room, the blocks go in first)
        int water = site.bucketsNeeded(world, false), lava = site.bucketsNeeded(world, true);
        if (water > 0) want.merge(Items.WATER_BUCKET, water, Integer::sum);
        if (lava > 0) want.merge(Items.LAVA_BUCKET, lava, Integer::sum);
        return want;
    }

    /** Tops the job's containers up. Returns the line to tell the player, or null when there is nothing to say. */
    static String fill(Job job) {
        Minecraft mc = job.mc;
        if (!allowed(mc)) return null;
        if (!job.setup.autoFill()) return null;
        if (job.containers.isEmpty()) return "no supply containers, so nothing to fill: stand by a chest and /mcbc supply here";
        Map<Item, Integer> want = want(job, mcb.mc.Convert.view(mc.level));
        var server = mc.getSingleplayerServer();
        var uuid = mc.player.getUUID();
        List<BlockPos> spots = new ArrayList<>();
        for (Job.Container c : job.containers) spots.add(c.pos);
        try {
            return server.submit(() -> {
                var player = server.getPlayerList().getPlayer(uuid);
                var level = player.level();
                List<Container> boxes = new ArrayList<>();
                for (BlockPos p : spots) {
                    BlockState s = level.getBlockState(p);
                    Container box = s.getBlock() instanceof ChestBlock chest ? ChestBlock.getContainer(chest, s, level, p, true)
                        : level.getBlockEntity(p) instanceof Container b ? b : null;
                    if (box != null) boxes.add(box);
                }
                Map<Item, Integer> have = new LinkedHashMap<>();
                List<Container> all = new ArrayList<>(boxes);
                all.add(player.getInventory());
                for (Container box : all)
                    for (int i = 0; i < box.getContainerSize(); i++) {
                        ItemStack s = box.getItem(i);
                        if (!s.isEmpty()) have.merge(s.getItem(), s.getCount(), Integer::sum);
                    }
                int added = 0, noRoom = 0;
                for (var e : want.entrySet()) {
                    int left = e.getValue() - have.getOrDefault(e.getKey(), 0);
                    int max = new ItemStack(e.getKey()).getMaxStackSize();
                    for (Container box : boxes) {
                        for (int i = 0; i < box.getContainerSize() && left > 0; i++) {
                            ItemStack s = box.getItem(i);
                            int n;
                            if (s.isEmpty()) { n = Math.min(left, max); box.setItem(i, new ItemStack(e.getKey(), n)); }
                            else if (ItemStack.isSameItemSameComponents(s, new ItemStack(e.getKey())) && s.getCount() < max) { n = Math.min(left, max - s.getCount()); s.grow(n); }
                            else continue;
                            left -= n; added += n;
                        }
                        box.setChanged();
                    }
                    if (left > 0) noRoom += left;
                }
                if (noRoom > 0) return "filled the supply containers with " + added + " items; no room for " + noRoom + " more (add another chest)";
                return added > 0 ? "filled the supply containers with " + added + " items" : null;
            }).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            McbcMod.LOG.warn("[mcbc] autofill", e);
            return "could not fill the supply containers: " + e;
        }
    }
}
