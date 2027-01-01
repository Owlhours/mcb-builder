package mcbc;

import java.util.LinkedHashMap;
import java.util.Map;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.bot.KitPicker;
import mcb.bot.Rules;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * The builder's own fight (MCB_FIGHT) and meal (MCB_EAT) while a build is paused for low health or hunger ({@link Job}, fightMobs):
 * the builder's loop does not run then, and the player would stand there and be struck. When a mob is worth a fight or a meal is due, a
 * {@link Builder} on a small grid round the player gets the controls, on a thread of its own as in a {@link Job}, until it is done. Nothing
 * here decides about a fight: that is {@link Builder#careFight}. Only in a survival launch ({@link Config#survivalLaunch}).
 */
public final class Rest {
    /** Half the width of the grid round the player, and how far it goes up and down. */
    private static final int R = 9, UP = 6, DOWN = 5;
    /** A hostile mob within this many blocks is worth asking the builder about (its creeper distance, 7, and one more). */
    private static final double LOOK = 8;

    private static Rest current;
    /** The last fight's builder (which mobs it gave up on), and when it ended (client ticks). */
    private static Builder lastFight;
    private static long now, lastEnd;
    /** The player's health at the last look, and when it last fell. */
    private static float lastHealth;
    private static long hurtAt = -1;
    /** No meal before this tick: the last one brought nothing (tried again after 10 s, so that whoever waits for it can give up). */
    private static long mealAfter;
    /** For the tests. */
    public static int fights, meals;

    private final Minecraft mc = Minecraft.getInstance();
    private final LocalClient client = new LocalClient(mc);
    private final BotInput input = new BotInput();
    private final boolean meal;
    private final float health0;
    private final int food0;
    private Builder builder;
    private Thread thread;
    private volatile boolean finished;
    private volatile Throwable crash;
    private boolean started, late;
    private final long from = now;

    private Rest(boolean meal) { this.meal = meal; health0 = mc.player.getHealth(); food0 = mc.player.getFoodData().getFoodLevel(); }

    public static boolean on() { return Config.survivalLaunch; }
    static LocalClient hands() { Rest c = current; return c != null && c.started && !c.finished ? c.client : null; }
    public static boolean busy() { return current != null; }

    /**
     * Every client tick of the pause. True: it has the player now.
     */
    public static boolean tick(Minecraft mc, java.util.function.Consumer<String> note) {
        now++;
        if (!on()) return false;
        float hp = mc.player.getHealth();
        if (hp < lastHealth - 0.01f) hurtAt = now;
        lastHealth = hp;
        Rest c = current;
        if (c == null) {
            c = due(mc);
            if (c == null) return false;
            current = c;
        }
        if (!c.started) c.start();
        if (c.step()) return true;
        c.end(note);
        return false;
    }

    /** Hostile mobs within r blocks of the player. */
    public static int mobs(Minecraft mc, double r) {
        int n = 0;
        for (Entity e : mc.level.entitiesForRendering()) if (Hooks.foe.test(e) && e.isAlive() && e.distanceTo(mc.player) <= r) n++;
        return n;
    }

    /** What is due now, or null. Cheap unless a hostile mob is close. */
    private static Rest due(Minecraft mc) {
        var p = mc.player;
        if (p.isDeadOrDying() || mc.gui.screen() != null) return null;
        boolean near = false;
        for (Entity e : mc.level.entitiesForRendering()) if (Hooks.foe.test(e) && e.isAlive() && e.distanceTo(p) <= LOOK) { near = true; break; }
        if (near) {
            Rest c = new Rest(false);
            c.builder = c.planner();
            if (c.builder.fightDue()) return c;
        }
        // (a meal needs a second and a half on the ground)
        if (now % 10 == 0 && now >= mealAfter && p.onGround() && !p.isShiftKeyDown() && (p.getFoodData().getFoodLevel() <= 14 || p.getFoodData().getFoodLevel() < 20 && p.getHealth() < 20)) {
            Rest c = new Rest(true);
            c.builder = c.planner();
            if (c.builder.mealDue()) return c;
        }
        return null;
    }

    /** A builder with nothing to build, on the land round the player. */
    private Builder planner() {
        StateInfo.init();
        ClientLevel level = mc.level;
        BlockPos at = mc.player.blockPosition();
        int y0 = Math.max(level.getMinY(), at.getY() - DOWN), y1 = Math.min(level.getMaxY(), at.getY() + UP), n = 2 * R + 1;
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        Grid.Outside world = (x, y, z) -> {
            if (!LocalClient.loaded(level, x, z)) return stone;
            int id = Block.getId(level.getBlockState(new BlockPos(x, y, z)));
            return StateInfo.air[id] ? 0 : id;
        };
        Target nothing = new Target(new mcb.schem.Schem(1, 1, 1, new char[1]));
        int oy = Math.max(y0 + 1, at.getY());
        Grid g = new Grid(at.getX(), oy, at.getZ(), 1, 1, 1, new char[1], at.getX() - R, y0, at.getZ() - R, n, n, y1 - y0 + 1, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), false);
        g.outside = world;
        for (int y = y0; y <= y1; y++) for (int z = at.getZ() - R; z <= at.getZ() + R; z++) for (int x = at.getX() - R; x <= at.getX() + R; x++) g.cur[g.idx(x, y, z)] = (char) world.get(x, y, z);
        Map<Integer, Integer> have = new LinkedHashMap<>();
        Builder b = new Builder(client, g, new Site(nothing, at.getX(), oy, at.getZ(), have), new ClientOracle(client), Rules.client(Config.maxFall16));
        b.maxTicks = Long.MAX_VALUE;
        Job.addFoods(b.foods);
        Job.lastFoods(b.lastFoods);
        if (starving(mc.player)) b.foods.add(net.minecraft.world.item.Item.getId(net.minecraft.world.item.Items.ROTTEN_FLESH));
        KitPicker.Kit kit = b.pickKit();
        b.bareHands = b.backStep = true;
        if (kit.sword < 0) b.swordItem = KitPicker.weapon(kit);
        // (a mob it gave up on is left alone for a while, but not one that strikes)
        if (lastFight != null && hurtAt < lastEnd) b.rememberFights(lastFight, now - lastEnd);
        if (lastFight != null) b.carryHiss(lastFight, now - lastEnd);
        return b;
    }

    private void start() {
        started = true;
        client.clearChanges();
        client.takeLoadedChunks();
        builder = planner();
        mc.player.input = input;
        thread = new Thread(this::run, "MCB rest");
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        try {
            client.awaitFirstTurn();
            if (meal) builder.careMeal();
            else builder.careFight();
        } catch (LocalClient.Stop s) {
            // (the build ended or the player took over)
        } catch (Throwable t) {
            crash = t;
        } finally {
            finished = true;
            client.finish();
        }
    }

    /** One tick of the builder's thread, as {@link Job#mainTick}; false: it is done. */
    private boolean step() {
        if (finished) return false;
        if (mc.player != client.player || mc.player.isDeadOrDying()) { halt(); return false; }
        if (!late) client.giveTurn();
        boolean back;
        try { back = client.awaitTurn(late ? 0 : Config.maxThinkMs); } catch (InterruptedException e) { back = false; }
        late = !back;
        if (late) { input.release(); Driver.clearClicks(); return true; }
        if (finished) return false;
        apply(client.frame);
        return true;
    }

    private void apply(LocalClient.Frame f) {
        var p = mc.player;
        if (p.input != input) p.input = input;
        input.forward = f.forward; input.back = f.back; input.left = f.left; input.right = f.right;
        input.jump = f.jump; input.sneak = f.sneak; input.sprint = f.sprint;
        float yaw = p.getYRot() + net.minecraft.util.Mth.wrapDegrees(f.yaw - p.getYRot());
        p.setYRot(yaw);
        p.setXRot(f.pitch);
        p.setYHeadRot(yaw);
        boolean screen = mc.gui.screen() != null;
        if (f.slot >= 0 && !screen && f.slot != p.getInventory().getSelectedSlot()) p.getInventory().setSelectedSlot(f.slot);
        if (f.closeScreen) {
            if (screen || p.containerMenu != p.inventoryMenu) p.closeContainer();
        } else if (f.openInventory && !screen) {
            mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(p));
        } else if (f.slotClick != null && (screen || p.containerMenu != p.inventoryMenu)) {
            mc.gameMode.handleContainerInput(p.containerMenu.containerId, f.slotClick[0], f.slotClick[1], net.minecraft.world.inventory.ContainerInput.values()[f.slotClick[2]], p);
        }
        if (!screen) Driver.setClicks(f); else Driver.clearClicks();
    }

    private void halt() {
        client.stopAsked = true;
        if (thread != null && thread.isAlive()) {
            client.giveTurn();
            try { thread.join(3000); } catch (InterruptedException ignored) { }
        }
        finished = true;
    }

    private void end(java.util.function.Consumer<String> note) {
        current = null;
        input.release();
        Driver.clearClicks();
        var p = mc.player;
        if (p != null) {
            if (p.input == input) p.input = new KeyboardInput(mc.options);
            if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen) p.closeContainer();
        }
        if (started && !meal) { lastFight = builder; lastEnd = now; }
        if (started && meal && p != null && p.getFoodData().getFoodLevel() <= food0) mealAfter = now + 200;
        if (crash != null) McbcMod.LOG.error("[mcbc] rest", crash);
        if (!started || p == null || note == null) return;
        String how = String.format(java.util.Locale.ROOT, "%d ticks, health %.1f -> %.1f, food %d -> %d", now - from, health0, p.getHealth(), food0, p.getFoodData().getFoodLevel());
        if (crash != null) note.accept("  the rest broke off: " + crash);
        else if (meal) { meals++; note.accept("  ate (" + how + ")"); }
        else { fights++; note.accept("  fought (" + how + ")"); }
    }

    /** The build goes on or is over, or the player has the controls: the player is let go at once. */
    public static void stop() {
        Rest c = current;
        if (c == null) return;
        if (c.started) c.halt();
        c.end(null);
    }

    private static final java.util.Set<Integer> FOODS = new java.util.HashSet<>();
    /** What the bot eats (the builder's list). */
    public static boolean food(net.minecraft.world.item.Item i) {
        if (FOODS.isEmpty()) Job.addFoods(FOODS);
        return FOODS.contains(net.minecraft.world.item.Item.getId(i));
    }

    /** Too hungry to run (food 6) and nothing better carried: then rotten flesh is food as well. It gives 4 and its hunger takes about 1 back. */
    private static boolean starving(net.minecraft.client.player.LocalPlayer p) {
        if (p.getFoodData().getFoodLevel() > 6) return false;
        for (int i = 0; i < 36; i++) if (food(p.getInventory().getItem(i).getItem())) return false;
        return true;
    }
}
