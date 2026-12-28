package mcbc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the supply containers hold, as far as this client can know it.
 *
 * <ul>
 *   <li><b>Singleplayer:</b> read from the integrated server's own world (on its thread), so always current.</li>
 *   <li><b>On a server:</b> the client only learns a container's contents by opening it. Whenever the player (or
 *   the builder) opens a chest, barrel or shulker box, its contents are remembered for that position, and kept up
 *   to date while it stays open. A designated container never opened since joining is "not looked into yet".</li>
 * </ul>
 * Client thread only, except the singleplayer read, which posts its result back through a concurrent map.
 */
public final class SupplyStock {
    private SupplyStock() { }

    /** One container's contents and when they were read. */
    public record Seen(Map<Item, Integer> items, Map<Item, Integer> plain, long atMs, boolean live) {
        /** {@code plain}: what the bot may take ({@link SupplyStock#mayTake}). */
        public Seen { }
    }

    private static final Map<BlockPos, Seen> SEEN = new ConcurrentHashMap<>();
    private static BlockPos clicked;
    private static long clickedMs;
    private static int clickedMenu = -1;
    /** The menu that opened after the click; -1: none yet. */
    private static int shownMenu = -1;
    private static long lastServerRead;
    private static Object world;

    /** From SupplyClickMixin: the player right-clicked {@code pos} (it may be a container about to open). */
    public static void clicked(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        shownMenu = -1;
        if (!McbcMod.isContainer(mc.level.getBlockState(pos))) { clicked = null; return; }   // (an ender chest: its menu is not the last chest's)
        clicked = pos.immutable();
        clickedMs = System.currentTimeMillis();
        clickedMenu = mc.player == null ? -1 : mc.player.containerMenu.containerId;
    }

