package mcbc.testhooks;

import mcbc.tactical.Log;
import mcbc.tactical.ops.AreaTask;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * Test-only runner for one {@link AreaTask}, so the harness can exercise an operation without the Tactical View GUI.
 * {@code POST /areatask {"task": "ChopTreesTask", "min": [x,y,z], "max": [x,y,z]}} starts it (class name in
 * {@code mcbc.tactical.ops}), {@code {"stop": true}} stops it and {@code {"resume": true}} ticks it again;
 * {@code {"blocks": {min, max}}}, {@code {"inventory": true}} and {@code {"items": true}} are read-only probes for
 * asserting results. {@code GET /state} gains an {@code areatask} section. Only reachable when the test hooks are enabled. Client thread only.
 */
final class AreaTaskHook {
    private static AreaTask task;
    private static String name = "";
    private static AreaTask.State last;
    private static int ticks;

    private AreaTaskHook() {
    }

    static void install() {
        HookRegistry.register("areatask", AreaTaskHook::state);
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (task == null || last != AreaTask.State.RUNNING) return;
            ticks++;
            last = task.tick(mc);
            if (last != AreaTask.State.RUNNING) {
                Log.LOG.info("mcb-client TEST HOOK area task {} ended {} after {} ticks: {}", name, last, ticks, task.status());
            }
        });
    }

    static Object command(JsonObject body) {
        Minecraft mc = Minecraft.getInstance();
        if (body.has("blocks")) return blocks(mc, body.getAsJsonObject("blocks"));
        if (body.has("find")) {
            JsonObject f = body.getAsJsonObject("find");
            String want = f.get("id").getAsString();
            java.util.List<String> at = new java.util.ArrayList<>();
            for (BlockPos p : BlockPos.betweenClosed(pos(f, "min"), pos(f, "max"))) {
                if (net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(p).getBlock()).getPath().equals(want)) {
                    at.add(p.toShortString());
                }
            }
            return Map.of("at", at);
        }
        if (body.has("inventory")) return inventory(mc);
        if (body.has("items")) {
            java.util.List<String> items = new java.util.ArrayList<>();
            for (var e : mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, mc.player.getBoundingBox().inflate(48))) {
                items.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).getPath() + "x"
                    + e.getItem().getCount() + "@" + e.blockPosition().toShortString());
            }
            return Map.of("items", items);
        }
        if (body.has("resume")) {
            if (task != null) last = AreaTask.State.RUNNING; // the next tick carries on after a stop, as a runner's resume would
            return state();
        }
        if (body.has("stop")) {
            if (task != null) task.stop(mc);
            last = AreaTask.State.FAILED;
            Log.LOG.info("mcb-client TEST HOOK area task {} stopped", name);
            return state();
        }
        String cls = TestHooks.text(body, "task");
        if (task != null && last == AreaTask.State.RUNNING) task.stop(mc);
        try {
            task = (AreaTask) Class.forName("mcbc.tactical.ops." + cls).getConstructor().newInstance();
        }
        catch (ReflectiveOperationException | ClassCastException bad) {
            throw new HookServer.HookException(404, "no area task " + cls + ": " + bad);
        }
        name = cls;
        ticks = 0;
        String refused = task.start(mc, pos(body, "min"), pos(body, "max"));
        last = refused == null ? AreaTask.State.RUNNING : AreaTask.State.FAILED;
        Log.LOG.info("mcb-client TEST HOOK area task {} start: {}", cls, refused == null ? "started" : refused);
        Map<String, Object> json = state();
        json.put("refused", refused);
        return json;
    }

    /** Block id histogram of the inclusive box, for asserting what a task changed. */
    private static Object blocks(Minecraft mc, JsonObject box) {
        Map<String, Integer> counts = new java.util.TreeMap<>();
        for (BlockPos p : BlockPos.betweenClosed(pos(box, "min"), pos(box, "max"))) {
            String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(p).getBlock()).getPath();
            if (!mc.level.getFluidState(p).isEmpty() && mc.level.getFluidState(p).isSource()) id += "(source)";
            counts.merge(id, 1, Integer::sum);
        }
        return counts;
    }

    private static Object inventory(Minecraft mc) {
        Map<String, Integer> counts = new java.util.TreeMap<>();
        for (int i = 0; i < mc.player.getInventory().getContainerSize(); i++) {
            net.minecraft.world.item.ItemStack stack = mc.player.getInventory().getItem(i);
            if (!stack.isEmpty()) counts.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath(),
                stack.getCount(), Integer::sum);
        }
        return counts;
    }

    private static BlockPos pos(JsonObject body, String field) {
        JsonArray a = body.getAsJsonArray(field);
        if (a == null || a.size() != 3) throw new HookServer.HookException(400, field + " must be [x,y,z]");
        return new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    private static Map<String, Object> state() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("task", name);
        json.put("state", task == null ? null : String.valueOf(last));
        json.put("status", task == null ? null : task.status());
        json.put("progress", task == null ? null : task.progress());
        json.put("ticks", ticks);
        return json;
    }
}
