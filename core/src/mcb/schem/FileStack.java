package mcb.schem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import mcb.schem.Nbt.CompoundTag;
import mcb.schem.Nbt.ListTag;
import mcb.schem.Nbt.NumericTag;
import mcb.schem.Nbt.StringTag;
import mcb.schem.Nbt.Tag;

/**
 * One item stack as a schematic file has it, read from any version's format: {@code {id, Count, Slot, tag}} up to
 * 1.20.4, {@code {id, count, components}} since, with a number for the id before 1.8 and the kind of a dye, potion or
 * spawn egg in {@code Damage} before 1.13.
 *
 * <p>A name before 1.13 gets its present one here, with the damage where that made the kind ({@code dye} with damage 15 is
 * bone meal, {@code coal} with 1 charcoal). Of the numbers only those that redstone and farms are likely to use are known; any
 * other becomes {@code legacy:<id>:<damage>}: that is the work of the game's own data fixers, in the adapter.
 *
 * @param slot the slot, or -1 when the file gives none (a frame's or a jukebox's one item)
 * @param id the item, always with a namespace
 * @param special the item has data a plain one lacks: a name, enchantments, a potion's effect, a book's text, what is
 *     in a shulker box. A plain item of the same id does not replace it. Wear does not count.
 * @param damage what the damage of a stack before 1.13 said beyond the present name (0: nothing): wear, a potion's effect
 */
public record FileStack(int slot, String id, int count, boolean special, int damage) {
    FileStack(int slot, String id, int count, boolean special) { this(slot, id, count, special, 0); }

    /** More stacks than any container has (a double chest is two of 27): what a damaged file lists past this is not read. */
    public static final int MAX_STACKS = 256;
    /** The most a slot can hold (the game's own limit since 1.20.5). */
    public static final int MAX_COUNT = 99;
    private static final int MAX_NAME = 100;
    private static final Pattern NAME = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /** The stacks in a container's {@code Items} list. Empty slots, stacks of 0 and what is no stack at all are left out. */
    static List<FileStack> list(CompoundTag nbt) {
        List<FileStack> out = new ArrayList<>();
        ListTag l = nbt.getListOrEmpty("Items");
        for (int i = 0; i < l.size() && out.size() < MAX_STACKS; i++) {
            FileStack s = l.get(i) instanceof CompoundTag c ? of(c) : null;
            if (s != null) out.add(s);
        }
        return out;
    }

    /** The one stack under a key ({@code RecordItem}, {@code Book}, a frame's {@code Item}), or null. */
    static FileStack single(CompoundTag nbt, String key) {
        return nbt.get(key) instanceof CompoundTag c ? of(c) : null;
    }

    /** A stack, or null if it is empty or none. */
    static FileStack of(CompoundTag t) {
        CompoundTag tag = t.getCompoundOrEmpty("tag"), components = t.getCompoundOrEmpty("components");
        // (a damage of its own, beside the id, is in every stack before 1.13 and in none since)
        int d = t.getIntOr("Damage", 0);
        Named n = switch (t.get("id")) {
            case StringTag s -> named(name(s.value()), t.get("Damage") instanceof NumericTag, d, tag);
            case NumericTag i -> numbered(i.intValue(), d, tag);
            case null, default -> null;
        };
        if (n == null || n.id.equals("minecraft:air")) return null;
        // (Without a count there is one item: the present format leaves a 1 out. The old one always wrote it.)
        int count = t.contains("count") ? t.getIntOr("count", 1) : t.getIntOr("Count", 1);
        if (count <= 0) return null;
        // before 1.9 a potion's effect and a spawn egg's mob were its damage
        boolean special = n.damage != 0 && (n.id.endsWith("potion") || n.id.equals("minecraft:spawn_egg"));
        for (String k : tag.keySet()) special |= !k.equals("Damage") && !k.equals("RepairCost");
        for (String k : components.keySet()) special |= !k.equals("minecraft:damage") && !k.equals("minecraft:repair_cost");
        int slot = t.get("Slot") instanceof NumericTag i ? i.byteValue() & 0xff : -1;
        return new FileStack(slot, n.id, Math.min(count, MAX_COUNT), special, n.damage);
    }

