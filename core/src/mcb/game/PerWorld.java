package mcb.game;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * A list that belongs to one world and dimension, while the game runs: positions mean nothing in another one. (The supply
 * containers were kept from one world to the next: in a copy of the world, or by chance, a chest nobody gave to the bot stood there.)
 */
public final class PerWorld<T> {
    private final List<T> now;
    private final Map<String, List<T>> others = new HashMap<>();
    private Object level;
    private String key;

    /** {@code now}: the list everybody uses; it always holds what belongs to the world the player is in. */
    public PerWorld(List<T> now) { this.now = now; }

    /** The world and dimension the player is in, or null: none, or it can't be told. */
    public String key() { return key; }

    /**
     * To be called every tick. {@code level}: the game's level object, null for none; {@code keyOf}: its world and dimension, asked for
     * only when the object is another one, or null when it can't be told (then the list starts empty and is not kept). A respawn makes
     * a new level object of the same world: nothing changes. True: it is another world or dimension than the last one.
     */
    public boolean tick(Object level, Supplier<String> keyOf) {
        if (level == this.level) return false;
        this.level = level;
        if (level == null) return false;   // (between two levels: a respawn passes here too)
        String k = keyOf.get();
        if (k != null && Objects.equals(k, key)) return false;
        others.put(key, new ArrayList<>(now));
        now.clear();
        key = k;
        List<T> had = k == null ? null : others.get(k);
        if (had != null) now.addAll(had);
        return true;
    }
}
