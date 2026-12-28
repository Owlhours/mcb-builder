package mcb.headless;

import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import mcb.build.StateInfo;
import mcb.env.Env;
import mcb.schem.Schem;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The client mod starting a build again after a death, headless. The player dropped what it carried where it died;
 * the containers now hold only half the stone the build needs, and the rest lies on the ground beside the build as
 * the items dropped at the death (stone in three heaps, and some dirt). mcbc.Job used to read the containers, find
 * itself short and refuse to start again ("short of ..."); now it first goes back to the spot and picks up what lies
 * there (Builder.pickUpAround). The check: the bot picked everything up, what it carries and what the containers hold
 * is enough for the build (as Job's start check counts it), and the build ends complete.
 * Exit 0 and "PASS" when all of it holds.
 */
public final class ClientDeathCheck {
    public static void main(String[] a) throws Exception {
        PrintStream out = System.out;
        Path universe = Files.createTempDirectory("mcb-death-");
        Env env = Env.boot(universe);
        StateInfo.init();
        int sx = 6, sy = 3, sz = 6;
        char[] ids = new char[sx * sy * sz];
        int stone = new mcb.mc.GameStates().resolve("minecraft:stone", mcb.mc.GameStates.CURRENT);
        for (int y = 0; y < sy; y++) for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++)
            if (x == 0 || z == 0 || x == sx - 1 || z == sz - 1) ids[(y * sz + z) * sx + x] = (char) stone;
        Schem house = new Schem(sx, sy, sz, ids);
        ClientRun.materialShare = 0.5;
        int[] got = { -1 };
        int[] have = { 0 };
        ClientRun.beforeSurvey = (c, reader) -> {
            // the bot stands south of the box (ClientRun's start); the "death" spot is east of the box
            int bx = (int) Math.floor(c.x()), by = (int) Math.floor(c.y()), bz = (int) Math.floor(c.z());
            int dx = bx + sx + 4, dz = bz + 4;
            var level = c.player.level();
            // (what the first run left lying about goes)
            for (ItemEntity old : level.getEntitiesOfClass(ItemEntity.class, c.player.getBoundingBox().inflate(64))) old.discard();
            int[][] heaps = { { 0, 0, 20 }, { 1, 1, 16 }, { -1, 2, 10 } };
            for (int[] h : heaps) {
                ItemEntity e = new ItemEntity(level, dx + h[0] + 0.5, by + 0.3, dz + h[1] + 0.5, new ItemStack(Items.STONE, h[2]));
                e.setDefaultPickUpDelay();
                level.addFreshEntity(e);
            }
            ItemEntity d = new ItemEntity(level, dx + 0.5, by + 0.3, dz - 1 + 0.5, new ItemStack(Items.DIRT, 12));
            d.setDefaultPickUpDelay();
            level.addFreshEntity(d);
            for (int i = 0; i < 20; i++) c.tick();
            got[0] = reader.pickUpAround(dx, by, dz, 12, 2400);
            have[0] = reader.count(mcb.mc.BlockFacts.itemId(Items.STONE));
        };
        ClientRun.Outcome with = ClientRun.run(env, house);
        int need = 60, inChests = (int) Math.round(64 * ClientRun.materialShare);
        boolean ok = got[0] == 58 && have[0] + inChests >= need && with.judge.pass && with.judge.missing == 0 && with.judge.wrong == 0 && with.judge.leftover == 0 && "done".equals(with.status) && !with.died && with.scaffoldLeft == 0;
        out.println("death check: picked up " + got[0] + " of 58 items; stone carried " + have[0] + " + in the containers " + inChests + " for " + need
            + " (without the pickup: " + inChests + ", short); " + with.status + " " + with.judge + " died=" + with.died + " temporary blocks left=" + with.scaffoldLeft + " ticks=" + with.ticks + " -> " + (ok ? "PASS" : "FAIL"));
        System.exit(ok ? 0 : 1);
    }
}
