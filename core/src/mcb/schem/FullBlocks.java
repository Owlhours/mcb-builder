package mcb.schem;

import java.util.HashSet;
import java.util.Set;

/**
 * Which blocks conduct redstone, for {@link Contents}: a comparator reads a container through one such block, and a chest with one
 * on top can't be opened and gives no signal. The names are the game's own answer (26.2, isRedstoneConductor of every state in the
 * registry), so "full" as a player sees it does not matter: glass, leaves, pistons and glowstone are not in here. A block the list
 * does not have, a modded one for example, does not conduct.
 */
final class FullBlocks {
    private FullBlocks() { }

    /** In each of the sixteen colours. */
    private static final String COLOURED = "wool terracotta glazed_terracotta concrete concrete_powder";
    private static final String COLOURS = "white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown green red black";
    private static final String PLAIN = """
        acacia_log acacia_planks acacia_wood amethyst_block ancient_debris andesite bamboo_block bamboo_mosaic bamboo_planks barrier basalt bedrock
        birch_log birch_planks birch_wood blackstone blue_ice bone_block bookshelf brain_coral_block bricks brown_mushroom_block bubble_coral_block
        budding_amethyst calcite cartography_table carved_pumpkin cherry_log cherry_planks cherry_wood chiseled_cinnabar chiseled_copper
        chiseled_deepslate chiseled_nether_bricks chiseled_polished_blackstone chiseled_quartz_block chiseled_red_sandstone chiseled_resin_bricks
        chiseled_sandstone chiseled_stone_bricks chiseled_sulfur chiseled_tuff chiseled_tuff_bricks cinnabar cinnabar_bricks clay coal_block
        coal_ore coarse_dirt cobbled_deepslate cobblestone copper_block copper_ore cracked_deepslate_bricks cracked_deepslate_tiles
        cracked_nether_bricks cracked_polished_blackstone_bricks cracked_stone_bricks crafting_table crimson_hyphae crimson_nylium crimson_planks
        crimson_stem crying_obsidian cut_copper cut_red_sandstone cut_sandstone dark_oak_log dark_oak_planks dark_oak_wood dark_prismarine
        dead_brain_coral_block dead_bubble_coral_block dead_fire_coral_block dead_horn_coral_block dead_tube_coral_block deepslate deepslate_bricks
        deepslate_coal_ore deepslate_copper_ore deepslate_diamond_ore deepslate_emerald_ore deepslate_gold_ore deepslate_iron_ore
        deepslate_lapis_ore deepslate_redstone_ore deepslate_tiles diamond_block diamond_ore diorite dirt dried_kelp_block dripstone_block
        emerald_block emerald_ore end_stone end_stone_bricks exposed_chiseled_copper exposed_copper exposed_cut_copper fire_coral_block
        fletching_table gilded_blackstone gold_block gold_ore granite grass_block gravel hay_block honeycomb_block horn_coral_block
        infested_chiseled_stone_bricks infested_cobblestone infested_cracked_stone_bricks infested_deepslate infested_mossy_stone_bricks
        infested_stone infested_stone_bricks iron_block iron_ore jack_o_lantern jigsaw jungle_log jungle_planks jungle_wood lapis_block lapis_ore
        lodestone loom magma_block mangrove_log mangrove_planks mangrove_roots mangrove_wood melon moss_block mossy_cobblestone mossy_stone_bricks
        mud mud_bricks muddy_mangrove_roots mushroom_stem mycelium nether_bricks nether_gold_ore nether_quartz_ore nether_wart_block netherite_block
        netherrack note_block oak_log oak_planks oak_wood obsidian ochre_froglight oxidized_chiseled_copper oxidized_copper oxidized_cut_copper
        packed_ice packed_mud pale_moss_block pale_oak_log pale_oak_planks pale_oak_wood pearlescent_froglight podzol polished_andesite
        polished_basalt polished_blackstone polished_blackstone_bricks polished_cinnabar polished_deepslate polished_diorite polished_granite
        polished_sulfur polished_tuff potent_sulfur prismarine prismarine_bricks pumpkin purpur_block purpur_pillar quartz_block quartz_bricks
        quartz_pillar raw_copper_block raw_gold_block raw_iron_block red_mushroom_block red_nether_bricks red_sand red_sandstone redstone_lamp
        redstone_ore reinforced_deepslate resin_block resin_bricks rooted_dirt sand sandstone sculk sculk_catalyst shroomlight slime_block
        smithing_table smooth_basalt smooth_quartz smooth_red_sandstone smooth_sandstone smooth_stone snow_block soul_sand soul_soil spawner sponge
        spruce_log spruce_planks spruce_wood stone stone_bricks stripped_acacia_log stripped_acacia_wood stripped_bamboo_block stripped_birch_log
        stripped_birch_wood stripped_cherry_log stripped_cherry_wood stripped_crimson_hyphae stripped_crimson_stem stripped_dark_oak_log
        stripped_dark_oak_wood stripped_jungle_log stripped_jungle_wood stripped_mangrove_log stripped_mangrove_wood stripped_oak_log
        stripped_oak_wood stripped_pale_oak_log stripped_pale_oak_wood stripped_spruce_log stripped_spruce_wood stripped_warped_hyphae
        stripped_warped_stem structure_block sulfur sulfur_bricks suspicious_gravel suspicious_sand target terracotta test_block test_instance_block
        trial_spawner tube_coral_block tuff tuff_bricks vault verdant_froglight warped_hyphae warped_nylium warped_planks warped_stem
        warped_wart_block waxed_chiseled_copper waxed_copper_block waxed_cut_copper waxed_exposed_chiseled_copper waxed_exposed_copper
        waxed_exposed_cut_copper waxed_oxidized_chiseled_copper waxed_oxidized_copper waxed_oxidized_cut_copper waxed_weathered_chiseled_copper
        waxed_weathered_copper waxed_weathered_cut_copper weathered_chiseled_copper weathered_copper weathered_cut_copper wet_sponge
        """;
    /** They conduct, but answer a comparator themselves, so nothing is read through them. (And the shulker boxes.) */
    private static final String ANSWERS = """
        barrel bee_nest beehive blast_furnace chain_command_block chiseled_bookshelf command_block crafter creaking_heart dispenser dropper furnace
        jukebox repeating_command_block respawn_anchor shulker_box smoker
        """;
    /** Names before 1.13 (a double slab was a block of its own). */
    private static final String OLD = """
        planks log log2 stonebrick brick_block double_stone_slab double_stone_slab2 double_wooden_slab purpur_double_slab hardened_clay
        stained_hardened_clay silver_glazed_terracotta lit_redstone_ore lit_redstone_lamp wool concrete concrete_powder quartz_ore nether_brick
        red_nether_brick end_bricks monster_egg lit_pumpkin magma slime melon_block
        """;
    /** The same by number, for .schematic files: runs of numbers, both ends in. */
    private static final int[][] NUMBERS = {{1, 5}, {7, 7}, {12, 17}, {19, 19}, {21, 22}, {24, 24}, {35, 35}, {41, 43}, {45, 45}, {47, 49}, {56, 58}, {73, 74}, {80, 80}, {82, 82}, {86, 88}, {91, 91},
        {97, 100}, {103, 103}, {110, 110}, {112, 112}, {121, 121}, {123, 125}, {129, 129}, {133, 133}, {153, 153}, {155, 155}, {159, 159}, {162, 162}, {165, 166}, {168, 168}, {170, 170}, {172, 174},
        {179, 179}, {181, 181}, {201, 202}, {204, 204}, {206, 206}, {213, 216}, {235, 252}};

