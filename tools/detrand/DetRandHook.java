import net.minecraft.util.RandomSource;
/** The random that item drops are spawned with (position offset, initial motion) once DetRandAgent is loaded. */
public final class DetRandHook {
    private DetRandHook() { }
    static final RandomSource R = RandomSource.create(1L);
    public static long draws;
    public static RandomSource rng() { draws++; return R; }
    static long entitySeed = 1;
    /** Entity.<init>'s own random: seeded from a counter only entity construction moves (server thread). */
    public static RandomSource entityRandom() { entitySeed = entitySeed * 6364136223846793005L + 1442695040888963407L; return RandomSource.create(entitySeed); }
    public static void reset(long seed) { R.setSeed(seed); draws = 0; entitySeed = seed; }
}
