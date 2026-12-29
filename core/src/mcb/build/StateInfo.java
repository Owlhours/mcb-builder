package mcb.build;

import java.util.HashMap;
import java.util.Map;

/**
 * Per block-state lookup tables: everything the planner, the judge and the target normalisation need to know about a
 * block state, indexed by the game's global state id (0 = air). The planner never sees the game's own block objects;
 * it sees these tables.
 *
 * <p>The tables are filled once per process by the Minecraft adapter for the running game version
 * ({@code mcb.mc.BlockFacts.fill()}), from the game's own block definitions. Anything else that can fill them - a
 * test palette, a table read from a file - can stand in: set {@link #filler}, or call {@link #allocate} and fill the
 * arrays before the first use.
 */
public final class StateInfo {
    private StateInfo() { }

    /** Fills the tables (see the class comment); run by {@link #init()} the first time. */
    public static Runnable filler;

    public static int N;
    /** The state's name in the game's syntax without the namespace, e.g. {@code oak_stairs[facing=north,...]} (logs). */
    public static String[] name;
    /** The block's registry name without the namespace ({@code oak_stairs}). */
    public static String[] blockName;
    /** The block's translation key ({@code block.minecraft.oak_stairs}). */
    public static String[] descriptionId;
    /** The block (a number per block, the same for all states of one block): "same block" is {@code block[a] == block[b]}. */
    public static int[] block;
    public static boolean[] air;          // air, cave_air, void_air
    public static boolean[] fluid;        // liquids and plants that only exist inside water
    public static boolean[] gravity;      // falls when unsupported (sand, gravel, concrete powder, anvil ...)
    public static boolean[] replaceable;  // placing "into" it replaces it (grass, snow layer ...)
    public static boolean[] fullCube;     // collision shape is the unit cube
    public static boolean[] killsGrass;   // (survival3) grass under this block dies (SpreadingSnowyBlock.canStayAlive); judge: dirt serves
    public static boolean[] noCollision;  // collision shape is empty
    public static boolean[] scaffolding;  // the scaffolding block: stood on from above, walked and climbed through otherwise
    public static boolean[] walkThrough;  // no obstacle to a player moving through the cell (no collision, or scaffolding)
    public static boolean[] sturdyTop;    // top face carries things that need a solid floor
    public static byte[] doorEdges;       // doors: which sides of the cell the leaf closes off (bit 0 east, 1 west, 2 south, 3 north)
    public static boolean[] handDoor;     // a door or gate that opens when clicked
    public static boolean[] closedGate;   // a closed fence gate
    /** Hurts a player who stands on it or in it: lit campfires, cactus, fire, wither roses. Never stood on or in. */
    public static boolean[] hazard;
    /** Hurts while stood on, but slowly (magma): allowed, with an eye on the bot's health. */
    public static boolean[] hot;
    /** (survival) lava, source or flowing. */
    public static boolean[] lava;
    /** (survival) water one can swim in: water (source or flowing), bubble columns, kelp, seagrass. */
    public static boolean[] water;
    /** (survival) Which tool breaks the state fastest: 0 none, 1 pickaxe, 2 axe, 3 shovel, 4 hoe, 5 shears. */
    public static byte[] tool;
    /** (MCB_TOOLWORK) A state no item places, made by using a tool on a placed block: 0 none, 3 shovel (dirt path), 4 hoe
     *  (farmland), the {@link #tool} numbering. Such a state's {@link #item} is then the block the tool is used on (dirt). */
    public static byte[] workTool;
    /** (MCB_TOOLWORK) The states {@link #toolWork} switches: {state, tool kind, item, item count, first state} without the tool and {.., .., ..} with it. */
    private static final java.util.List<int[]> WORKED = new java.util.ArrayList<>();

    /** For fillers: state i can be made with a tool of this kind on the block of state {@code from} (item {@code fromItem}). */
    public static void canBeWorked(int i, int kind, int fromItem, int from) { WORKED.add(new int[] {i, kind, item[i], itemCount[i], firstState[i], fromItem, from}); }

