package mcbc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The on/off settings as a person writes them: "on" and "true " were read as false, and saved so. */
class ConfigWordsTest {
    @TempDir Path dir;

    private boolean stops(String word) throws Exception {
        Files.writeString(dir.resolve("mcb-client.properties"), "stopOnDamage=" + word + "\n");
        Config.load(dir);
        return Config.stopOnDamage;
    }

    @AfterEach void back() throws Exception { stops("true"); }

    @Test void on() throws Exception { for (String w : new String[] {"on", "true ", "YES", "1"}) { stops("false"); assertTrue(stops(w), w); } }

    @Test void off() throws Exception { for (String w : new String[] {"off", "false ", "No", "0"}) { stops("true"); assertFalse(stops(w), w); } }

    @Test void anotherWordChangesNothing() throws Exception { stops("true"); assertTrue(stops("ture")); }
}
