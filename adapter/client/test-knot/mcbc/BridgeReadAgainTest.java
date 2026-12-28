package mcbc;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.TagParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The panel's picture of a schematic follows the file. */
class BridgeReadAgainTest {
    private final Path file = McbcPort.schematicDir().resolve("again.nbt");

    @AfterEach void end() throws Exception { McbcBridge.lookEveryMs = 1000; Files.deleteIfExists(file); }

    /** One block of glass in a box of the given width, at its far end: cropped, that is an offset. */
    private void save(int width) throws Exception {
        NbtIo.writeCompressed(TagParser.parseCompoundFully("{size:[" + width + ",1,1],DataVersion:" + mcb.mc.GameStates.CURRENT
            + ",entities:[],palette:[{Name:\"minecraft:glass\"}],blocks:[{pos:[" + (width - 1) + ",0,0],state:0}]}"), file);
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L + width * 5000L));
    }

    @Test void aFileSavedAgainIsReadAgain() throws Exception {
        TestWorld.fresh(new BlockPos(8, 80, 8));
        mcb.mc.BlockFacts.install();
        McbcBridge.lookEveryMs = 0;
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] {31, -117, 8});   // (half copied)
        assertNotNull(McbcBridge.info("again.nbt").error());
        assertNull(McbcBridge.schem("again.nbt"));
        save(3);
        McbcBridge.Info three = McbcBridge.info("again.nbt");
        assertNull(three.error());
        assertSame(three, McbcBridge.info("again.nbt"), "the same file is read once");
        save(6);
        McbcBridge.Info six = McbcBridge.info("again.nbt");
        assertNotEquals(three.offX() + three.sx(), six.offX() + six.sx());
        BlockPos min = new BlockPos(100, 64, 100);
        assertEquals("again.nbt " + (100 - six.offX()) + " " + (64 - six.offY()) + " " + (100 - six.offZ()), McbcBridge.buildArgs(three, min), "picked before it was saved again");
    }
}
