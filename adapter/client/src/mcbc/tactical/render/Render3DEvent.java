package mcbc.tactical.render;

/** One world frame's drawing context, after the level and before the hand. */
public final class Render3DEvent {
    public final Renderer3D renderer;

    public Render3DEvent(Renderer3D renderer) {
        this.renderer = renderer;
    }
}
