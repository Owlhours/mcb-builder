package mcbc.testhooks;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcbc.tactical.TacticalTestProbe;
import mcbc.tactical.jobs.AreaJobs;
import mcbc.tactical.jobs.JobRunView;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** The built-in {@code GET /state} sections. Each provider runs on the client thread and only reads. */
final class GameStateProviders {
    private static final int CHAT_LINES = 50;

    private GameStateProviders() {
    }

    static void registerDefaults() {
        HookRegistry.register("player", GameStateProviders::player);
        HookRegistry.register("inventory", GameStateProviders::inventory);
        HookRegistry.register("window", UiGeometry::window);
        HookRegistry.register("chat", GameStateProviders::chat);
        HookRegistry.register("fence", mcbc.tactical.ops.AreaFence::describe);
        HookRegistry.register("supplyStock", mcbc.SupplyStock::describe);
        HookRegistry.register("jobs", GameStateProviders::jobs);
        HookRegistry.register("build", () -> java.util.Map.of("state", mcbc.McbcPort.jobState(), "endText", String.valueOf(mcbc.McbcPort.lastEndText())));
        HookRegistry.register("tactical", TacticalTestProbe::snapshot);
    }

    private static Object player() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("x", player.getX());
        json.put("y", player.getY());
        json.put("z", player.getZ());
        json.put("yaw", player.getYRot());
        json.put("pitch", player.getXRot());
        json.put("dimension", mc.level.dimension().identifier().toString());
        json.put("selectedSlot", player.getInventory().getSelectedSlot());
        json.put("health", player.getHealth());
        json.put("onGround", player.onGround());
        return json;
    }

    private static Object inventory() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return null;
        Inventory inventory = player.getInventory();
        List<Object> slots = new ArrayList<>();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty()) continue;
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("slot", slot);
            json.put("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            json.put("count", stack.getCount());
            slots.add(json);
        }
        return slots;
    }

    private static Object chat() {
        Object messages = Reflect.field(Minecraft.getInstance().gui.hud.getChat(), "allMessages");
        List<Object> lines = new ArrayList<>();
        if (!(messages instanceof List<?> list)) return lines;
        for (int i = Math.min(list.size(), CHAT_LINES) - 1; i >= 0; i--) {
            if (list.get(i) instanceof GuiMessage message) lines.add(message.content().getString());
        }
        return lines;
    }

    private static Object jobs() {
        List<Object> runs = new ArrayList<>();
        for (JobRunView run : AreaJobs.projection()) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("runId", run.id().value());
            json.put("status", run.status().name());
            json.put("operation", run.operationKey().typeId().value());
            json.put("reason", run.reason());
            json.put("progress", run.progress().map(p -> p.completed() + "/" + p.total()).orElse(null));
            runs.add(json);
        }
        return runs;
    }
}
