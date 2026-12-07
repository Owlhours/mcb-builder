package mcb.env;

/** Minecraft 26.3: world-generation calls of the survival env (mcb.headless.SurvivalSite) that differ between game
 *  versions. Every version has its own copy (adapter/versions/&lt;mc&gt;/server/src), with the same members. */
public final class VersionGen {
    private VersionGen() { }
    /** The biome at quart position (qx, qy, qz) from the generator's biome source, without generating chunks. */
    public static net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> noiseBiome(net.minecraft.world.level.chunk.ChunkGenerator gen,
            net.minecraft.world.level.levelgen.RandomState rs, int qx, int qy, int qz) { return gen.getBiomeSource().createUncachedResolver(rs).getNoiseBiome(qx, qy, qz); }
}
