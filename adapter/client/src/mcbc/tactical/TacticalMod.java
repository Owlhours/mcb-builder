package mcbc.tactical;

import mcbc.Hooks;
import net.fabricmc.api.ClientModInitializer;

/** Tactical View's client entrypoint, after the builder's. */
public final class TacticalMod implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        TacticalHooks.init();
        Hooks.OTHERS.add(() -> AreaJobRunner.INSTANCE.active() ? "an area job is running: pause or cancel it first" : null);
    }
}