    /** Farmland and dirt paths are made with a hoe or shovel from now on, or (false) placed from their own items, as before. Between builds only:
     *  the client switches it for each build, as that build asks. */
    public static void toolWork(boolean on) {
        for (int[] w : WORKED) {
            int i = w[0];
            workTool[i] = (byte) (on ? w[1] : 0);
            item[i] = on ? w[5] : w[2];
            itemCount[i] = (byte) (on ? 1 : w[3]);
            firstState[i] = (char) (on ? w[6] : w[4]);
        }
    }
    /** Plants that cover sides of their own cell, one item a side (vines, glow lichen, sculk veins, resin clumps): the sides the state covers, bit d = the
     *  neighbour in direction d (face numbering); 0 for every other block. */
    public static byte[] faces;
    /** ... whose side faces may also hang from the same face of such a plant right above (vines). */
    public static boolean[] facesHang;
    /** (MCB_MULTIFACE) A state with several of those faces is placed with a click a face from now on and takes an item for each, or (false) has no click, as before. */
    public static void multiFace(boolean on) { for (int i = 0; i < N; i++) if (faces[i] != 0) itemCount[i] = (byte) (on ? Integer.bitCount(faces[i]) : 1); }
    /** (MCB_MULTIFACE) Is this a state of several faces, each with a click of its own? */
    public static boolean manyFaces(int s) { return faces[s] != 0 && itemCount[s] > 1; }

    /** A small mushroom: goes only where the light (sky or lamp, the hour does not matter) is under 13 on a solid block, or in any light on mycelium, podzol and nylium. */
    public static boolean mushroom(int s) { return "brown_mushroom".equals(blockName[s]) || "red_mushroom".equals(blockName[s]); }

    /** Sweet berry bushes that have grown hurt who moves in them. The client mod pauses a build that hurts the player, so there they are a hazard
     *  elsewhere they stay what they were. */
    public static void berriesHurt(boolean on) {
        for (int i = 0; i < N; i++) if (name[i].contains("sweet_berry_bush") && !name[i].contains("age=0")) hazard[i] = on;
    }
    /** Climbing: 1 = ladder; 2 = a trapdoor that opens by hand, open; 3 = the same, closed in the top half of its cell. */
    public static byte[] rung;
    /** For ladders and trapdoors: 1 + the 2D index of their facing. */
    public static byte[] rungFacing;
    public static boolean[] leaves;
    public static boolean[] climbable;
    public static boolean[] interactive;  // right-clicking it does something (so a block can only be placed against it while sneaking)
    public static boolean[] secondary;    // upper door half, bed head, upper half of a double plant: appears by itself with its primary part
    public static boolean[] late;         // iron doors, TNT: placed last so that they do not shut the builder in or out (or go off)
    public static boolean[] technical;    // not part of what a builder places: piston heads, moving pistons, portals, structure voids ...
    public static char[] dewater;         // same state with waterlogged=false
    public static char[] canon;           // representative of the state's equivalence class for judging
    public static char[] loose;           // canon, further ignoring what is set after placing (repeater delay, open/closed ...) or settles by itself (chest halves)
    public static int[] item;             // the item that places this block (ItemInfo.AIR if none)
    public static byte[] itemCount;       // how many of that item the state takes (double slab 2, 3 snow layers 3 ...)
    /** Potted plants: the plant that goes into the placed, empty pot; {@link ItemInfo#NONE} for everything else. */
    public static int[] contentItem;
    /** Collision box extent within the player's footprint when centred on the cell, in 1/16: top and bottom; top=0 if nothing. */
    public static byte[] colTop, colBottom;
    /** The same over the whole cell (not just the footprint): top of the highest and bottom of the lowest collision box, in 1/16. */
    public static byte[] anyTop, anyBottom;
    /** The outline shape (what the crosshair hits) as boxes in the cell, 6 floats each (min x y z, max x y z). */
    public static float[][] outline;
    /** Blocks the game draws and hits at a per-position random offset (bamboo, flowers, pointed dripstone, ...): the
     *  largest horizontal and vertical offset (Block.getMaxHorizontalOffset / getMaxVerticalOffset, 0 = none; vertical
     *  only for the XYZ kind). {@link #outline} is stored without the offset; {@link #offsetX} etc. give it per cell. */
    public static float[] offH, offV;
    /** Hardness ({@code < 0}: cannot be broken), and whether breaking it by hand drops nothing (takes longer). */
    public static float[] destroyTime;
    public static boolean[] needsTool;
    /** For states placed with several of their item (double slab, 3 candles ...): the state the first click makes. Else the state itself. */
    public static char[] firstState;
    /** Exempt from judging under the wider reading (decoration that is not a full block; see Judge). */
    public static boolean[] decorWide;
    /** Blocks only an operator in creative mode can place (command, structure, jigsaw and test blocks). */
    public static boolean[] gameMaster;

