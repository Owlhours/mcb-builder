package mcb.headless;

import mcb.env.Env;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * (survival env) Where a survival run happens: a random land location derived from the world seed (and a salt, the
 * build), without generating chunks (the generator's biome source and its base height estimate). A candidate is
 * rejected when any of 9 sample points over the area (build footprint + 24 blocks round it) lies in an ocean, river or
 * beach biome, or when the estimated surface there is at or below sea level + 0 (water); lakes and swamps inside land
 * biomes are kept. After {@link #TRIES} rejected candidates the last one is returned as it is, with tries = TRIES: no site
 * (SurvivalRun then does not build, status "unfit: no site").
 */
public final class SurvivalSite {
    private SurvivalSite() { }
    /** MCB_SURV_WATER: sites with water in and round the footprint (10-50 % of the box + 4 wet, centre dry): a test list for swimming. */
    static final boolean WATER = System.getenv("MCB_SURV_WATER") != null;

    /** Candidates looked at before the picker gives up. */
    static final int TRIES = WATER ? 2000 : 200;

    /** Returns {x, z, tries}: the build origin (min corner) of the chosen site; tries = {@link #TRIES}: none was fit. */
    public static int[] pick(Env env, long salt, int sx, int sz) { return pick(env, salt, sx, sz, 0); }

    /** As above; relief &gt; 0 also rejects a candidate whose estimated surface over the footprint ranges more than that. */
    public static int[] pick(Env env, long salt, int sx, int sz, int relief) {
        var gen = env.level.getChunkSource().getGenerator();
        RandomState rs = env.level.getChunkSource().randomState();
        int sea = gen.getSeaLevel();
        java.util.SplittableRandom r = new java.util.SplittableRandom(salt * 0x9E3779B97F4A7C15L + 12345);
        int x = 0, z = 0, tries = 0;
        for (; tries < TRIES; tries++) {
            x = r.nextInt(-12000, 12000); z = r.nextInt(-12000, 12000);
            boolean ok = true;
            for (int i = 0; i < 3 && ok; i++) for (int k = 0; k < 3 && ok; k++) {
                int px = x - 24 + i * (sx + 48) / 2, pz = z - 24 + k * (sz + 48) / 2;
                int h = gen.getBaseHeight(px, pz, Heightmap.Types.OCEAN_FLOOR_WG, env.level, rs);
                Holder<Biome> b = mcb.env.VersionGen.noiseBiome(gen, rs, px >> 2, Math.max(h, sea) >> 2, pz >> 2);
                if (b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_RIVER) || b.is(BiomeTags.IS_BEACH) || h <= sea) ok = false;
            }
            if (WATER) {
                // (MCB_SURV_WATER) water in and round the footprint: columns whose generated surface lies above the
                // generated floor (sea, rivers, aquifer lakes), on a 2-block grid over the box + 4; 10..50 % of them wet,
                // the box's centre dry
                int cxx = x + sx / 2, czz = z + sz / 2;
                boolean centreDry = gen.getBaseHeight(cxx, czz, Heightmap.Types.WORLD_SURFACE_WG, env.level, rs) <= gen.getBaseHeight(cxx, czz, Heightmap.Types.OCEAN_FLOOR_WG, env.level, rs);
                int wet = 0, all = 0;
                for (int px = x - 4; px <= x + sx + 4 && centreDry; px += 2) for (int pz = z - 4; pz <= z + sz + 4; pz += 2) {
                    all++;
                    if (gen.getBaseHeight(px, pz, Heightmap.Types.WORLD_SURFACE_WG, env.level, rs) > gen.getBaseHeight(px, pz, Heightmap.Types.OCEAN_FLOOR_WG, env.level, rs)) wet++;
                }
                ok = centreDry && wet * 10 >= all && wet * 2 <= all;
            }
            if (ok && relief > 0) {
                int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                for (int i = 0; i <= 4; i++) for (int k = 0; k <= 4; k++) {
                    int h = gen.getBaseHeight(x + i * (sx - 1) / 4, z + k * (sz - 1) / 4, Heightmap.Types.OCEAN_FLOOR_WG, env.level, rs);
                    lo = Math.min(lo, h); hi = Math.max(hi, h);
                }
                if (hi - lo > relief) ok = false;
            }
            if (ok) break;
        }
        return new int[] { x, z, tries };
    }

    /** Biome id at a block (as generated). */
    public static String biome(Env env, int x, int y, int z) {
        return env.level.getBiome(new net.minecraft.core.BlockPos(x, y, z)).unwrapKey().map(k -> k.identifier().getPath()).orElse("?");
    }
}
