package mcbc.tactical.operation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/** The area operations, in the order of their number keys. */
public final class OperationCatalog {
    /** Mine carries a frozen plan ({@link MineSpec}). */
    public static final OperationKey MINE = new OperationKey("mcbc:mine", 2);
    public static final OperationKey FLATTEN = key("flatten");
    public static final OperationKey CHOP_TREES = key("chop_trees");
    public static final OperationKey DIG_PATH = key("dig_path");
    public static final OperationKey CREATE_FARM = key("create_farm");
    public static final OperationKey BUILD = key("build");
    public static final OperationKey CLEAR = key("clear");

    /** Keys whose only snapshot is the generic {@link AreaOperationSpec}. */
    private static final Set<OperationKey> GENERIC_AREA_KEYS =
        Set.of(FLATTEN, CHOP_TREES, DIG_PATH, CREATE_FARM, BUILD, CLEAR);

    private static final OperationCatalog STANDARD = new OperationCatalog(List.of(
        type(MINE, 1, "Mine", "Mine", "Plan a bounded Mine of the selected region"),
        type(FLATTEN, 2, "Flatten", "Flat", "Grade the selected region"),
        type(CHOP_TREES, 3, "Chop Trees", "Chop", "Chop trees in the selected region"),
        type(DIG_PATH, 4, "Dig Path", "Path", "Excavate a path through the selected region"),
        type(CREATE_FARM, 5, "Create Farm", "Farm", "Create a farm in the selected region"),
        type(BUILD, 6, "Build", "Build", "Build in the selected region"),
        type(CLEAR, 7, "Clear", "Clear", "Clear the selected region")
    ));

    private final List<OperationType> entries;
    private final Map<OperationKey, OperationType> byKey;

    public OperationCatalog(List<OperationType> entries) {
        Objects.requireNonNull(entries, "entries");
        LinkedHashMap<OperationKey, OperationType> keys = new LinkedHashMap<>();
        boolean[] slots = new boolean[10];
        for (OperationType type : entries) {
            Objects.requireNonNull(type, "catalog entry");
            if (keys.putIfAbsent(type.key(), type) != null) throw new IllegalArgumentException("duplicate operation key");
            int slot = type.presentation().hotbarSlot();
            if (slots[slot]) throw new IllegalArgumentException("duplicate hotbar slot");
            slots[slot] = true;
        }
        this.entries = List.copyOf(entries);
        this.byKey = Map.copyOf(keys);
    }

    public static OperationCatalog standard() {
        return STANDARD;
    }

    public List<OperationType> entries() {
        return entries;
    }

    public OperationType require(OperationKey key) {
        OperationType type = byKey.get(key);
        if (type == null) throw new IllegalArgumentException("unknown exact operation key: " + key);
        return type;
    }

    /** New jobs may be created only for presented keys. */
    public boolean creatable(OperationKey key) {
        for (OperationType entry : entries) {
            if (entry.key().equals(key)) return true;
        }
        return false;
    }

    /** Area operations the client can run itself (set once by the client at start-up); none by default. */
    private static volatile Predicate<OperationKey> localExecutors = key -> false;

    public static void registerLocalExecutors(Predicate<OperationKey> executors) {
        localExecutors = Objects.requireNonNull(executors, "executors");
    }

    /** True when this client has an executor for the operation (see {@link #registerLocalExecutors}). */
    public boolean executable(OperationKey key) {
        return localExecutors.test(key);
    }

    public static boolean genericAreaKey(OperationKey key) {
        return GENERIC_AREA_KEYS.contains(key);
    }

    public OperationType atHotbarSlot(int slot) {
        return entries.stream().filter(entry -> entry.presentation().hotbarSlot() == slot).findFirst().orElse(null);
    }

    private static OperationKey key(String path) {
        return new OperationKey("mcbc:" + path, 1);
    }

    private static OperationType type(OperationKey key, int slot, String name, String shortName, String description) {
        return new OperationType(key, new OperationPresentation(slot, name, shortName, description));
    }
}