    // ---- block kinds the planner treats specially
    public static boolean[] chest;        // chests and trapped chests
    public static boolean[] door;         // any door
    public static boolean[] handTrapdoor; // a trapdoor that opens by hand (not iron)
    public static boolean[] fenceGate;
    public static boolean[] pistonBase;   // a piston or sticky piston (not its head)
    public static boolean[] machine;      // piston bases and heads, observers, slime and honey blocks: parts of machines
    public static boolean[] tnt, hopper, bamboo, bambooShoot, cobweb, ice, chain;
    /** (survival, MCB_TOOLS) broken without silk touch the block drops something else or nothing (glass, ice, grass block,
     *  stone, ores, glowstone, bookshelves ...): the bot breaks it with a silk-touch tool when it carries one. */
    public static boolean[] silk;
    /** (survival) powder snow (MCB_SNOWGUARD / MCB_SNOWDIG). */
    public static boolean[] powder;

    // ---- properties
    /** Chests: 0 single, 1 left, 2 right; the state's facing (face numbering), the same state as a single chest, and
     *  the direction (face numbering) of the other half (for left and right). */
    public static byte[] chestType, chestFacing, chestLink;
    public static char[] chestSingle;
    /** Doors: the lower half; the facing (face numbering); the hinge on the right. */
    public static boolean[] doorLower, doorHingeRight;
    public static byte[] doorFacing;
    /** Pistons: their facing (face numbering). */
    public static byte[] facing;
    /** The axis property (0 x, 1 y, 2 z; 1 for states without one). */
    public static byte[] axis;
    /** Scaffolding: its distance, and its bottom flag. */
    public static byte[] scaffoldDistance;
    public static boolean[] scaffoldBottom;

    /** Default state of each block, by registry name without the namespace. */
    public static final Map<String, Integer> defaults = new HashMap<>();

    /** Properties a player sets by right-clicking the placed block (judged leniently in one place, see loose). */
    public static final java.util.Set<String> ADJUSTABLE = java.util.Set.of("delay", "mode", "open", "inverted", "note");

    /** (MCB_TOOLWORK) Can a tool of this kind (3 shovel, 4 hoe) turn the block of state w into its {@link #workTool} target
     *  (HoeItem tillables to farmland, ShovelItem flattenables)? By block name; the oracle has the last word. */
    public static boolean workBase(int w, int kind) {
        if (w <= 0 || blockName == null) return false;
        String b = blockName[w];
        if (kind == 4) return b.equals("dirt") || b.equals("grass_block") || b.equals("dirt_path");
        if (kind == 3) return b.equals("dirt") || b.equals("grass_block") || b.equals("podzol") || b.equals("coarse_dirt") || b.equals("mycelium") || b.equals("rooted_dirt");
        return false;
    }
    /** (MCB_TOOLWORK) Tool uses one tool is reckoned to give in the bill of materials (an iron tool lasts 250; re-tilling
     *  dried or trampled farmland takes more). */
    public static final int WORK_PER_TOOL = 200;

    public static boolean ready() { return N > 0; }

    /** Makes sure the tables are filled (runs {@link #filler} the first time). */
    public static void init() {
        if (ready()) return;
        if (filler == null) throw new IllegalStateException("the block-state tables are not filled: the Minecraft adapter (mcb.mc.BlockFacts) or a test palette must set StateInfo.filler first");
        filler.run();
        if (!ready()) throw new IllegalStateException("StateInfo.filler left the tables empty");
    }

    /** Allocates every table for n states (for fillers). */
    public static void allocate(int n) {
        WORKED.clear();
        name = new String[n]; blockName = new String[n]; descriptionId = new String[n]; block = new int[n];
        air = new boolean[n]; fluid = new boolean[n]; gravity = new boolean[n]; replaceable = new boolean[n]; fullCube = new boolean[n];
        noCollision = new boolean[n]; scaffolding = new boolean[n]; walkThrough = new boolean[n]; sturdyTop = new boolean[n];
        doorEdges = new byte[n]; handDoor = new boolean[n]; closedGate = new boolean[n]; hazard = new boolean[n]; hot = new boolean[n]; killsGrass = new boolean[n]; lava = new boolean[n]; water = new boolean[n]; tool = new byte[n]; workTool = new byte[n];
        faces = new byte[n]; facesHang = new boolean[n];
        rung = new byte[n]; rungFacing = new byte[n]; leaves = new boolean[n]; climbable = new boolean[n]; interactive = new boolean[n];
        secondary = new boolean[n]; late = new boolean[n]; technical = new boolean[n];
        dewater = new char[n]; canon = new char[n]; loose = new char[n]; item = new int[n]; itemCount = new byte[n]; contentItem = new int[n];
        colTop = new byte[n]; colBottom = new byte[n]; anyTop = new byte[n]; anyBottom = new byte[n]; outline = new float[n][]; offH = new float[n]; offV = new float[n];
        destroyTime = new float[n]; needsTool = new boolean[n]; firstState = new char[n];
        decorWide = new boolean[n]; gameMaster = new boolean[n];
        chest = new boolean[n]; door = new boolean[n]; handTrapdoor = new boolean[n]; fenceGate = new boolean[n]; pistonBase = new boolean[n];
        machine = new boolean[n]; powder = new boolean[n]; tnt = new boolean[n]; hopper = new boolean[n]; bamboo = new boolean[n]; bambooShoot = new boolean[n];
        cobweb = new boolean[n]; ice = new boolean[n]; chain = new boolean[n]; silk = new boolean[n];
        chestType = new byte[n]; chestFacing = new byte[n]; chestLink = new byte[n]; chestSingle = new char[n];
        doorLower = new boolean[n]; doorHingeRight = new boolean[n]; doorFacing = new byte[n]; facing = new byte[n]; axis = new byte[n];
        scaffoldDistance = new byte[n]; scaffoldBottom = new boolean[n];
        defaults.clear();
        N = n;
    }

