package mcbc.testhooks;

import java.nio.file.Path;
import java.util.function.Function;

/**
 * Validated start-up settings of the test-only control hook. Pure: the caller supplies system
 * properties and file reading, so every refusal is checkable without Minecraft.
 */
record HookConfig(int port, String token) {
    static final String ENABLED = TestHooks.PROPERTY;
    static final String PORT = "mcbc.testhooks.port";
    static final String TOKEN_FILE = "mcbc.testhooks.tokenFile";
    /** Shorter tokens are refused: the harness writes 32 random bytes as hex. */
    static final int MIN_TOKEN_LENGTH = 16;

    HookConfig {
        if (port < 1024 || port > 65535) throw new IllegalArgumentException(PORT + " must be 1024-65535, was " + port);
        if (token == null || token.length() < MIN_TOKEN_LENGTH) {
            throw new IllegalArgumentException("token must be at least " + MIN_TOKEN_LENGTH + " characters");
        }
    }

    /** Reads {@link #PORT} and {@link #TOKEN_FILE}; both are required once the hook is enabled. */
    static HookConfig from(Function<String, String> properties, Function<Path, String> readFile) {
        String portText = properties.apply(PORT);
        if (portText == null || portText.isBlank()) throw new IllegalArgumentException(PORT + " is required");
        int port;
        try {
            port = Integer.parseInt(portText.trim());
        }
        catch (NumberFormatException notNumber) {
            throw new IllegalArgumentException(PORT + " is not a number: " + portText);
        }
        String tokenFile = properties.apply(TOKEN_FILE);
        if (tokenFile == null || tokenFile.isBlank()) throw new IllegalArgumentException(TOKEN_FILE + " is required");
        String token;
        try {
            token = readFile.apply(Path.of(tokenFile.trim()));
        }
        catch (RuntimeException unreadable) {
            throw new IllegalArgumentException("cannot read " + TOKEN_FILE + " " + tokenFile + ": " + unreadable.getMessage());
        }
        return new HookConfig(port, token == null ? null : token.trim());
    }
}
