package mcbc.tactical;

import mcbc.tactical.Log;
import mcbc.tactical.planning.MinePlan;
import mcbc.tactical.planning.MinePlanBlocker;
import mcbc.tactical.planning.MinePlanRequest;
import mcbc.tactical.planning.MinePlanner;
import mcbc.tactical.planning.TerrainSnapshot;
import java.time.Clock;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

/**
 * Client plan source: bounds precheck, then a synchronous capped sample, then the pure planner.
 * Logs one {@code tactical-plan} line whenever the status, blocker, unknown count or digest changes,
 * and always for a confirmation outcome.
 */
final class ClientMinePlanSource implements MinePlanSource {
    private final Clock clock;
    private String lastLogged;
    private long sampleCells;
    private long sampleMs;
    private long planMs;

    ClientMinePlanSource(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public MinePlan plan(MinePlanRequest request, String trigger) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return MinePlanner.blocked(request, MinePlanBlocker.NO_WORLD, 0);
        long started = System.nanoTime();
        long[] sampled = {0, 0};
        MinePlan plan = MinePlanner.plan(request, level.dimension().identifier().toString(), level.getMinY(),
            level.getMaxY(), () -> {
                long sampleStart = System.nanoTime();
                TerrainSnapshot snapshot = MineTerrainSampler.sample(mc, request, clock);
                sampled[0] = snapshot.cellCount();
                sampled[1] = System.nanoTime() - sampleStart;
                return snapshot;
            });
        sampleCells = sampled[0];
        sampleMs = sampled[1] / 1_000_000;
        planMs = Math.max(0, (System.nanoTime() - started - sampled[1]) / 1_000_000);
        if (!trigger.equals("confirm")) {
            String key = plan.status() + "|" + plan.blocker() + "|" + plan.unknownTotal() + "|" + plan.digest();
            if (!key.equals(lastLogged)) {
                lastLogged = key;
                log(plan, trigger, "preview", null);
            }
        }
        return plan;
    }

    @Override
    public void report(MinePlan plan, String trigger, String outcome, String runId) {
        log(plan, trigger, outcome, runId);
    }

    private void log(MinePlan plan, String trigger, String outcome, String runId) {
        Log.LOG.info(MinePlanLog.line(plan, trigger, outcome, runId, sampleCells, sampleMs, planMs));
    }
}