    /** Water or lava itself, source or flowing (not a plant in water, not a waterlogged block). */
    public static boolean plainFluid(int s) {
        return fluid[s] && ("water".equals(blockName[s]) || "lava".equals(blockName[s]));
    }
    /** The default state of a block by registry name ({@code "moss_block"}), or -1 if the game has no such block. */
    public static int defaultState(String blockName) { return defaults.getOrDefault(blockName, -1); }

    /** "Decorative" for judging purposes: a block with no collision box at all (flowers, torches, signs, rails, redstone dust ...). */
    public static boolean decorative(int id) { return noCollision[id] && !air[id] && !(COUNT_DECOR && does(blockName[id]) && !hangingPod(id)); }

    /** A propagule hanging under mangrove leaves: only a tree or bone meal makes it, the item places the sapling on the ground. So it stays decoration. */
    public static boolean hangingPod(int id) { return "mangrove_propagule".equals(blockName[id]) && name[id].contains("hanging=true"); }

    /** A block without a collision box that does something in a farm or a machine: cane, saplings, torches, rails, redstone.
     *  Flowers, grass and the like are not: they stay decoration. */
    static boolean does(String block) {
        if (block == null) return false;
        return block.equals("sugar_cane") || block.endsWith("_sapling") || block.equals("mangrove_propagule") || block.endsWith("torch")
            || block.endsWith("rail") || block.equals("redstone_wire") || block.equals("lever") || block.endsWith("_button")
            || block.endsWith("_pressure_plate") || block.equals("tripwire") || block.equals("tripwire_hook");
    }

    /** (MCB_COUNTDECOR, on; =off) cane, saplings, torches, rails and redstone are no decoration: judged and repaired like any
     *  other block (a farm without them does nothing), and the judge's survival rule sees the schematic's own water. */
    public static boolean COUNT_DECOR = countDecor();   // (not final: the test sets it)
    private static boolean countDecor() { return !"off".equals(System.getenv("MCB_COUNTDECOR")); }

    /** The wider reading of "decorative" (see {@link #decorWide}). */
    public static boolean decorativeWide(int id) { return decorWide[id]; }

    /** Blocks only an operator in creative mode can place (the earlier attempt took them out of its targets). */
    public static boolean gameMaster(int id) { return gameMaster[id]; }

    public static String name(int id) { return name[id]; }

    /** The game's position seed for block offsets (Mth.getSeed(x, 0, z)). */
    static long offsetSeed(int x, int z) {
        long l = (long) (x * 3129871) ^ (long) z * 116129781L;
        l = l * l * 42317861L + l * 11L;
        return l >> 16;
    }
    /** The block's offset at (x, z), as BlockBehaviour's offset functions compute it (0 for blocks without one). */
    public static double offsetX(int s, int x, int z) {
        float m = offH[s]; if (m == 0) return 0;
        return Math.max(-m, Math.min(m, ((offsetSeed(x, z) & 15L) / 15.0f - 0.5) * 0.5));
    }
    public static double offsetZ(int s, int x, int z) {
        float m = offH[s]; if (m == 0) return 0;
        return Math.max(-m, Math.min(m, ((offsetSeed(x, z) >> 8 & 15L) / 15.0f - 0.5) * 0.5));
    }
    public static double offsetY(int s, int x, int z) {
        float m = offV[s]; if (m == 0) return 0;
        return ((offsetSeed(x, z) >> 4 & 15L) / 15.0f - 1.0) * m;
    }
}
