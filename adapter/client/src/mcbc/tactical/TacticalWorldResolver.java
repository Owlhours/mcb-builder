package mcbc.tactical;

import mcbc.tactical.model.WorldIdentity;
import mcbc.tactical.model.WorldRef;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/** Resolves the current logical server/save and dimension; any ambiguity rejects job creation. */
public final class TacticalWorldResolver {
    private TacticalWorldResolver() {
    }

    /** The world (or server) and dimension the player is in as one text, or null when that can't be told. */
    public static String key(Minecraft minecraft) {
        WorldRef r = resolve(minecraft);
        return r == null ? null : r.toString();
    }

    public static WorldRef resolve(Minecraft minecraft) {
        if (minecraft == null || minecraft.level == null) return null;
        String serverKey;
        if (minecraft.hasSingleplayerServer()) {
            MinecraftServer server = minecraft.getSingleplayerServer();
            if (server == null) return null;
            serverKey = singleplayerServerKey(server.getWorldPath(LevelResource.ROOT));
            if (serverKey == null) return null;
        }
        else {
            ServerData data = minecraft.getCurrentServer();
            if (data == null || data.ip == null) return null;
            try {
                serverKey = WorldIdentity.multiplayerServerKey(data.ip);
            }
            catch (IllegalArgumentException exception) {
                return null;
            }
        }
        try {
            return new WorldRef(serverKey, minecraft.level.dimension().identifier().toString());
        }
        catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /** Normalizes integrated-server roots such as {@code .../My World/.} before naming the save. */
    static String singleplayerServerKey(Path root) {
        if (root == null) return null;
        try {
            Path saveName = root.normalize().getFileName();
            return saveName == null ? null : WorldIdentity.singleplayerServerKey(saveName.toString());
        }
        catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
