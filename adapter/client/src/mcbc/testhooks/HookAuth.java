package mcbc.testhooks;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Bearer-token check for every hook request; constant-time over the token bytes. */
final class HookAuth {
    private static final String PREFIX = "Bearer ";

    private HookAuth() {
    }

    static boolean authorized(String authorizationHeader, String token) {
        if (authorizationHeader == null || token == null || token.isEmpty()) return false;
        if (!authorizationHeader.startsWith(PREFIX)) return false;
        byte[] presented = authorizationHeader.substring(PREFIX.length()).trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(presented, token.getBytes(StandardCharsets.UTF_8));
    }
}
