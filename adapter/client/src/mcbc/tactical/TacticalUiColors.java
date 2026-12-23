package mcbc.tactical;

/** Pure ARGB helpers for the configurable tactical-panel opacity. */
final class TacticalUiColors {
    private TacticalUiColors() {
    }

    static int withOpacity(int argb, double opacity) {
        double clamped = Math.max(0.0, Math.min(1.0, opacity));
        int sourceAlpha = argb >>> 24;
        int alpha = (int) Math.round(sourceAlpha * clamped);
        return (argb & 0x00FFFFFF) | alpha << 24;
    }
}
