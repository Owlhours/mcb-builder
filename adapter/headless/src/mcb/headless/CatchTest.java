package mcb.headless;

import java.nio.file.Paths;
import mcb.bot.Body;
import mcb.bot.Grid;
import mcb.bot.Rules;
import mcb.env.BotClient;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * (deaths experiment) The scaffolding catch, tested on purpose: the bot walks (or sprints) off a one-block ledge at
 * height H above a floor and falls; with MCB_CATCH off, the damage is the harness's plain fall damage (checked against
 * vanilla's floor(fall - 3), x0.2 on hay, 0 into water); with it on, the bot's own {@link Body} catch code acts.
 * Run with MCB_HARNESS_FALLS=1 (the harness only hurts a falling player with it).
 *   java ... mcb.headless.CatchTest [heights=4,5,...] [floors=stone,grass,...]
 * One line per trial: floor H mode approach hpLost expected catch-counters.
 */
public final class CatchTest {
    static Env env; static int gy;
    static final boolean TRACE = System.getenv("CT_TRACE") != null;
    /** -Dshadow=true: a second player on a copy of the site 24 blocks south ("the shadow") gets the bot's position each
     *  tick only as a client would send it (ServerboundMovePlayerPacket + the input packet for sneak), so its fall
     *  damage comes from the server's own packet path (ServerGamePacketListenerImpl.handleMovePlayer ->
     *  doCheckFallDamage), as on a real server; run WITHOUT MCB_HARNESS_FALLS. The bot's scaffolding is copied over in
     *  the same tick. Its health loss is the last column. */
    static final boolean SHADOW = Boolean.getBoolean("shadow");
    static final int SH = 24;

    static void set(int x, int y, int z, BlockState s) { env.level.setBlock(new BlockPos(x, y, z), s, 3); }

    public static void main(String[] a) throws Exception {
        String hs = a.length > 0 ? a[0] : "4,5,6,7,8,10,12,15,20,25,30,40,50,53,60";
        String fs = a.length > 1 ? a[1] : "stone,grass,hay,water,scaftop,slab,wall";
        env = Env.boot(Paths.get(System.getenv().getOrDefault("MCB_WORK", "/work/w") + "/tmp/catchtest-" + ProcessHandle.current().pid()));
        env.setFallDamage(true);
        env.setBlockDrops(true);
        gy = env.level.getMinY();
        while (!env.level.getBlockState(new BlockPos(0, gy, 0)).isAir()) gy++;
        int trial = 0;
        System.out.println("floor\tH\tmode\tapproach\thpLost\texpected\tcatch");
        for (String floor : fs.split(","))
            for (String h : hs.split(","))
                for (String mode : new String[] {"off", "catch"})
                    for (String appr : new String[] {"walk", "sprint"}) {
                        int H = Integer.parseInt(h);
                        int x0 = 64 * (trial % 40) + 8, z0 = 64 * (trial / 40) + 8;
                        trial++;
                        System.out.println(run(floor, H, mode.equals("catch"), appr.equals("sprint"), x0, z0));
                    }
        System.exit(0);
    }

