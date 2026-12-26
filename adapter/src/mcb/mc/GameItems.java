package mcb.mc;

import com.mojang.serialization.Dynamic;
import mcb.schem.FileStack;
import mcb.schem.Filling;
import mcb.schem.Nbt;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.Item;

/** The items of schematic files as this game has them: the game's own data fixers turn a stack of any version into today's, as {@link GameStates} does for blocks. */
public final class GameItems implements Filling.Items {
    @Override public FileStack today(Nbt.CompoundTag stack, int dataVersion) {
        try {
            CompoundTag t = GameStates.toGame(stack);
            if (dataVersion > 0 && dataVersion < GameStates.CURRENT) {
                Dynamic<Tag> now = GameStates.fixer().update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, t), dataVersion, GameStates.CURRENT);
                if (!(now.getValue() instanceof CompoundTag c)) return null;
                t = c;
            }
            Identifier id = Identifier.tryParse(t.getStringOr("id", ""));
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id) || id.getPath().equals("air")) return null;
            // (what a fresh item of the kind lacks: a name, an effect, enchantments; not how worn it is)
            boolean special = false;
            for (String k : t.getCompoundOrEmpty("components").keySet()) special |= !k.equals("minecraft:damage") && !k.equals("minecraft:repair_cost");
            return new FileStack(-1, id.toString(), Math.max(1, t.getIntOr("count", 1)), special, 0);
        } catch (RuntimeException e) { return null; }   // (a stack the fixers can't make anything of)
    }

    @Override public int most(String id) {
        Item it = BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
        return it.getDefaultMaxStackSize();
    }
}
