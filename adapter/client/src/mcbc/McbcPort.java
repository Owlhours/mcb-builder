package mcbc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;

/** Read-only view of the builder's job and supply containers for code outside this package. */
public final class McbcPort {
    private McbcPort() { }

    /** The job's state, "NONE" when there is none: NEW, RUNNING, PAUSED or DONE otherwise. */
    public static String jobState() {
        Job j = Driver.job;
        return j == null ? "NONE" : j.state.name();
    }

    /** The bot is driving the local player right now (movement input, view and clicks are its own). */
    public static boolean botDriving() {
        return "RUNNING".equals(jobState());
    }

    /** A job exists (running or paused): the builder holds this player until it is stopped. */
    public static boolean hasJob() {
        String s = jobState();
        return s.equals("RUNNING") || s.equals("PAUSED");
    }

    /** Why the paused build paused (the text after "paused: "), or null. */
    public static String pauseReason() { Job j = Driver.job; return j == null || j.state != Job.State.PAUSED ? null : j.pauseReason; }

    /** The player asked the paused build to go on (it does at the next tick without a screen). */
    public static boolean resumeAsked() { Job j = Driver.job; return j != null && j.resumeAsked; }

    /** The registry name of the item a paused gathered build is out of ("glass"), or null. Only while that is
     *  why it is paused: any other reason (the player's own pause, a death, a danger) is not the gathering run's to end. */
    public static String restockKey() {
        Job j = Driver.job;
        if (j == null || j.state != Job.State.PAUSED || j.restockItem < 0 || j.restockCount <= 0) return null;
        if (j.pauseReason == null || !j.pauseReason.startsWith("out of ")) return null;
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(mcb.mc.BlockFacts.item(j.restockItem)).getPath();
    }

    /** What the paused build still needs, by item id ({@link #restockKey}'s among them); empty: not known. */
    public static java.util.Map<String, Integer> restockNeed() {
        Job j = Driver.job;
        java.util.Map<String, Integer> out = new java.util.LinkedHashMap<>();
        if (j != null && j.restockNeed != null) for (var e : j.restockNeed.entrySet())
            out.put(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(mcb.mc.BlockFacts.item(e.getKey())).getPath(), e.getValue());
        return out;
    }

    /** Whether the paused build waits only for more temporary blocks: it can go on without them. */
    public static boolean restockTemp() { Job j = Driver.job; return j != null && j.restockTemp && restockKey() != null; }

    /** The temporary blocks the build wants at least. */
    public static int tempLeast() { Job j = Driver.job; return j == null ? 0 : j.setup.tempLeast(); }

    /** How many more of restockKey() the paused build needs. */
    public static int restockCount() { Job j = Driver.job; return j == null ? 0 : j.restockCount; }

    /** The last build's end text (PASS/FAIL line), or null. */
    public static String lastEndText() {
        Job j = Driver.job != null ? Driver.job : Driver.last;
        return j == null ? null : j.endText;
    }

    public static String jobName() {
        Job j = Driver.job;
        return j == null ? "" : j.name;
    }

    /** The registered supply containers (one block each). */
    public static List<BlockPos> supplies() { return new ArrayList<>(Driver.supplies); }

    /** The other half of a double chest at p, or null. */
    public static BlockPos otherHalf(BlockPos p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        var s = mc.level.getBlockState(p);
        if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE) return p.relative(ChestBlock.getConnectedDirection(s));
        return null;
    }

    public static Path schematicDir() { return FabricLoader.getInstance().getGameDir().resolve("schematics"); }

    /** Schematic file names in .minecraft/schematics, as /mcbc list shows them. */
    public static String[] schematicNames() {
        Path dir = schematicDir();
        if (!Files.isDirectory(dir)) return new String[0];
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile).map(p -> p.getFileName().toString())
                .filter(n -> n.endsWith(".schem") || n.endsWith(".litematic") || n.endsWith(".nbt") || n.endsWith(".schematic"))
                .sorted().toArray(String[]::new);
        } catch (IOException e) {
            return new String[0];
        }
    }
}
