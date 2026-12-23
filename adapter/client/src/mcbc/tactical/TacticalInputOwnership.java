package mcbc.tactical;

/** Explicit marker: while Tactical View owns input, raw key binds are not captured. */
public final class TacticalInputOwnership {
    private static Object owner;

    private TacticalInputOwnership() {
    }

    public static synchronized void acquire(Object nextOwner) {
        if (nextOwner == null) throw new NullPointerException("owner");
        if (owner != null && owner != nextOwner) throw new IllegalStateException("tactical input already owned");
        owner = nextOwner;
    }

    public static synchronized void release(Object currentOwner) {
        if (owner == currentOwner) owner = null;
    }

    public static synchronized boolean isOwned() {
        return owner != null;
    }

    public static boolean allowRawBindCapture(boolean tacticalOwned) {
        return !tacticalOwned;
    }
}
