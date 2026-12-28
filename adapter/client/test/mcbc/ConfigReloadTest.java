package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** /mcbc reload with a line deleted while the game runs: the default is back, as the file's header says. */
class ConfigReloadTest {
    @TempDir Path dir;

    private void load(String text) throws Exception {
        Files.writeString(dir.resolve("mcb-client.properties"), text);
        Config.load(dir);
    }

    @AfterEach void back() throws Exception { load(""); }

    /** A file that can't be read (saved in another encoding, a broken escape) is not written over with the defaults. */
    @Test void aFileThatCantBeReadStaysAndSoDoTheSettings() throws Exception {
        Path file = dir.resolve("mcb-client.properties");
        for (byte[] bad : new byte[][] {"minFood=5\nmeteorOff=caf\u00e9\n".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), "minFood=5\nmeteorOff=\\u00zz\n".getBytes()}) {
            load("minFood=3\n");
            Files.write(file, bad);
            Config.load(dir);
            assertEquals(3, Config.minFood);
            org.junit.jupiter.api.Assertions.assertArrayEquals(bad, Files.readAllBytes(file));
        }
    }

    @Test void aDeletedLineGivesTheDefaultBack() throws Exception {
        load("hostileRadius=4\nstopOnDamage=false\nminFood=3\n");
        assertEquals(4, Config.hostileRadius);
        load("minFood=3\n");
        assertEquals(16, Config.hostileRadius);
        assertTrue(Config.stopOnDamage);
        assertEquals(3, Config.minFood);
        assertTrue(Files.readString(dir.resolve("mcb-client.properties")).contains("stopOnDamage=true"));
    }
}
