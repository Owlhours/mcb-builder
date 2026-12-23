package mcbc.tactical.ops;

import mcbc.tactical.order.AreaOperationKind;
import java.util.EnumMap;
import java.util.Map;

/**
 * The one registration point for area-operation executors: operation -> {@link AreaTask} class in this package.
 * Classes are looked up by name, so an executor written elsewhere (ChopTreesTask, CreateFarmTask, BuildTask) starts
 * working as soon as its class is on the classpath, with no edit here. A missing class shows as "not available yet";
 * without Baritone none is loaded and every operation shows "needs Baritone".
 * Every executor needs a public no-arg constructor; the runner makes a fresh instance per job.
 */
public final class AreaTasks {
    private static final Map<AreaOperationKind, String> CLASSES = new EnumMap<>(Map.of(
        AreaOperationKind.MINE, "MineTask",
        AreaOperationKind.FLATTEN, "FlattenTask",
        AreaOperationKind.CHOP_TREES, "ChopTreesTask",
        AreaOperationKind.DIG_PATH, "DigPathTask",
        AreaOperationKind.CREATE_FARM, "CreateFarmTask",
        AreaOperationKind.BUILD, "BuildTask",
        AreaOperationKind.CLEAR, "ClearTask"
    ));

    /** Why an operation cannot be picked: every executor drives Baritone. */
    public static final String NOT_AVAILABLE = mcbc.Baritones.present() ? "not available yet" : mcbc.Baritones.NEEDED;

    private static final Map<AreaOperationKind, Class<? extends AreaTask>> RESOLVED = new EnumMap<>(AreaOperationKind.class);
    private static boolean resolved;

    private AreaTasks() {
    }

    /** True when an executor class exists for this operation. */
    public static synchronized boolean available(AreaOperationKind kind) {
        resolve();
        return RESOLVED.containsKey(kind);
    }

    /** A fresh executor, or null when this operation has none in this build. */
    public static synchronized AreaTask create(AreaOperationKind kind) {
        resolve();
        Class<? extends AreaTask> type = RESOLVED.get(kind);
        if (type == null) return null;
        try {
            return type.getDeclaredConstructor().newInstance();
        }
        catch (ReflectiveOperationException | RuntimeException failure) {
            throw new IllegalStateException("could not create " + type.getSimpleName() + ": " + failure, failure);
        }
    }

    /** Test hooks: the Baritone settings area tasks change, as they are now; empty without Baritone. */
    public static Map<String, Object> baritoneSettings() {
        return mcbc.Baritones.present() ? Bari.settingsNow() : Map.of();
    }

    private static void resolve() {
        if (resolved) return;
        resolved = true;
        if (!mcbc.Baritones.present()) return;   // every executor drives Baritone; never load them without it
        for (Map.Entry<AreaOperationKind, String> entry : CLASSES.entrySet()) {
            try {
                Class<?> type = Class.forName(AreaTasks.class.getPackageName() + "." + entry.getValue());
                if (AreaTask.class.isAssignableFrom(type)) RESOLVED.put(entry.getKey(), type.asSubclass(AreaTask.class));
            }
            catch (ClassNotFoundException | LinkageError absent) {
                // not written yet: shown as "not available yet"
            }
        }
    }
}
