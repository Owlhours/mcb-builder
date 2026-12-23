package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcb.build.ItemInfo;
import mcb.game.Stack;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/** (MCB_TOOLWORK) The builder tills with the cheapest hoe it carries: a player's diamond one with a few uses left was used up although stone ones had been made. */
class WorkToolItemTest {
    @Test void theCheapestIsUsed() {
        RestockFoodTest.Fake c = new RestockFoodTest.Fake();
        Builder b = RestockFoodTest.builder(c);
        assertEquals(ItemInfo.NONE, b.workToolItem(4));
        c.inv[0] = new Stack(Item.getId(Items.DIAMOND_HOE), 1);
        assertEquals(Item.getId(Items.DIAMOND_HOE), b.workToolItem(4));
        c.inv[9] = new Stack(Item.getId(Items.STONE_HOE), 1);
        c.inv[10] = new Stack(Item.getId(Items.STONE_SHOVEL), 1);
        assertEquals(Item.getId(Items.STONE_HOE), b.workToolItem(4));
        assertEquals(Item.getId(Items.STONE_SHOVEL), b.workToolItem(3));
    }
}
