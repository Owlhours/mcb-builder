package mcbc.tactical;

import mcbc.tactical.model.WorldRef;
import net.minecraft.client.Minecraft;

/** One line that names the world (save or server) and dimension the player is in, for what is remembered per world. */
public final class WorldKey {
    private WorldKey() { }

    /** Null when it is not known. A save's seed is in it: a new world with an old one's name is another world. */
    public static String of(Minecraft mc) {
        WorldRef r = TacticalWorldResolver.resolve(mc);
        if (r == null) return null;
        var server = mc.getSingleplayerServer();
        return (r + (server == null ? "" : " seed " + server.overworld().getSeed())).replace('\t', ' ').replace('\n', ' ');
    }
}