    private static final Set<String> CONDUCT = new HashSet<>(), OWN = new HashSet<>();
    static {
        for (String n : (PLAIN + ANSWERS + OLD).trim().split("\\s+")) CONDUCT.add("minecraft:" + n);
        for (String c : COLOURS.split(" ")) for (String k : COLOURED.split(" ")) CONDUCT.add("minecraft:" + c + "_" + k);
        for (String n : ANSWERS.trim().split("\\s+")) OWN.add("minecraft:" + n);
    }

    /** Whether the block passes power on: a state as {@link PaletteResolver} writes it, or null. */
    static boolean conducts(String state) {
        if (state == null) return false;
        if (state.startsWith("legacy:")) {
            int id = Integer.parseInt(state.substring(7, state.indexOf(':', 7)));
            for (int[] n : NUMBERS) if (id >= n[0] && id <= n[1]) return true;
            return false;
        }
        String name = Contents.blockName(state);
        // (two names that are plants or a thin layer now were full blocks before 1.13)
        if (name.equals("minecraft:grass")) return Contents.property(state, "snowy") != null;
        if (name.equals("minecraft:snow")) return Contents.property(state, "layers") == null;
        return CONDUCT.contains(name) || name.endsWith("shulker_box") || name.endsWith("_slab") && "double".equals(Contents.property(state, "type"));
    }

    /** Whether a comparator facing the block reads what is behind it. */
    static boolean readThrough(String state) {
        if (!conducts(state)) return false;
        String name = Contents.blockName(state);
        return !OWN.contains(name) && !name.endsWith("shulker_box");
    }
}
