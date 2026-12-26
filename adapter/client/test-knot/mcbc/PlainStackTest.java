package mcbc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/** Convert.plain: a stack is plain when it has nothing beyond a fresh one of its kind; wear does not count. */
class PlainStackTest {
    @Test void wearDoesNotCountANameDoes() {
        TestServer.get();
        assertTrue(mcb.mc.Convert.plain(new ItemStack(Items.DIRT, 3)));
        ItemStack worn = new ItemStack(Items.IRON_PICKAXE);
        worn.setDamageValue(40);
        worn.set(DataComponents.REPAIR_COST, 3);
        assertTrue(mcb.mc.Convert.plain(worn));
        ItemStack named = new ItemStack(Items.DIRT);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("mine"));
        assertFalse(mcb.mc.Convert.plain(named));
        worn.set(DataComponents.CUSTOM_NAME, Component.literal("mine"));
        assertFalse(mcb.mc.Convert.plain(worn), "worn and named");
        ItemStack bare = new ItemStack(Items.IRON_PICKAXE);
        bare.remove(DataComponents.TOOL);
        assertFalse(mcb.mc.Convert.plain(bare), "something taken away from it counts, too");
    }
}
