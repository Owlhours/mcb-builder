package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** survival is on by default . Before, every start wrote survival=false into the file by itself: such a file does not keep it off; the player's own word does. */
class SurvivalDefaultTest {
    @TempDir Path dir;

    private boolean loaded(String text) throws Exception {
        Path f = dir.resolve("mcb-client.properties");
        if (text != null) Files.writeString(f, text);
        Config.survival = true;
        Config.load(dir);
        return Config.survival;
    }

    @AfterEach void back() { Config.survival = true; }

    @Test void onWithoutAFile() throws Exception { assertTrue(loaded(null)); }

    @Test void theOldFilesOwnLineIsNotThePlayersWord() throws Exception {
        assertTrue(loaded("maxThinkMs=250\nmeteorOff=\nminFood=6\nsurvival=false\n"));
        assertEquals(6, Config.minFood);   // (the rest of it is kept)
    }

    @Test void switchedOffItStaysOff() throws Exception {
        assertFalse(loaded("survival=false\n"));   // (one line, as a harness writes it)
        assertFalse(loaded(null));   // (the file as this version has just written it: with configVersion)
    }
}
