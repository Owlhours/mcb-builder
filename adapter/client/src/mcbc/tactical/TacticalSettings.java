package mcbc.tactical;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * Tactical View's settings, kept in {@code config/mcb-client-tactical.properties} and saved whenever the view changes
 * one (camera speed, right-click mode, view-cube block ...). Edit the file with the game closed, or let the GUI set them.
 */
public final class TacticalSettings {
    public TacticalView.ViewMode viewMode = TacticalView.ViewMode.TopDown;
    /** Initial distance from the camera to its focus point (16..1024). */
    public Double initialDistance = 96.0;
    /** Starting downward angle of the orbit camera (5..85). */
    public Double orbitPitch = 45.0;
    /** WASD/E/Q speed multiplier: base 8 blocks/s plus 0.4 per block of camera distance; Shift is 4x (0.1..10). */
    public Double moveSpeed = 1.0;
    /** Percent of the camera distance moved per wheel notch (1..50). */
    public Double zoomPercent = 10.0;
    public TacticalView.RightClickMode rightClick = TacticalView.RightClickMode.Radial;
    /** Longest cursor ray, for loaded terrain and projected clicks (64..32768). */
    public Integer rayDistance = 4096;
    /** With no loaded block under the cursor, use the ray's point on a ground plane (only X/Z are used). */
    public Boolean projectUnloaded = true;
    /** Y offset of that ground plane from the elevation at opening/recentre (-384..384). */
    public Double planeOffset = 0.0;
    /** Opacity of the panels (0.25..1). */
    public Double panelOpacity = 0.85;
    public Boolean localJobsExpanded = true;
    /** Draw the schematic's blocks translucent while placing it, and the blocks still to place while it builds. */
    public Boolean schematicBlocks = true;
    /** Opacity of the schematic's blocks (0.1..1). */
    public Double ghostOpacity = 0.6;
    /** The block the view cube is drawn as. */
    public Block cubeBlock = Blocks.GRASS_BLOCK;

    private Path file;

    public static TacticalSettings load(Path configDir) {
        TacticalSettings s = new TacticalSettings();
        s.file = configDir.resolve("mcb-client-tactical.properties");
        if (!Files.exists(s.file)) return s;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(s.file)) {
            p.load(r);
        } catch (IOException e) {
            Log.LOG.warn("mcb-client: could not read {}: {}", s.file, e.toString());
            return s;
        }
        s.viewMode = en(p, "view-mode", TacticalView.ViewMode.class, s.viewMode);
        if (s.viewMode == TacticalView.ViewMode.Freecam) s.viewMode = TacticalView.ViewMode.TopDown;
        s.initialDistance = d(p, "initial-distance", s.initialDistance, 16, 1024);
        s.orbitPitch = d(p, "orbit-pitch", s.orbitPitch, 5, 85);
        s.moveSpeed = d(p, "move-speed", s.moveSpeed, 0.1, 10);
        s.zoomPercent = d(p, "zoom-percent", s.zoomPercent, 1, 50);
        s.rightClick = en(p, "right-click", TacticalView.RightClickMode.class, s.rightClick);
        s.rayDistance = (int) Math.round(d(p, "ray-distance", s.rayDistance.doubleValue(), 64, 32768));
        s.projectUnloaded = b(p, "project-unloaded-clicks", s.projectUnloaded);
        s.planeOffset = d(p, "ground-plane-offset", s.planeOffset, -384, 384);
        s.panelOpacity = d(p, "panel-opacity", s.panelOpacity, 0.25, 1);
        s.localJobsExpanded = b(p, "jobs-expanded", s.localJobsExpanded);
        s.schematicBlocks = b(p, "schematic-blocks", s.schematicBlocks);
        s.ghostOpacity = d(p, "schematic-opacity", s.ghostOpacity, 0.1, 1);
        String cube = p.getProperty("view-cube-block");
        Identifier id = cube == null ? null : Identifier.tryParse(cube.trim());
        if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
            Block block = BuiltInRegistries.BLOCK.getValue(id);
            if (TacticalViewCube.skinnable(block)) s.cubeBlock = block;
        }
        return s;
    }

    public void save() {
        if (file == null) return;
        Properties p = new Properties();
        p.setProperty("view-mode", (viewMode == TacticalView.ViewMode.Freecam ? TacticalView.ViewMode.Orbit : viewMode).name());
        p.setProperty("initial-distance", String.valueOf(initialDistance));
        p.setProperty("orbit-pitch", String.valueOf(orbitPitch));
        p.setProperty("move-speed", String.valueOf(moveSpeed));
        p.setProperty("zoom-percent", String.valueOf(zoomPercent));
        p.setProperty("right-click", rightClick.name());
        p.setProperty("ray-distance", String.valueOf(rayDistance));
        p.setProperty("project-unloaded-clicks", String.valueOf(projectUnloaded));
        p.setProperty("ground-plane-offset", String.valueOf(planeOffset));
        p.setProperty("panel-opacity", String.valueOf(panelOpacity));
        p.setProperty("jobs-expanded", String.valueOf(localJobsExpanded));
        p.setProperty("schematic-blocks", String.valueOf(schematicBlocks));
        p.setProperty("schematic-opacity", String.valueOf(ghostOpacity));
        p.setProperty("view-cube-block", BuiltInRegistries.BLOCK.getKey(cubeBlock).toString());
        try {
            Files.createDirectories(file.getParent());
            try (Writer w = Files.newBufferedWriter(file)) {
                p.store(w, "MCB client: Tactical View settings (see client/README.md)");
            }
        } catch (IOException e) {
            Log.LOG.warn("mcb-client: could not write {}: {}", file, e.toString());
        }
    }

    private static double d(Properties p, String k, double def, double min, double max) {
        try {
            String v = p.getProperty(k);
            return v == null ? def : Math.max(min, Math.min(max, Double.parseDouble(v.trim())));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static boolean b(Properties p, String k, boolean def) {
        String v = p.getProperty(k);
        return v == null ? def : Boolean.parseBoolean(v.trim());
    }

    private static <E extends Enum<E>> E en(Properties p, String k, Class<E> type, E def) {
        try {
            String v = p.getProperty(k);
            return v == null ? def : Enum.valueOf(type, v.trim());
        } catch (IllegalArgumentException e) {
            return def;
        }
    }
}
