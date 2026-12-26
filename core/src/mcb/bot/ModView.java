package mcb.bot;

/** (the Fabric mod) What /mcb status shows of a running bot; read only. */
public final class ModView {
    private ModView() { }

    public static String phase(Builder b) {
        if (!b.mainDone) return b.cleaning ? "main pass (clearing scaffolding)" : "main pass";
        return b.cleaning ? "clean-up" : "end game";
    }

    public static int scaffold(Builder b) { return b.scaffold.size(); }
    public static String activity(Builder b) { return b.activity; }
    /** Cut off from the containers (no way there the bot may take, as things stand). */
    public static boolean stranded(Builder b) { return b.stranded; }
    /** The loose block in use now (it changes when one kind runs out). */
    /** The margin of the world round the box that the planner is shown on a client site, and how far below the box's floor
     *  it reaches ({carried}: a build from the inventory alone, with no containers to refill temporary blocks from: with
     *  MCB_QUARRYHILL wide and deep enough to dig new ones on a slope, and to fetch what fell down it). */
    public static int siteMargin(boolean carried) { return carried && Supplies.QUARRY_HILL ? 12 : 6; }
    public static int siteDepth(boolean carried) { return carried && Supplies.QUARRY_HILL ? 12 : 1; }
    /** A supply container that came while the build ran (put down on a fetch for it): known from here on, read at the next survey.
     *  The first one of a build without any takes the place of the stand-in cell. */
    public static void addSupply(Builder b, mcb.build.Site.Stock st, long... blocks) {
        if (b.supplyBlocks.isEmpty()) b.stock.clear();
        b.stock.add(st);
        for (long p : blocks) { b.supplyBlocks.add(p); b.site.containerBlocks.add(p); }
    }
    public static int looseItem(Builder b) { return b.scaffoldItem; }
    /** (the RESULT line) What the bot picked up of its drops (all collects; those of THRIFT), the pieces of its ways
     *  it left standing, the loose blocks it carries, whether THRIFT is on now, and its ticks by activity. */
    public static String supplyStats(Builder b) {
        return "collected=" + b.collected + " collectWalks=" + b.collectWalks + " thriftCollects=" + b.thriftCollects
            + " ropeOrphaned=" + b.ropeOrphaned + " looseCarried=" + b.looseCarried() + " thrifty=" + b.thrifty()
            + " ticksBy=" + b.tickUse.toString().replace(" ", "");
    }
}
