package mcbc;

/**
 * Whether Baritone is installed. Classes that touch Baritone's API are only loaded after this says yes, so the mod
 * runs without it: what needs it then says "needs Baritone".
 */
public final class Baritones {
    private static Boolean present;

    private Baritones() { }

    public static boolean present() {
        if (present == null) {
            boolean found;
            try {
                Class.forName("baritone.api.BaritoneAPI", false, Baritones.class.getClassLoader());
                found = true;
            } catch (ClassNotFoundException | LinkageError e) {
                found = false;
            }
            present = found;
        }
        return present;
    }

    public static final String NEEDED = "needs Baritone";
}
