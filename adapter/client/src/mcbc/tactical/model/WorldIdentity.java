package mcbc.tactical.model;

import java.util.Locale;
import java.util.Objects;

/** Pure normalization used by the Minecraft adapter when resolving a {@link WorldRef}. */
public final class WorldIdentity {
    private WorldIdentity() {
    }

    public static String multiplayerServerKey(String address) {
        Objects.requireNonNull(address, "address");
        String value = address.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.indexOf('/') >= 0 || value.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("invalid multiplayer address");
        }
        String host;
        String port;
        if (value.startsWith("[")) {
            int close = value.indexOf(']');
            if (close <= 1) throw new IllegalArgumentException("invalid IPv6 address");
            host = value.substring(0, close + 1);
            if (close + 1 == value.length()) port = "25565";
            else {
                if (value.charAt(close + 1) != ':') throw new IllegalArgumentException("invalid IPv6 port");
                port = value.substring(close + 2);
            }
        }
        else {
            int firstColon = value.indexOf(':');
            int lastColon = value.lastIndexOf(':');
            if (firstColon != lastColon) throw new IllegalArgumentException("IPv6 addresses must be bracketed");
            if (lastColon >= 0) {
                host = value.substring(0, lastColon);
                port = value.substring(lastColon + 1);
            }
            else {
                host = value;
                port = "25565";
            }
            while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        }
        if (host.isBlank() || port.isBlank()) throw new IllegalArgumentException("host and port are required");
        int numericPort;
        try {
            numericPort = Integer.parseInt(port);
        }
        catch (NumberFormatException exception) {
            throw new IllegalArgumentException("invalid port", exception);
        }
        if (numericPort < 1 || numericPort > 65535) throw new IllegalArgumentException("invalid port");
        return "multiplayer:" + host + ':' + numericPort;
    }

    public static String singleplayerServerKey(String saveId) {
        Objects.requireNonNull(saveId, "saveId");
        String normalized = saveId.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.equals(".") || normalized.equals("..")
            || normalized.indexOf('/') >= 0 || normalized.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("invalid save identity");
        }
        return "singleplayer:" + normalized;
    }
}