    /** A name from a file with its namespace, in lower case; null when it can't be the name of anything (it goes into tables and to
     *  the player, so nothing odd gets through). */
    static String name(String raw) {
        if (raw.length() > MAX_NAME) return null;
        String s = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.indexOf(':') < 0) s = "minecraft:" + s;
        return NAME.matcher(s).matches() ? s : null;
    }

    private static final String COLOURS = "white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown green red black";
    /** Items before 1.13: the old name, then the present one for damage 0, 1, 2 ... ("*" for the sixteen colours), as the game's fixers turn them (26.2). */
    private static final String VARIANTS = """
        stone stone granite polished_granite diorite polished_diorite andesite polished_andesite ; dirt dirt coarse_dirt podzol ;
        leaves oak_leaves spruce_leaves birch_leaves jungle_leaves ; leaves2 acacia_leaves dark_oak_leaves ; log oak_log spruce_log birch_log jungle_log ;
        log2 acacia_log dark_oak_log ; sapling oak_sapling spruce_sapling birch_sapling jungle_sapling acacia_sapling dark_oak_sapling ;
        planks oak_planks spruce_planks birch_planks jungle_planks acacia_planks dark_oak_planks ; sand sand red_sand ;
        quartz_block quartz_block chiseled_quartz_block quartz_pillar ; anvil anvil chipped_anvil damaged_anvil ; wool *_wool ; carpet *_carpet ;
        hardened_clay terracotta ; stained_hardened_clay *_terracotta ; silver_glazed_terracotta light_gray_glazed_terracotta ; stained_glass *_stained_glass ;
        stained_glass_pane *_stained_glass_pane ; prismarine prismarine prismarine_bricks dark_prismarine ; concrete *_concrete ;
        concrete_powder *_concrete_powder ; cobblestone_wall cobblestone_wall mossy_cobblestone_wall ; sandstone sandstone chiseled_sandstone cut_sandstone ;
        red_sandstone red_sandstone chiseled_red_sandstone cut_red_sandstone ;
        stonebrick stone_bricks mossy_stone_bricks cracked_stone_bricks chiseled_stone_bricks ;
        monster_egg infested_stone infested_cobblestone infested_stone_bricks infested_mossy_stone_bricks infested_cracked_stone_bricks infested_chiseled_stone_bricks ;
        yellow_flower dandelion ; red_flower poppy blue_orchid allium azure_bluet red_tulip orange_tulip white_tulip pink_tulip oxeye_daisy ;
        double_plant sunflower lilac tall_grass large_fern rose_bush peony ; deadbush dead_bush ; tallgrass dead_bush short_grass fern ;
        sponge sponge wet_sponge ;
        stone_slab smooth_stone_slab sandstone_slab petrified_oak_slab cobblestone_slab brick_slab stone_brick_slab nether_brick_slab quartz_slab ;
        stone_slab2 red_sandstone_slab ; wooden_slab oak_slab spruce_slab birch_slab jungle_slab acacia_slab dark_oak_slab ; coal coal charcoal ;
        fish cod salmon tropical_fish pufferfish ; cooked_fish cooked_cod cooked_salmon ;
        skull skeleton_skull wither_skeleton_skull zombie_head player_head creeper_head dragon_head ; golden_apple golden_apple enchanted_golden_apple ;
        fireworks firework_rocket ; firework_charge firework_star ;
        dye ink_sac red_dye green_dye cocoa_beans lapis_lazuli purple_dye cyan_dye light_gray_dye gray_dye pink_dye lime_dye yellow_dye light_blue_dye magenta_dye orange_dye bone_meal ;
        silver_shulker_box light_gray_shulker_box ; fence oak_fence ; fence_gate oak_fence_gate ; wooden_door oak_door ; boat oak_boat ;
        lit_pumpkin jack_o_lantern ; pumpkin carved_pumpkin ; trapdoor oak_trapdoor ; nether_brick nether_bricks ; red_nether_brick red_nether_bricks ;
        netherbrick nether_brick ; wooden_button oak_button ; wooden_pressure_plate oak_pressure_plate ; noteblock note_block ; bed *_bed ;
        banner black_banner red_banner green_banner brown_banner blue_banner purple_banner cyan_banner light_gray_banner gray_banner pink_banner lime_banner yellow_banner light_blue_banner magenta_banner orange_banner white_banner ;
        grass grass_block ; brick_block bricks ; end_bricks end_stone_bricks ; golden_rail powered_rail ; magma magma_block ; quartz_ore nether_quartz_ore ;
        reeds sugar_cane ; slime slime_block ; stone_stairs cobblestone_stairs ; waterlily lily_pad ; web cobweb ; snow snow_block ; snow_layer snow
        """;
    private static final Map<String, String[]> OLD = new HashMap<>();
    static {
        for (String v : VARIANTS.trim().split("\\s*;\\s*")) {
            String[] w = v.split("\\s+");
            String[] now = w[1].startsWith("*") ? COLOURS.replace(" ", w[1].substring(1) + " ").concat(w[1].substring(1)).split(" ") : java.util.Arrays.copyOfRange(w, 1, w.length);
            OLD.put(w[0], now);
        }
    }
    /** Old names that no item has now: they are turned in any stack. (Others, "pumpkin" or "snow", are something else today.) */
    private static final Map<String, String> RENAMED = Map.of("minecraft:boat", "minecraft:oak_boat", "minecraft:fireworks", "minecraft:firework_rocket",
        "minecraft:firework_charge", "minecraft:firework_star", "minecraft:golden_rail", "minecraft:powered_rail", "minecraft:web", "minecraft:cobweb",
        "minecraft:reeds", "minecraft:sugar_cane", "minecraft:lit_pumpkin", "minecraft:jack_o_lantern", "minecraft:commandblock_minecart", "minecraft:command_block_minecart",
        "minecraft:dye", "minecraft:ink_sac");
    /** Items by their number before 1.8, as far as redstone and farms use them. */
    private static final Map<Integer, String> NUMBERED = Map.ofEntries(Map.entry(1, "stone"), Map.entry(3, "dirt"), Map.entry(4, "cobblestone"), Map.entry(5, "planks"),
        Map.entry(12, "sand"), Map.entry(13, "gravel"), Map.entry(23, "dispenser"), Map.entry(27, "golden_rail"), Map.entry(30, "web"), Map.entry(46, "tnt"),
        Map.entry(66, "rail"), Map.entry(81, "cactus"), Map.entry(86, "pumpkin"), Map.entry(91, "lit_pumpkin"), Map.entry(259, "flint_and_steel"),
        Map.entry(261, "bow"), Map.entry(262, "arrow"), Map.entry(263, "coal"), Map.entry(264, "diamond"), Map.entry(265, "iron_ingot"), Map.entry(266, "gold_ingot"),
        Map.entry(280, "stick"), Map.entry(287, "string"), Map.entry(288, "feather"), Map.entry(289, "gunpowder"), Map.entry(295, "wheat_seeds"), Map.entry(296, "wheat"),
        Map.entry(318, "flint"), Map.entry(325, "bucket"), Map.entry(326, "water_bucket"), Map.entry(327, "lava_bucket"), Map.entry(328, "minecart"),
        Map.entry(331, "redstone"), Map.entry(332, "snowball"), Map.entry(333, "boat"), Map.entry(335, "milk_bucket"), Map.entry(338, "reeds"), Map.entry(339, "paper"),
        Map.entry(340, "book"), Map.entry(341, "slime_ball"), Map.entry(342, "chest_minecart"), Map.entry(343, "furnace_minecart"), Map.entry(344, "egg"),
        Map.entry(351, "dye"), Map.entry(352, "bone"), Map.entry(359, "shears"), Map.entry(367, "rotten_flesh"), Map.entry(368, "ender_pearl"), Map.entry(373, "potion"),
        Map.entry(374, "glass_bottle"), Map.entry(383, "spawn_egg"), Map.entry(384, "experience_bottle"), Map.entry(385, "fire_charge"), Map.entry(401, "fireworks"),
        Map.entry(407, "tnt_minecart"), Map.entry(408, "hopper_minecart"), Map.entry(2256, "record_13"), Map.entry(2257, "record_cat"), Map.entry(2258, "record_blocks"),
        Map.entry(2259, "record_chirp"), Map.entry(2260, "record_far"), Map.entry(2261, "record_mall"), Map.entry(2262, "record_mellohi"), Map.entry(2263, "record_stal"),
        Map.entry(2264, "record_strad"), Map.entry(2265, "record_ward"), Map.entry(2266, "record_11"), Map.entry(2267, "record_wait"));

    /** An item's present name, and what its old damage said that the name does not. */
    record Named(String id, int damage) { }

    static Named numbered(int id, int damage, CompoundTag tag) {
        if (id <= 0) return null;
        String n = NUMBERED.get(id);
        return n == null ? new Named("legacy:" + id + ":" + damage, damage) : named("minecraft:" + n, true, damage, tag);
    }

    /** @param old the stack is one from before 1.13 */
    private static Named named(String id, boolean old, int damage, CompoundTag tag) {
        if (id == null) return null;
        String[] kinds = old && id.startsWith("minecraft:") ? OLD.get(id.substring(10)) : null;
        if (kinds != null) return new Named("minecraft:" + kinds[damage >= 0 && damage < kinds.length ? damage : 0], 0);
        if (id.equals("minecraft:potion") && (damage & 0x4000) != 0) id = "minecraft:splash_potion";   // (1.8 and before)
        else if (id.equals("minecraft:spawn_egg")) {   // (1.9 to 1.12 name the mob in the tag, before that it is a number)
            String mob = Contents.entityName(tag.getCompoundOrEmpty("EntityTag").getStringOr("id", ""));
            if (!mob.endsWith(":")) id = mob + "_spawn_egg";
        } else if (id.startsWith("minecraft:record_")) id = "minecraft:music_disc_" + id.substring("minecraft:record_".length());
        return new Named(RENAMED.getOrDefault(id, id), damage);
    }
}
