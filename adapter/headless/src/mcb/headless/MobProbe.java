package mcb.headless;

import java.util.ArrayList;
import java.util.List;
import mcb.env.BotClient;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * (survival3) Mob probes on the real 26.2 server code: a cleared stone pad in a survival world (hard), the bot player in
 * the survival kit, mobs spawned at set places, natural spawning off. One line of results per probe.
 *
 *   MobProbe <probe> [args...]   probes: pillar <mob> <h> | fight <mob> <n> <fight 0/1> | cover <mob> <wall 0/1/2> |
 *            creeper <block 0/1> <fight 0/1> | hit <mob> (damage per hit on the kitted player)
 * Each runs `reps` times (MOBPROBE_REPS, default 3) with mobs placed by a fixed random.
 */
public final class MobProbe {
    static Env env;
    static BotClient c;
    static int X, Y, Z;   // pad centre, floor top = Y - 1

    public static void main(String[] a) throws Exception {
        env = Env.bootSurvival(java.nio.file.Paths.get(System.getProperty("java.io.tmpdir"), "mobprobe-" + ProcessHandle.current().pid()), 1000);
        var lvl = env.level;
        var r = lvl.getGameRules();
        r.set(GameRules.SPAWN_MONSTERS, false, env.server); r.set(GameRules.SPAWN_MOBS, false, env.server); r.set(GameRules.SPAWN_PATROLS, false, env.server); r.set(GameRules.SPAWN_PHANTOMS, false, env.server);
        int[] s = SurvivalSite.pick(env, 77, 40, 40, 12);
        X = s[0] + 20; Z = s[1] + 20;
        env.pinSite(X - 40, Z - 40, X + 40, Z + 40, X, Z);
        for (int i = 0; i < 5; i++) env.tickServer();
        Y = lvl.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, X, Z) + 1;
        c = env.join("Probe", X + 0.5, Y, Z + 0.5);
        SurvivalRun.giveKit(env, c);
        int reps = Integer.parseInt(System.getenv().getOrDefault("MOBPROBE_REPS", "3"));
        String p = a[0];
        java.util.Random rnd = new java.util.Random(5);
        for (int rep = 0; rep < reps; rep++) {
            pad();
            c.player.removeAllEffects(); c.player.clearFire();   // (poison, wither or fire of the repeat before)
            c.player.setHealth(20f); c.player.getFoodData().setFoodLevel(20); c.player.getFoodData().setSaturation(5f);
            c.player.teleportTo(X + 0.5, Y, Z + 0.5);
            env.setClockTicks(18000);   // midnight (burning off)
            switch (p) {
                case "pillar" -> pillar(a[1], Integer.parseInt(a[2]), rnd);
                case "fight" -> fight(a[1], Integer.parseInt(a[2]), a[3].equals("1"), rnd);
                case "cover" -> cover(a[1], Integer.parseInt(a[2]), rnd);
                case "creeper" -> creeper(a[1].equals("1"), a[2].equals("1"), rnd);
                case "hit" -> hit(a[1]);
                case "use" -> use();
                default -> throw new IllegalArgumentException(p);
            }
            for (var e : lvl.getEntities((net.minecraft.world.entity.Entity) null, c.player.getBoundingBox().inflate(48), e -> !(e instanceof Player))) e.discard();   // (arrows in flight too)
        }
        System.exit(0);
    }

    /** A 33x33 stone pad at Y-1 with 12 cells of air above (and stone fill below to Y-4). */
    static void pad() {
        var lvl = env.level;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int x = X - 16; x <= X + 16; x++) for (int z = Z - 16; z <= Z + 16; z++) {
            for (int y = Y - 4; y < Y; y++) lvl.setBlock(q.set(x, y, z), Blocks.STONE.defaultBlockState(), 2);
            for (int y = Y; y < Y + 12; y++) lvl.setBlock(q.set(x, y, z), Blocks.AIR.defaultBlockState(), 2);
        }
        // a roof of barrier-free darkness is not needed: it is night; block light 0 (no torches)
    }

    /** Types beside the skeletons that always come with a weapon of their own. */
    static final java.util.Set<String> OWN_WEAPON = java.util.Set.of("stray", "bogged", "parched", "pillager", "vindicator", "vex", "piglin_brute");

    static Mob spawn(String type, double x, double y, double z) {
        EntityType<?> t = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(type));
        Mob m = (Mob) t.create(env.level, EntitySpawnReason.COMMAND);
        m.snapTo(x, y, z, 0, 0);
        m.finalizeSpawn(env.level, env.level.getCurrentDifficultyAt(m.blockPosition()), EntitySpawnReason.COMMAND, null);
        // no armour / held items beyond the type's own (finalizeSpawn may add some; skeletons keep their bow, a vindicator its axe)
        if (!type.contains("skeleton") && !OWN_WEAPON.contains(type)) for (var es : net.minecraft.world.entity.EquipmentSlot.values()) m.setItemSlot(es, ItemStack.EMPTY);
        env.level.addFreshEntity(m);
        return m;
    }

    static float hp() { return c.player.getHealth() + c.player.getAbsorptionAmount(); }

    /** tick the player standing still n ticks; returns damage taken (health is reset whenever it drops below 6, counted). */
    static float stand(int n, java.util.function.IntPredicate each) {
        float dmg = 0; float last = hp();
        for (int t = 0; t < n; t++) {
            if (each != null && !each.test(t)) break;
            c.tick();
            float h = hp();
            if (h < last) dmg += last - h;
            if (h < 6) { c.player.setHealth(20f); h = hp(); }
            last = h;
        }
        return dmg;
    }

    static void pillar(String mob, int h, java.util.Random rnd) {
        var lvl = env.level;
        for (int k = 0; k < h; k++) lvl.setBlock(new BlockPos(X, Y + k, Z), Blocks.STONE.defaultBlockState(), 2);
        c.player.teleportTo(X + 0.5, Y + h, Z + 0.5);
        List<Mob> ms = new ArrayList<>();
        for (int k = 0; k < 3; k++) { double ang = rnd.nextDouble() * Math.PI * 2; ms.add(spawn(mob, X + 0.5 + Math.cos(ang) * 5, Y, Z + 0.5 + Math.sin(ang) * 5)); }
        for (Mob m : ms) m.setTarget(c.player);
        double[] minD = {99};
        float dmg = stand(600, t -> { for (Mob m : ms) minD[0] = Math.min(minD[0], Math.sqrt(m.distanceToSqr(c.player))); return true; });
        System.out.printf("PROBE pillar %s h=%d dmg=%.1f minDist=%.2f playerY=%.2f%n", mob, h, dmg, minD[0], c.y() - Y);
    }

    /** (harness check) eat with a block above the head (eye ray hits it), and throw bottles looking at the floor. */
    static void use() {
        var lvl = env.level; var inv = c.player.getInventory();
        lvl.setBlock(new BlockPos(X, Y + 2, Z), Blocks.STONE.defaultBlockState(), 2);
        c.player.getFoodData().setFoodLevel(10);
        inv.setItem(0, new ItemStack(Items.BREAD, 16)); c.selectSlot(0);
        c.allowItemUse(true); c.look(0f, -90f); c.holdUse(true);
        for (int t = 0; t < 45; t++) c.tick();
        c.holdUse(false); c.tick();
        int food = c.player.getFoodData().getFoodLevel();
        inv.setItem(1, new ItemStack(Items.EXPERIENCE_BOTTLE, 64)); c.selectSlot(1);
        c.look(0f, 90f);
        for (int n = 0; n < 10; n++) { c.clickUse(); for (int w = 0; w < 5; w++) c.tick(); }
        c.allowItemUse(false);
        System.out.printf("PROBE use food 10 -> %d (ceiling), bottles 64 -> %d after 10 clicks at the floor, xp %d%n", food, inv.getItem(1).getCount(), c.player.totalExperience);
    }

    static void hit(String mob) {
        Mob m = spawn(mob, X + 1.5, Y, Z + 0.5);
        m.setTarget(c.player);
        float before = hp();
        int t = 0;
        while (hp() >= before && t++ < 200) c.tick();
        System.out.printf("PROBE hit %s first-hit dmg=%.2f after %d ticks (armor %d, toughness %.1f)%n", mob, before - hp(), t, c.player.getArmorValue(), c.player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS));
    }

    /** n mobs spawned 6-8 blocks round; fight = sword in hand, look at the nearest within 6, attack at full strength in reach. */
    static void fight(String mob, int n, boolean fight, java.util.Random rnd) {
        List<Mob> ms = new ArrayList<>();
        for (int k = 0; k < n; k++) { double ang = rnd.nextDouble() * Math.PI * 2, d = 6 + rnd.nextDouble() * 2; ms.add(spawn(mob, X + 0.5 + Math.cos(ang) * d, Y, Z + 0.5 + Math.sin(ang) * d)); }
        for (Mob m : ms) m.setTarget(c.player);
        if (fight) { var inv = c.player.getInventory(); for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.NETHERITE_SWORD)) { ItemStack sw = inv.getItem(i); inv.setItem(i, inv.getItem(0)); inv.setItem(0, sw); } c.selectSlot(0); }
        int[] killedAt = {-1};
        float dmg = stand(600, t -> {
            if (ms.stream().noneMatch(Mob::isAlive)) { if (killedAt[0] < 0) killedAt[0] = t; return t < killedAt[0] + 1; }
            if (!fight) return true;
            Mob best = null; double bd = 99;
            for (Mob m : ms) if (m.isAlive()) { double d = m.getBoundingBox().distanceToSqr(c.player.getEyePosition()); if (d < bd) { bd = d; best = m; } }
            if (best != null && bd < 36) {
                double dx = best.getX() - c.x(), dz = best.getZ() - c.z(), dy = best.getY() + best.getBbHeight() * 0.6 - c.eye().y;
                float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
                c.look(yaw, pitch);
                if (Math.sqrt(bd) <= 2.95 && c.attackStrength() >= 0.95) c.attackEntity(best.getId());
            }
            return true;
        });
        long alive = ms.stream().filter(Mob::isAlive).count();
        System.out.printf("PROBE fight %s n=%d fight=%s dmg=%.1f alive=%d killedAt=%d%n", mob, n, fight, dmg, alive, killedAt[0]);
    }

    /** a ranged mob 10 blocks away; wall: 0 none, 1 one block (feet level) between, 2 two blocks (feet + head). */
    static void cover(String mob, int wall, java.util.Random rnd) {
        var lvl = env.level;
        for (int k = 0; k < wall; k++) for (int dz = -1; dz <= 1; dz++) lvl.setBlock(new BlockPos(X + 1, Y + k, Z + dz), Blocks.STONE.defaultBlockState(), 2);
        Mob m = spawn(mob, X + 10.5, Y, Z + 0.5);
        m.setTarget(c.player);
        float dmg = stand(400, null);
        System.out.printf("PROBE cover %s wall=%d dmg=%.1f mobDist=%.1f%n", mob, wall, dmg, Math.sqrt(m.distanceToSqr(c.player)));
    }

    static void creeper(boolean block, boolean fight, java.util.Random rnd) {
        var lvl = env.level;
        if (block) for (int k = 0; k < 2; k++) for (int dz = -1; dz <= 1; dz++) lvl.setBlock(new BlockPos(X + 2, Y + k, Z + dz), Blocks.OAK_PLANKS.defaultBlockState(), 2);
        Mob m = spawn("creeper", X + 6.5, Y, Z + 0.5);
        m.setTarget(c.player);
        if (fight) { var inv = c.player.getInventory(); for (int i = 0; i < 36; i++) if (inv.getItem(i).is(Items.NETHERITE_SWORD)) { ItemStack sw = inv.getItem(i); inv.setItem(i, inv.getItem(0)); inv.setItem(0, sw); } c.selectSlot(0); }
        float dmg = stand(300, t -> {
            if (fight && m.isAlive()) {
                double bd = m.getBoundingBox().distanceToSqr(c.player.getEyePosition());
                double dx = m.getX() - c.x(), dz = m.getZ() - c.z(), dy = m.getY() + 1 - c.eye().y;
                c.look((float) Math.toDegrees(Math.atan2(-dx, dz)), (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
                if (Math.sqrt(bd) <= 2.95 && c.attackStrength() >= 0.95) c.attackEntity(m.getId());
            }
            return true;
        });
        System.out.printf("PROBE creeper block=%s fight=%s dmg=%.1f creeperAlive=%s%n", block, fight, dmg, m.isAlive() && !m.isRemoved());
    }
}