    /** Floor at y = gy (top face at gy for full blocks: the floor block is at gy-1 ... the ground itself). */
    static String run(String floor, int H, boolean catchOn, boolean sprint, int x0, int z0) {
        env.pinSite(x0 - 8, z0 - 8, x0 + 8, z0 + 8, x0, z0);
        int fy = gy;   // the cell the feet land in (on top of the ground block at gy-1)
        // the floor under the landing column (x0+1 .. x0+3, z0): replace the ground's top
        for (int dx = 0; dx <= 4; dx++) for (int dz = -2; dz <= 2; dz++) {
            int x = x0 + dx, z = z0 + dz;
            switch (floor) {
                case "stone" -> set(x, fy - 1, z, Blocks.STONE.defaultBlockState());
                case "grass" -> set(x, fy - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                case "hay" -> set(x, fy - 1, z, Blocks.HAY_BLOCK.defaultBlockState());
                case "water" -> set(x, fy - 1, z, Blocks.WATER.defaultBlockState());
                case "scaftop" -> { set(x, fy - 1, z, Blocks.STONE.defaultBlockState()); if (dx > 0) set(x, fy, z, Blocks.SCAFFOLDING.defaultBlockState()); }
                case "slab" -> { set(x, fy - 1, z, Blocks.STONE.defaultBlockState()); if (dx > 0) set(x, fy, z, Blocks.STONE_SLAB.defaultBlockState()); }
                case "wall" -> set(x, fy - 1, z, Blocks.STONE.defaultBlockState());
                case "fence" -> { set(x, fy - 1, z, Blocks.STONE.defaultBlockState()); if (dx > 0) set(x, fy, z, Blocks.OAK_FENCE.defaultBlockState()); }   // (gasearch)
                case "carpet" -> { set(x, fy - 1, z, Blocks.STONE.defaultBlockState()); if (dx > 0) set(x, fy, z, Blocks.MOSS_CARPET.defaultBlockState()); }   // (gasearch)
                case "stairs" -> { set(x, fy - 1, z, Blocks.STONE.defaultBlockState()); if (dx > 0) set(x, fy, z, Blocks.STONE_STAIRS.defaultBlockState()); }   // (gasearch)
                case "lantern" -> { set(x, fy - 1, z, Blocks.STONE.defaultBlockState()); if (dx > 0) set(x, fy, z, Blocks.LANTERN.defaultBlockState()); }   // (gasearch)
                case "chain" -> { set(x, fy - 1, z, Blocks.STONE.defaultBlockState()); if (dx > 0) set(x, fy, z, Blocks.IRON_CHAIN.defaultBlockState()); }   // (gasearch)
                // (default3 12-13) "<type>1": the special block only in a 1-wide strip along the fall (dz = 0), plain stone
                // floor beside it: the common case in builds (a fence line, a carpet strip), where a neighbour can hold a piece
                case "fence1", "carpet1", "stairs1", "lantern1", "chain1", "slab1" -> { set(x, fy - 1, z, Blocks.STONE.defaultBlockState()); if (dx > 0 && dz == 0) set(x, fy, z, switch (floor) {
                    case "fence1" -> Blocks.OAK_FENCE.defaultBlockState(); case "carpet1" -> Blocks.MOSS_CARPET.defaultBlockState();
                    case "stairs1" -> Blocks.STONE_STAIRS.defaultBlockState(); case "lantern1" -> Blocks.LANTERN.defaultBlockState();
                    case "chain1" -> Blocks.IRON_CHAIN.defaultBlockState(); default -> Blocks.STONE_SLAB.defaultBlockState(); }); }
                default -> throw new IllegalArgumentException(floor);
            }
        }
        // the ledge: a stone column at x0 up to the stand height (a wall to fall along), the bot on top, facing +x
        int top = fy + H - 1;   // the block the bot stands on; its feet at fy + H
        if (floor.equals("scaftop") || floor.equals("slab") || java.util.Set.of("fence", "carpet", "stairs", "lantern", "chain", "fence1", "carpet1", "stairs1", "lantern1", "chain1", "slab1").contains(floor)) top++;   // (gasearch: the piece cell too)   // (H measured to the top of the piece/slab cell)
        for (int y = fy; y <= top; y++) set(x0, y, z0, Blocks.STONE.defaultBlockState());
        if (floor.equals("wall")) for (int y = fy; y <= top; y++) set(x0 + 2, y, z0, Blocks.STONE.defaultBlockState());   // (a wall on the far side too: a 1-wide shaft)
        BotClient sh = null;
        if (SHADOW) {
            for (int x = x0 - 6; x <= x0 + 8; x++) for (int y = fy - 1; y <= top + 2; y++) for (int z = z0 - 6; z <= z0 + 6; z++)
                env.level.setBlock(new BlockPos(x, y, z + SH), env.level.getBlockState(new BlockPos(x, y, z)), 3);
            sh = env.join("Sh" + (x0 / 64) + "_" + (z0 / 64), x0 + 0.5, top + 1, z0 + SH + 0.5);
        }
        BotClient c = env.join("Bot" + (x0 / 64) + "_" + (z0 / 64), x0 + 0.5, top + 1, z0 + 0.5);
        c.player.setHealth(20f);
        c.player.getInventory().setItem(Boolean.getBoolean("invMain") ? 20 : 0, new ItemStack(Items.SCAFFOLDING, 16));   // (-DinvMain=true: not in the hotbar)
        c.player.getInventory().setItem(3, new ItemStack(Items.MOSS_BLOCK, 64));
        c.selectSlot(3);
        for (int i = 0; i < 70; i++) { c.tick(); if (sh != null) sh.tick(); }   // (past the 60 ticks of spawn invulnerability)
        c.player.setHealth(20f);
        if (sh != null) sh.player.setHealth(20f);
        float shMin = 20f;
        c.clearChanges();
        int oy = fy;
        Grid g = new Grid(x0, oy + 300, z0, 1, 1, 1, new char[1], x0 - 1, z0 - 1, 3, 3, 3, Block.getId(Blocks.STONE.defaultBlockState()), false);
        var level = env.level;
        g.outside = (x, y, z) -> { int id = Block.getId(level.getBlockState(new BlockPos(x, y, z))); return mcb.build.StateInfo.air[id] ? 0 : id; };
        Body.CATCH = catchOn;
        Body b = new Body(c, g, Rules.client(56));
        float hp0 = c.health();
        double peak = c.y();
        float minHp = hp0;
        // walk/sprint east off the ledge; once airborne let go of every key (the catch code does its own)
        c.look(-90f, 0f);
        boolean left = false;
        int t = 0;
        String err = "";
        try {
            while (t++ < 400) {
                if (!left) { c.keys(true, false, false, false, false, false, sprint); if (!c.onGround() && c.y() < top + 1 - 0.05) left = true; }
                else c.keys(false, false, false, false, false, false, false);
                b.tick();
                if (TRACE) System.out.println(String.format("  t%d y=%.3f vy=%.3f ground=%s hp=%.1f fd=%.2f sneak=%s", t, c.y() - fy, c.velocity().y, c.onGround(), c.health(), c.player.fallDistance, c.sneaking()) + " x=" + String.format("%.2f", c.x() - x0) + " under=" + level.getBlockState(new BlockPos((int) Math.floor(c.x()), fy, (int) Math.floor(c.z()))) + " climb=" + c.player.onClimbable());
                peak = Math.max(peak, c.y());
                minHp = Math.min(minHp, c.dead() ? 0 : c.health());
                if (sh != null) shMin = Math.min(shMin, shadowStep(c, sh, x0, fy, z0));
                if (left && (c.onGround() || c.dead())) {
                    for (int i = 0; i < 3 && !c.dead(); i++) { b.tick(); minHp = Math.min(minHp, c.dead() ? 0 : c.health()); if (sh != null) shMin = Math.min(shMin, shadowStep(c, sh, x0, fy, z0)); }
                    break;
                }
            }
        } catch (Body.OutOfTime e) { err = "died"; }
        float lost = hp0 - (c.dead() ? 0 : minHp);
        double fall = peak - c.y();
        int exp = (int) Math.floor(fall + 1e-6 - 3);
        if (floor.equals("hay")) exp = (int) Math.floor((fall + 1e-6 - 3) * 0.2);
        if (floor.equals("water")) exp = 0;
        if (exp < 0) exp = 0;
        String land = String.format("landY=%.2f fall=%.2f", c.y() - fy, fall);
        String cc = catchOn ? b.catchCounters() : "";
        env.server.getPlayerList().remove(c.player);
        String shs = "";
        if (sh != null) { shs = "\tshadowLost=" + String.format("%.0f", 20f - shMin); env.server.getPlayerList().remove(sh.player); env.wipe(x0 - 6, fy, z0 + SH - 6, x0 + 8, top + 3, z0 + SH + 6); }
        env.wipe(x0 - 6, fy, z0 - 6, x0 + 8, top + 3, z0 + 6);
        for (int dx = 0; dx <= 4; dx++) for (int dz = -2; dz <= 2; dz++) set(x0 + dx, fy - 1, z0 + dz, Blocks.GRASS_BLOCK.defaultBlockState());
        env.unpinSite();
        return floor + "\t" + H + "\t" + (catchOn ? "catch" : "off") + "\t" + (sprint ? "sprint" : "walk") + "\t" + String.format("%.0f", lost) + "\t" + exp + "\t" + land + " " + err + " " + cc + shs;
    }

    /** The shadow gets this tick's scaffolding and the bot's sneak and position, as packets. Its health after. */
    static float shadowStep(BotClient c, BotClient sh, int x0, int fy, int z0) {
        for (int x = x0 - 2; x <= x0 + 6; x++) for (int y = fy; y <= fy + 1; y++) for (int z = z0 - 3; z <= z0 + 3; z++) {
            BlockState a = env.level.getBlockState(new BlockPos(x, y, z)), b = env.level.getBlockState(new BlockPos(x, y, z + SH));
            if (a.is(Blocks.SCAFFOLDING) && !b.is(Blocks.SCAFFOLDING)) env.level.setBlock(new BlockPos(x, y, z + SH), a, 3);
        }
        var net = sh.player.connection;
        var in = new net.minecraft.world.entity.player.Input(false, false, false, false, false, c.sneaking(), false);
        net.handlePlayerInput(new net.minecraft.network.protocol.game.ServerboundPlayerInputPacket(in));
        net.handleMovePlayer(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.PosRot(c.x(), c.y(), c.z() + SH, c.yaw(), c.pitch(), c.onGround(), c.horizontalCollision()));
        // the connection's own tick, as the server runs it every tick for a real client (tickPlayer: the server-side
        // player tick at the last reported position - its travel() resets the fall inside a climbable), keys as sent
        try {
            var f = mcb.env.BotPlayer.class.getDeclaredField("pendingKeys"); f.setAccessible(true); f.set(sh.player, in);
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
        net.tick();
        return sh.player.isDeadOrDying() ? 0f : sh.player.getHealth();
    }
}