    /** Every client tick: forget everything on a world change; remember an open container's contents. */
    public static void tick(Minecraft mc) {
        if (mc.level != world) {
            world = mc.level;
            SEEN.clear();
            clicked = null;
        }
        if (mc.player == null || mc.level == null || clicked == null) return;
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == mc.player.inventoryMenu || !(menu instanceof ChestMenu || menu instanceof ShulkerBoxMenu)) {
            if (shownMenu != -1 || System.currentTimeMillis() - clickedMs > 5_000) clicked = null;
            return;
        }
        // The menu that opened after the click (a new container id), never one that was already open.
        if (menu.containerId == clickedMenu) return;
        if (shownMenu != -1 && menu.containerId != shownMenu) { clicked = null; return; }   // (another one, opened with no click on a block: a chest minecart)
        shownMenu = menu.containerId;
        if (!McbcMod.isContainer(mc.level.getBlockState(clicked))) return;
        note(clicked, menu, mc.player.getInventory());
    }

    /** Remember what the open container {@code menu} at {@code pos} holds now. The gathering run calls it just before it closes one it moved items
     *  in: it does both within one tick, so {@link #tick} never sees the contents after the move. */
    public static void note(BlockPos pos, AbstractContainerMenu menu, Inventory inv) {
        Map<Item, Integer> items = new HashMap<>(), plain = new HashMap<>();
        for (Slot slot : menu.slots) {
            if (slot.container == inv) continue;
            ItemStack s = slot.getItem();
            if (!s.isEmpty()) items.merge(s.getItem(), s.getCount(), Integer::sum);
            if (!s.isEmpty() && mayTake.test(s)) plain.merge(s.getItem(), s.getCount(), Integer::sum);
        }
        Seen seen = new Seen(items, plain, System.currentTimeMillis(), false);
        SEEN.put(pos.immutable(), seen);
        BlockPos other = McbcPort.otherHalf(pos);
        if (other != null) SEEN.put(other, seen); // a double chest's menu shows both halves
    }

    /** Singleplayer: re-read the supply containers from the integrated server, at most once a second. */
    private static void readServer(Minecraft mc, List<BlockPos> supplies) {
        var server = mc.getSingleplayerServer();
        if (server == null || mc.player == null || System.currentTimeMillis() - lastServerRead < 1_000) return;
        lastServerRead = System.currentTimeMillis();
        var uuid = mc.player.getUUID();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayer(uuid);
            if (player == null) return;
            var level = player.level();
            for (BlockPos p : supplies) {
                BlockState s = level.getBlockState(p);
                Container box = s.getBlock() instanceof ChestBlock chest ? ChestBlock.getContainer(chest, s, level, p, true)
                    : level.getBlockEntity(p) instanceof Container b ? b : null;
                if (box == null) {
                    SEEN.remove(p);
                    continue;
                }
                Map<Item, Integer> items = new HashMap<>(), plain = new HashMap<>();
                for (int i = 0; i < box.getContainerSize(); i++) {
                    ItemStack st = box.getItem(i);
                    if (!st.isEmpty()) items.merge(st.getItem(), st.getCount(), Integer::sum);
                    if (!st.isEmpty() && mayTake.test(st)) plain.merge(st.getItem(), st.getCount(), Integer::sum);
                }
                SEEN.put(p, new Seen(items, plain, System.currentTimeMillis(), true));
            }
        });
    }

    /** What may be taken out of a supply container ({@link Seen#plain}). Plain material unless what comes with the builder says otherwise. */
    public static volatile java.util.function.Predicate<ItemStack> mayTake = SupplyStock::plain;

    /** Plain material: not a box with things in it, not something the player gave a name. */
    public static boolean plain(ItemStack s) {
        var in = s.get(net.minecraft.core.component.DataComponents.CONTAINER);
        if (in != null && in.nonEmptyItemCopyStream().findAny().isPresent()) return false;
        return !s.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
    }

    /** The supply containers' stock, summed, with how many of them this client has no contents for. */
    public record Stock(Map<Item, Integer> items, int containers, int unknown, boolean live, long oldestMs) {
        public int count(Item item) {
            return items.getOrDefault(item, 0);
        }
    }

    public static Stock stock() { return stock(McbcBridge.supplies()); }

    public static Stock stock(List<BlockPos> supplies) {
        Minecraft mc = Minecraft.getInstance();
        readServer(mc, supplies);
        Map<Item, Integer> sum = new HashMap<>();
        int unknown = 0;
        boolean live = mc.getSingleplayerServer() != null;
        long oldest = Long.MAX_VALUE;
        List<Seen> counted = new ArrayList<>();
        for (BlockPos p : supplies) {
            Seen s = SEEN.get(p);
            if (s == null) {
                unknown++;
                continue;
            }
            // a double chest is one entry; both halves map to the same read, count it once
            boolean dup = false;
            for (Seen c : counted) if (c == s) dup = true;
            if (dup) continue;
            counted.add(s);
            oldest = Math.min(oldest, s.atMs());
            live &= s.live();
            for (var e : s.items().entrySet()) sum.merge(e.getKey(), e.getValue(), Integer::sum);
        }
        return new Stock(sum, supplies.size(), unknown, live && unknown == 0, oldest == Long.MAX_VALUE ? 0 : oldest);
    }

    /** What this client knows a supply container holds (read now in singleplayer), or null if nothing yet. */
    public static Map<Item, Integer> seenAt(BlockPos p) {
        Seen s = lastSeen(p);
        return s == null ? null : s.items();
    }

    /** {@link #seenAt} with when it was read. */
    public static Seen lastSeen(BlockPos p) {
        stock();
        return SEEN.get(p);
    }

    /** For the test hooks: what is known, per supply container. */
    public static Map<String, Object> describe() {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        Stock st = stock();
        m.put("containers", st.containers());
        m.put("unknown", st.unknown());
        m.put("live", st.live());
        Map<String, Integer> items = new java.util.TreeMap<>();
        for (var e : st.items().entrySet()) items.put(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.getKey()).toString(), e.getValue());
        m.put("items", items);
        return m;
    }
}
