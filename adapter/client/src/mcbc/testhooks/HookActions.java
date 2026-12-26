package mcbc.testhooks;

import mcbc.tactical.Log;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;

/**
 * The hook's few mutating endpoints. {@link #module} and {@link #chat} are test setup (what a human
 * does by hand before a probe); {@link #input} and {@link #widgetClick} are fallbacks for cases real
 * XTEST input cannot express and are logged loudly every time. Nothing here touches jobs directly.
 * Client thread only.
 */
final class HookActions {
    private HookActions() {
    }

    /** {@code {name, settings?: {setting: value}, keybind?: "key.keyboard.f7"|"none", active?: bool}}. */
    /** Read-only: block ids counted in the inclusive box {x1,y1,z1,x2,y2,z2} of the client level, plus the player's health. */
    static Object blocks(JsonObject body) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) throw new HookServer.HookException(409, "not in a world");
        int x1 = (int) TestHooks.number(body, "x1"), y1 = (int) TestHooks.number(body, "y1"), z1 = (int) TestHooks.number(body, "z1");
        int x2 = (int) TestHooks.number(body, "x2"), y2 = (int) TestHooks.number(body, "y2"), z2 = (int) TestHooks.number(body, "z2");
        Map<String, Integer> counts = new java.util.TreeMap<>();
        boolean cells = body.has("cells") && body.get("cells").getAsBoolean();
        List<String> list = new ArrayList<>();
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                    var st = mc.level.getBlockState(p.set(x, y, z));
                    String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
                    counts.merge(id, 1, Integer::sum);
                    if (cells) list.add(x + " " + y + " " + z + " " + st);
                }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("counts", counts);
        if (cells) json.put("cells", list);
        json.put("health", mc.player.getHealth());
        json.put("gameMode", mc.gameMode == null ? null : mc.gameMode.getPlayerMode().getName());
        return json;
    }

    static Object chat(String text) {
        if (Minecraft.getInstance().player == null) throw new HookServer.HookException(409, "not in a world");
        Log.LOG.info("mcb-client TEST HOOK setup: chat '{}'", text);
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null) throw new HookServer.HookException(409, "not connected");
        if (text.startsWith("/")) connection.sendCommand(text.substring(1));
        else connection.sendChat(text);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("sent", text);
        return json;
    }

    /** Into another single player world without closing the game: left as the player does from the pause menu, or (false) as a kick or a lost connection ends it. */
    static Object world(String name, boolean leave) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        var title = new net.minecraft.client.gui.screens.TitleScreen();
        if (leave) mc.disconnectFromWorld(net.minecraft.network.chat.Component.literal("test")); else mc.disconnect(title, false);
        mc.gui.setScreen(title);
        mc.createWorldOpenFlows().openWorld(name, () -> mc.gui.setScreen(title));
        return true;
    }
}
