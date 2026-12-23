package mcbc.meteor;

import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Modules;

/**
 * The {@code meteor} entrypoint: Fabric Loader calls it only when Meteor Client is installed, so nothing in this
 * package is loaded without Meteor. It adds Tactical View as a module (Render category); the vanilla key mapping keeps
 * working as well.
 */
public final class McbcMeteorAddon extends MeteorAddon {
    @Override
    public void onInitialize() {
        Modules.get().add(new TacticalViewModule());
    }

    @Override
    public String getPackage() {
        return "mcbc.meteor";
    }
}
