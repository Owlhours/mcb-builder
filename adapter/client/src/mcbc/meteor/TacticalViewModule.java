package mcbc.meteor;

import mcbc.tactical.TacticalHooks;
import mcbc.tactical.TacticalView;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.render.Freecam;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;

/**
 * Tactical View as a Meteor module: turning it on opens the view, turning it off closes it, and closing the view any
 * other way (Esc, Exit, its key, leaving the world) turns the module off. Meteor's Freecam is switched off while the
 * view is open (both would move the camera) and switched back on afterwards if it was on. The view's settings stay in
 * the mod's own file.
 */
public final class TacticalViewModule extends Module implements TacticalHooks.Integration {
    private boolean syncing;
    private boolean freecamWasOn;

    public TacticalViewModule() {
        super(Categories.Render, "tactical-view", "MCB Builder's Tactical View: an RTS-style camera to place schematics, pick supply chests and run area jobs.");
        TacticalHooks.addIntegration(this);
    }

    @Override
    public void onActivate() {
        if (syncing) return;
        syncing = true;
        try {
            TacticalView.INSTANCE.open();
        } finally {
            syncing = false;
        }
        if (!TacticalView.INSTANCE.isActive()) toggle();
    }

    @Override
    public void onDeactivate() {
        if (syncing) return;
        syncing = true;
        try {
            TacticalView.INSTANCE.close();
        } finally {
            syncing = false;
        }
    }

    @Override
    public void stateChanged(boolean open) {
        if (syncing || isActive() == open) return;
        syncing = true;
        try {
            toggle();
        } finally {
            syncing = false;
        }
    }

    /**
     * Before Meteor's own game-left sweep, which calls onDeactivate on active modules but leaves them on (so they would
     * come back on the next join): switched off here, the sweep skips this module and the view stays closed.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    private void onGameLeft(GameLeftEvent event) {
        if (isActive()) toggle();
    }

    @Override
    public void beforeOpen() {
        Freecam freecam = Modules.get().get(Freecam.class);
        freecamWasOn = freecam != null && freecam.isActive();
        if (freecamWasOn) freecam.toggle();
    }

    @Override
    public void afterClose() {
        if (!freecamWasOn) return;
        freecamWasOn = false;
        // later, and only while still in a world: Freecam switched on while leaving the game would crash on its next tick
        mc.execute(() -> {
            Freecam freecam = Modules.get().get(Freecam.class);
            if (freecam != null && !freecam.isActive() && mc.player != null && mc.level != null && mc.getConnection() != null) freecam.toggle();
        });
    }
}
