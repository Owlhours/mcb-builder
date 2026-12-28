package mcb.headless;

import java.io.PrintStream;
import java.nio.file.Files;
import mcb.build.StateInfo;
import mcb.env.Env;
import mcb.schem.Schem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/**
 * A build from the inventory alone (as after a gathering run: no containers) on the top of a steep hill, headless, with
 * block drops on and few temporary blocks (6 dirt). On flat ground the bot digs new ones round the site when they run
 * low. On the slope it found no ground at the height of the box's floor, and what it broke up on the walls fell out of the
 * part of the world the planner was shown (6 blocks round the box, one below its floor): it ran out, and on real slopes
 * the cells up high were left out (seen: 86 and 160 missing). With MCB_QUARRYHILL (run this with it: the
 * switch is off by default) it must end complete without ever running out. Exit 0 and "PASS" when it does.
 *
 * Two things that are not about the slope are kept out of it. The bot carries 8 spare planks: one it broke and did not
 * fetch again (it lay on the ground, on the other side of the wall) left the build a block short in 4 of 24 runs. And the
 * tower has a doorway: shut in a closed shaft, the bot broke out through the wall at the end, over and over at the same
 * two cells, and left them open in 6 of 36. With the doorway 16 dirt last to the end here even without
 * the switch, so it starts with 6 (24 seeds: without the switch 21 run out, with it none).
 */
public final class ClientSlopeCheck {
    public static void main(String[] a) throws Exception {
        PrintStream out = System.out;
        Env env = Env.boot(Files.createTempDirectory("mcb-slope-"));
        StateInfo.init();
        int sx = 7, sy = 14, sz = 7;
        char[] ids = new char[sx * sy * sz];
        int planks = new mcb.mc.GameStates().resolve("minecraft:oak_planks", mcb.mc.GameStates.CURRENT);
        int need = 0;
        for (int y = 0; y < sy; y++) for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++)
            if ((x == 0 || z == 0 || x == sx - 1 || z == sz - 1) && !(z == 0 && x == sx / 2 && y < 2)) { ids[(y * sz + z) * sx + x] = (char) planks; need++; }
        ClientRun.carryAll = true;
        ClientRun.carried = new java.util.LinkedHashMap<>();
        ClientRun.carried.put(Items.DIRT, 6);
        ClientRun.carried.put(Items.OAK_PLANKS, need + 8);
        ClientRun.floorY = 40;
        ClientRun.ground = o -> {
            // level for one block round the box, then two blocks down for each block out, on every side but the north (where the bot starts)
            for (int x = -24; x < sx + 24; x++) for (int z = -24; z < sz + 24; z++) {
                int down = Math.max(0, Math.max(Math.max(x - sx, -1 - x), Math.max(z - sz, -4 - z)));
                int top = Math.max(-9, -2 * down) - 1;
                for (int y = -24; y <= top; y++)
                    env.level.setBlock(new BlockPos(o[0] + x, o[1] + y, o[2] + z), (y == top ? Blocks.GRASS_BLOCK : y > top - 3 ? Blocks.DIRT : Blocks.STONE).defaultBlockState(), 2 | 16);
            }
        };
        int[] asked = new int[1];
        ClientRun.owner = (c, item) -> { if (item != mcb.mc.BlockFacts.itemId(Items.OAK_PLANKS)) asked[0]++; return false; };
        ClientRun.Outcome r = ClientRun.run(env, new Schem(sx, sy, sz, ids));
        boolean ok = r.judge.pass && r.judge.missing == 0 && r.judge.wrong == 0 && r.judge.leftover == 0 && "done".equals(r.status) && !r.died && r.scaffoldLeft == 0 && asked[0] == 0;
        out.println("slope check: " + r.status + " missing=" + r.judge.missing + " wrong=" + r.judge.wrong + " leftover=" + r.judge.leftover + " died=" + r.died
            + " temporary blocks left=" + r.scaffoldLeft + " ticks=" + r.ticks + " out of temporary blocks " + asked[0] + "x, " + r.skips + " -> " + (ok ? "PASS" : "FAIL"));
        System.exit(ok ? 0 : 1);
    }
}
