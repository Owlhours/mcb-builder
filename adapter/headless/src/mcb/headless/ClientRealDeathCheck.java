package mcb.headless;

import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import mcb.build.StateInfo;
import mcb.env.Env;
import mcb.schem.Schem;

/**
 * A death in the middle of a build, as the bench's track X has it: a small house with one door, the chests holding
 * exactly what it needs, and the bot killed (/kill: what it carries drops where it stands) once about half is
 * placed, back at the start at once. It must then start again as mcbc.Job does after a death: pick up what it
 * dropped, find that with the containers it has everything (one door: none to spare), and finish the house.
 * Exit 0 and "PASS" when all of it holds.
 */
public final class ClientRealDeathCheck {
    public static void main(String[] a) throws Exception {
        PrintStream out = System.out;
        Path universe = Files.createTempDirectory("mcb-rdeath-");
        Env env = Env.boot(universe);
        StateInfo.init();
        var gs = new mcb.mc.GameStates();
        int floor = gs.resolve("minecraft:cobblestone", mcb.mc.GameStates.CURRENT);
        int wall = gs.resolve("minecraft:oak_planks", mcb.mc.GameStates.CURRENT);
        int glass = gs.resolve("minecraft:glass", mcb.mc.GameStates.CURRENT);
        int roof = gs.resolve("minecraft:spruce_planks", mcb.mc.GameStates.CURRENT);
        int doorLo = gs.resolve("minecraft:oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]", mcb.mc.GameStates.CURRENT);
        int doorHi = gs.resolve("minecraft:oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]", mcb.mc.GameStates.CURRENT);
        int sx = 7, sy = 6, sz = 7;
        char[] ids = new char[sx * sy * sz];
        for (int y = 0; y < sy; y++) for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) {
            boolean edge = x == 0 || z == 0 || x == sx - 1 || z == sz - 1;
            int id = 0;
            if (y == 0) id = floor;
            else if (y == sy - 1) id = roof;
            else if (edge) id = (y == 2 && (x == 0 || x == sx - 1) && z == 3) || (y == 2 && z == sz - 1 && x == 3) ? glass : wall;
            if (z == 0 && x == 3 && y == 1) id = doorLo;
            if (z == 0 && x == 3 && y == 2) id = doorHi;
            ids[(y * sz + z) * sx + x] = (char) id;
        }
        Schem house = new Schem(sx, sy, sz, ids);
        int blocks = 0;
        for (char c : ids) if (c != 0) blocks++;
        ClientRun.exactMaterials = true;
        ClientRun.killAtPlaced = Integer.getInteger("mcb.killAt", blocks / 2);
        ClientRun.Outcome o = ClientRun.run(env, house);
        boolean ok = o.diedAt != null && "".equals(o.restart) && o.judge.pass && o.judge.missing == 0 && o.judge.wrong == 0 && o.judge.leftover == 0 && o.scaffoldLeft == 0;
        out.println("real death check: " + blocks + " blocks, killed at " + ClientRun.killAtPlaced + " placed"
            + (o.diedAt == null ? " (no death)" : " at " + o.diedAt[0] + "," + o.diedAt[1] + "," + o.diedAt[2])
            + "; picked up " + o.pickedUp + ", " + o.lyingAfter + " left lying; climbing: " + o.climbPicked + " (left standing " + o.climbLeft + "); start check: " + (o.restart == null ? "-" : o.restart.isEmpty() ? "ok" : o.restart)
            + "; " + o.status + " " + o.judge + " sl=" + o.scaffoldLeft + " ticks=" + o.ticks + " -> " + (ok ? "PASS" : "FAIL"));
        System.exit(ok ? 0 : 1);
    }
}
