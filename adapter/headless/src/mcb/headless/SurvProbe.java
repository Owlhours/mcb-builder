package mcb.headless;

import mcb.env.BotClient;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;

/** (survival env) Probe: boot a seeded natural world, find a land site, time ticks with a player standing there. */
public final class SurvProbe {
    public static void main(String[] a) throws Exception {
        long seed = Long.parseLong(a[0]);
        long t0 = System.currentTimeMillis();
        Env env = Env.bootSurvival(java.nio.file.Paths.get(a.length > 1 ? a[1] : "/tmp/probe-universe"), seed);
        System.out.println("boot ms " + (System.currentTimeMillis() - t0) + " spawn " + env.level.getRespawnData());
        int[] s = SurvivalSite.pick(env, seed, 24, 24);
        System.out.println("site " + s[0] + "," + s[1] + " tries " + s[2] + " ms " + (System.currentTimeMillis() - t0));
        long t1 = System.currentTimeMillis();
        env.pinSite(s[0] - 40, s[1] - 40, s[0] + 64, s[1] + 64, s[0], s[1]);
        for (int i = 0; i < 5; i++) env.tickServer();
        System.out.println("pin+gen ms " + (System.currentTimeMillis() - t1));
        StringBuilder sb = new StringBuilder();
        for (int z = 0; z < 32; z += 4) { for (int x = 0; x < 32; x += 4) sb.append(String.format("%4d", env.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, s[0] + x, s[1] + z))); sb.append('\n'); }
        System.out.print(sb);
        System.out.println("biome " + env.level.getBiome(new BlockPos(s[0], 70, s[1])).unwrapKey().get().identifier());
        int y = env.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, s[0], s[1]);
        BotClient c = env.join("Probe", s[0] + 0.5, y, s[1] + 0.5);
        env.setClockTicks(13000);
        long t2 = System.currentTimeMillis();
        int n = Integer.parseInt(a.length > 2 ? a[2] : "2000");
        for (int i = 0; i < n; i++) {
            c.tick();
            if (i % 500 == 499) {
                java.util.Map<String, Integer> m = new java.util.TreeMap<>();
                for (net.minecraft.world.entity.Entity e : env.level.getAllEntities()) m.merge(e.getType().builtInRegistryHolder().key().identifier().getPath(), 1, Integer::sum);
                System.out.println("t" + (i + 1) + " ms/tick " + String.format("%.2f", (System.currentTimeMillis() - t2) / (double) (i + 1)) + " hp " + c.health() + " food " + c.player.getFoodData().getFoodLevel() + " pos " + (int) c.x() + "," + (int) c.y() + "," + (int) c.z() + " " + m);
            }
        }
        System.exit(0);
    }
}
