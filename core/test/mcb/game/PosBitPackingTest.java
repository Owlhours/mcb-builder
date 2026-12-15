package mcb.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Bit packing of block positions: signed coordinates survive the round trip and nearby positions stay distinct. */
class PosBitPackingTest {

    @Test
    void roundTripsNegativeCoordinates() {
        int[][] positions = {
            {-1, -1, -1},
            {-1, 0, 0},
            {0, -1, 0},
            {0, 0, -1},
            {-2, -3, -4},
            {-64, -32, -16},
            {-123456, -1024, -654321},
            {-1000000, -2048, -2000000}
        };
        for (int[] pos : positions) {
            int x = pos[0], y = pos[1], z = pos[2];
            long packed = Pos.pack(x, y, z);
            String label = x + "," + y + "," + z;
            assertEquals(x, Pos.x(packed), "x for " + label);
            assertEquals(y, Pos.y(packed), "y for " + label);
            assertEquals(z, Pos.z(packed), "z for " + label);
        }
        assertTrue(Pos.pack(-1, -1, -1) != Pos.pack(1, 1, 1));
        assertTrue(Pos.pack(-1, 0, 0) != Pos.pack(0, 0, 0));
    }

    @Test
    void roundTripsAtSignedBitLimitsWithoutCollision() {
        int minXZ = -(1 << 25);
        int maxXZ = (1 << 25) - 1;
        int minY = -(1 << 11);
        int maxY = (1 << 11) - 1;
        int[] xs = {minXZ, minXZ + 1, -1, 0, 1, maxXZ - 1, maxXZ};
        int[] ys = {minY, minY + 1, -1, 0, 1, maxY - 1, maxY};
        int[] zs = {minXZ, minXZ + 1, -1, 0, 1, maxXZ - 1, maxXZ};

        Set<Long> seen = new HashSet<>();
        int count = 0;
        for (int x : xs) {
            for (int y : ys) {
                for (int z : zs) {
                    long packed = Pos.pack(x, y, z);
                    String label = x + "," + y + "," + z;
                    assertTrue(seen.add(packed), "collision at " + label);
                    assertEquals(x, Pos.x(packed), "x for " + label);
                    assertEquals(y, Pos.y(packed), "y for " + label);
                    assertEquals(z, Pos.z(packed), "z for " + label);
                    count++;
                }
            }
        }
        assertEquals(7 * 7 * 7, count);
        assertEquals(count, seen.size());
    }

    @Test
    void fullYRangeAndWideXZRangesRemainDistinct() {
        int fixedX = -1234;
        int fixedY = -777;
        int fixedZ = 5678;

        Set<Long> xPacks = new HashSet<>();
        for (int x = -2048; x <= 2047; x++) {
            long packed = Pos.pack(x, fixedY, fixedZ);
            assertTrue(xPacks.add(packed));
            assertEquals(x, Pos.x(packed));
            assertEquals(fixedY, Pos.y(packed));
            assertEquals(fixedZ, Pos.z(packed));
        }
        assertEquals(4096, xPacks.size());

        Set<Long> zPacks = new HashSet<>();
        for (int z = -2048; z <= 2047; z++) {
            long packed = Pos.pack(fixedX, fixedY, z);
            assertTrue(zPacks.add(packed));
            assertEquals(fixedX, Pos.x(packed));
            assertEquals(fixedY, Pos.y(packed));
            assertEquals(z, Pos.z(packed));
        }
        assertEquals(4096, zPacks.size());

        Set<Long> yPacks = new HashSet<>();
        for (int y = -2048; y <= 2047; y++) {
            long packed = Pos.pack(fixedX, y, fixedZ);
            assertTrue(yPacks.add(packed));
            assertEquals(fixedX, Pos.x(packed));
            assertEquals(y, Pos.y(packed));
            assertEquals(fixedZ, Pos.z(packed));
        }
        assertEquals(4096, yPacks.size());
    }

    @Test
    void nearbyPositionsAroundOriginNeverCollide() {
        int expected = 17 * 17 * 17;
        Set<Long> seen = new HashSet<>(expected * 2);
        for (int x = -8; x <= 8; x++) {
            for (int y = -8; y <= 8; y++) {
                for (int z = -8; z <= 8; z++) {
                    long packed = Pos.pack(x, y, z);
                    String label = x + "," + y + "," + z;
                    assertTrue(seen.add(packed), "collision at " + label);
                    assertEquals(x, Pos.x(packed), "x for " + label);
                    assertEquals(y, Pos.y(packed), "y for " + label);
                    assertEquals(z, Pos.z(packed), "z for " + label);
                }
            }
        }
        assertEquals(expected, seen.size());
    }

    @Test
    void nearbyPositionsAroundNegativeBaseNeverCollide() {
        int baseX = -1234567;
        int baseY = -1024;
        int baseZ = -2345678;
        Set<Long> seen = new HashSet<>();

        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int x = baseX + dx;
                    int y = baseY + dy;
                    int z = baseZ + dz;
                    long packed = Pos.pack(x, y, z);
                    String label = x + "," + y + "," + z;
                    assertTrue(seen.add(packed), "collision at " + label);
                    assertEquals(x, Pos.x(packed), "x for " + label);
                    assertEquals(y, Pos.y(packed), "y for " + label);
                    assertEquals(z, Pos.z(packed), "z for " + label);
                }
            }
        }
        assertEquals(5 * 5 * 5, seen.size());
    }
}
