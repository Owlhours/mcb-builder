package mcbc.tactical;

/** The Schematic panel's offer to fetch what a build is short of. A part of the mod that can do that sets {@link #now} at start-up; without one the button is not there. */
public final class GatherOffer {
    private GatherOffer() { }

    public interface Source {
        boolean gathering();
        boolean surveying();
        boolean pending(String args);
        /** It first looks into containers, and shows the plan after that. */
        boolean looksInChestsFirst();
    }

    public static volatile Source now;
}
