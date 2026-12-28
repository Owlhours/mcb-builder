package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import mcb.mc.GameStates;
import mcb.schem.Schem;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** (-Dmcb.oldDoors) Before 1.13 the lower half of a door held facing and open, the upper one hinge and powered. */
class OldDoorsTest {
    @TempDir Path dir;

    @BeforeAll static void game() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @AfterEach void end() { System.clearProperty("mcb.oldDoors"); }

    /** An MCEdit file one column wide: blocks and data from the ground up. */
    private Schem column(int[] blocks, int[] data) throws Exception {
        byte[] b = new byte[blocks.length], d = new byte[blocks.length];
        for (int i = 0; i < b.length; i++) { b[i] = (byte) blocks[i]; d[i] = (byte) data[i]; }
        CompoundTag t = new CompoundTag();
        t.putShort("Width", (short) 1); t.putShort("Height", (short) b.length); t.putShort("Length", (short) 1);
        t.putByteArray("Blocks", b); t.putByteArray("Data", d);
        Path f = dir.resolve("door.schematic");
        NbtIo.writeCompressed(t, f);
        return GameStates.reader().read(f);
    }
    private static BlockState at(Schem s, int y) { return Block.stateById(s.get(0, y, 0)); }

    /** Stone, an oak door that looks north, open, hinged left, and an iron door on it: east, shut, hinged right, powered. */
    private Schem doors() throws Exception { return column(new int[] {1, 64, 64, 71, 71}, new int[] {0, 3 | 4, 8, 0, 8 | 1 | 2}); }

    @Test void bothHalvesOfAnOldDoorHoldItsWholeState() throws Exception {
        System.setProperty("mcb.oldDoors", "on");
        Schem s = doors();
        BlockState oak = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, net.minecraft.core.Direction.NORTH).setValue(DoorBlock.OPEN, true)
            .setValue(DoorBlock.HINGE, DoorHingeSide.LEFT).setValue(DoorBlock.POWERED, false);
        BlockState iron = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, net.minecraft.core.Direction.EAST).setValue(DoorBlock.OPEN, false)
            .setValue(DoorBlock.HINGE, DoorHingeSide.RIGHT).setValue(DoorBlock.POWERED, true);
        assertEquals(Blocks.STONE.defaultBlockState(), at(s, 0));
        assertEquals(oak.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), at(s, 1));
        assertEquals(oak.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), at(s, 2));
        assertEquals(iron.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), at(s, 3));
        assertEquals(iron.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), at(s, 4));
    }

    @Test void halvesOfTwoDoorsStayAsTheyAre() throws Exception {
        int[] b = {64, 71, 64}, d = {3, 8, 8};
        Schem off = column(b, d);
        System.setProperty("mcb.oldDoors", "on");
        assertEquals(off.contentHash(), column(b, d).contentHash());
    }

    @Test void withoutTheSwitchEachHalfIsReadAlone() throws Exception {
        Schem s = doors();
        assertEquals(DoorHingeSide.RIGHT, at(s, 1).getValue(DoorBlock.HINGE));
        assertEquals(net.minecraft.core.Direction.EAST, at(s, 2).getValue(DoorBlock.FACING));
    }
}
