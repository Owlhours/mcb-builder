package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The settings file: what the builder does not know stays in it, and who keeps settings there is told when it is read. */
class ConfigTest {
    @TempDir Path dir;
    private final double hostile = Config.hostileRadius;

    @AfterEach void back() { Hooks.CONFIG_LOADED.clear(); Config.hostileRadius = hostile; Config.others.clear(); }

    private Properties file() throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(dir.resolve("mcb-client.properties"))) { p.load(r); }
        return p;
    }

    private void write(String... lines) throws IOException { Files.write(dir.resolve("mcb-client.properties"), java.util.List.of(lines)); }

    @Test void keysItDoesNotKnowAreKept() throws IOException {
        write("hostileRadius=20", "somebodyElse=7");
        Config.load(dir);
        assertEquals("7", file().getProperty("somebodyElse"));
        assertEquals("20.0", file().getProperty("hostileRadius"));
        Config.hostileRadius = 21;
        Config.save();
        assertEquals("7", file().getProperty("somebodyElse"));
        assertEquals("21.0", file().getProperty("hostileRadius"));
        // taken out of the file: gone at the next load
        write("hostileRadius=20");
        Config.load(dir);
        assertFalse(file().containsKey("somebodyElse"));
    }

    @Test void theHookSeesTheFileAndWhatItSetsIsWritten() throws IOException {
        write("somebodyElse=7");
        Hooks.CONFIG_LOADED.add(() -> Config.others.setProperty("somebodyElse", "" + (Integer.parseInt(Config.others.getProperty("somebodyElse")) + 1)));
        Config.load(dir);
        assertEquals("8", file().getProperty("somebodyElse"));
        Config.load(dir);
        assertEquals("9", file().getProperty("somebodyElse"));
    }

    /** No file yet: the builder's defaults, nothing else. */
    @Test void theFirstStartWritesTheDefaults() throws IOException {
        Config.load(dir);
        assertEquals(16, file().size());
    }
}
