package mcb.headless;

import java.nio.file.*;
import java.util.*;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * (default3 12-13, owner's catch design, step 1) For EVERY block state of the game's registry, the game's own rules for
 * scaffolding next to it, asked in a real level (not by hand):
 *   above    a scaffolding piece survives in the cell directly above it (ScaffoldingBlock.canSurvive; nothing else
 *            around): the catch can put its piece on this block's top face
 *   sturdyUp the block's top face is sturdy in the level (isFaceSturdy UP): what the bot's StateInfo.sturdyTop says
 *   side     a piece survives in the air cell beside it (east), with air under that cell: scaffolding "hangs" off it
 *   under    a piece survives in the air cell directly under it (air under that cell too)
 * One line per state: state, above, sturdyUp, side, under (1/0). Header: the registry size and a hash of every state's
 * name, so a check fails when the registry changes.
 *   java ... mcb.headless.ScaffoldTable OUT.tsv            write the table
 *   java ... mcb.headless.ScaffoldTable --check FILE.tsv   regenerate, exit 1 if anything differs (registry or rules)
 */
public final class ScaffoldTable {
    public static void main(String[] a) throws Exception {
        boolean check = a[0].equals("--check"); Path out = Paths.get(check ? a[1] : a[0]);
        Env env = Env.boot(Paths.get(System.getenv().getOrDefault("MCB_WORK", "/work/w") + "/tmp/scaftable-" + ProcessHandle.current().pid()));
        var level = env.level;
        BlockPos p = new BlockPos(8, level.getMinY() + 120, 8);
        env.pinSite(0, 0, 16, 16, 8, 8);
        BlockState air = Blocks.AIR.defaultBlockState(), sc = Blocks.SCAFFOLDING.defaultBlockState();
        int N = Block.BLOCK_STATE_REGISTRY.size();
        StringBuilder body = new StringBuilder(); long h = 1125899906842597L;
        for (int i = 0; i < N; i++) {
            BlockState s = Block.stateById(i);
            for (int dx = -1; dx <= 1; dx++) for (int dy = -2; dy <= 2; dy++) for (int dz = -1; dz <= 1; dz++) level.setBlock(p.offset(dx, dy, dz), air, 2 | 16);
            level.setBlock(p, s, 2 | 16);
            boolean above = safe(() -> sc.canSurvive(level, p.above()));
            boolean sturdy = safe(() -> s.isFaceSturdy(level, p, Direction.UP));
            boolean side = safe(() -> sc.canSurvive(level, p.east()));
            boolean under = safe(() -> sc.canSurvive(level, p.below()));
            String name = s.toString().replace("Block{minecraft:", "").replace("}", "");
            for (int k = 0; k < name.length(); k++) h = 31 * h + name.charAt(k);
            body.append(name).append('\t').append(above ? 1 : 0).append('\t').append(sturdy ? 1 : 0).append('\t').append(side ? 1 : 0).append('\t').append(under ? 1 : 0).append('\n');
        }
        String text = "# scaffolding next to every block state, from the game's own rules (mcb.headless.ScaffoldTable)\n"
            + "# states " + N + " registry-hash " + Long.toHexString(h) + "\n# state\tabove\tsturdyUp\tside\tunder\n" + body;
        if (check) {
            String old = Files.readString(out);
            if (!old.equals(text)) { System.out.println("ScaffoldTable: DIFFERS from " + out + " (registry or rules changed): regenerate it"); System.exit(1); }
            System.out.println("ScaffoldTable: " + N + " states, identical to " + out); System.exit(0);
        }
        Files.writeString(out, text);
        System.out.println("ScaffoldTable: " + N + " states written to " + out);
        System.exit(0);
    }
    interface B { boolean get(); }
    static boolean safe(B b) { try { return b.get(); } catch (RuntimeException e) { return false; } }
}
