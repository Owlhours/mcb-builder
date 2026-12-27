package mcbc;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import mcb.bot.Builder;

/**
 * What whoever starts a build asks of it. {@link #PLAYER} is what /mcbc build asks. It does not change, and a restart after
 * a death takes it over.
 *
 * @param tempLeast   the temporary blocks to have before it starts
 * @param goesOn      whether it was begun before and broken off: it starts with what temporary blocks are left (some of them
 *                    stand in it by now), asks for what is short when it comes to it, and at its end takes down what the
 *                    round before left standing
 * @param scaffolding whether it wants scaffolding before it starts
 * @param autoFill    whether the supply containers may be filled for it ({@link AutoFill})
 * @param clearPasses how often it goes over the box before building, while each pass leaves fewer blocks (the first included)
 * @param strict      whether it passes only with every cell right ({@link mcb.build.Judge.Result#passStrict})
 * @param toolWork    whether farmland and dirt paths are made with a hoe or shovel from placed dirt (MCB_TOOLWORK) instead
 *                    of placed from their items
 * @param grassDirt   whether dirt goes where the grass blocks to be had don't reach: grass spreads onto it by itself
 *                    ({@link mcb.build.GrassSpread}), or the block above would turn it to dirt anyway (MCB_GRASSDIRT)
 * @param unwatched   whether it goes on by itself with nobody watching: whoever started it fetches what the build runs out of
 *                    ({@link McbcPort#restockKey}), and the prick of a berry bush does not pause it
 * @param ringPlants  whether grass and ferns just round the box may be broken where one is in the way of a cell
 * @param clearOres   whether ores are dug out of the box before building, though by hand they take longer than
 *                    {@link Config#maxClearTicks} (-Dmcbc.clearOres=off: never)
 * @param fetchesTemp whether somebody is there just now to fetch more temporary blocks: a big build that runs out of them
 *                    then pauses for them (-Dmcbc.moreTemp=off: never)
 * @param builder     sets the planner's own switches, before anything is broken or placed (bot thread)
 */
public record BuildSetup(int tempLeast, boolean goesOn, boolean scaffolding, boolean autoFill, int clearPasses, boolean strict, boolean toolWork, boolean grassDirt, boolean unwatched, boolean ringPlants, boolean clearOres, BooleanSupplier fetchesTemp, Consumer<Builder> builder) {
    public static final BuildSetup PLAYER = new BuildSetup(32, false, true, true, 1, false, false, false, false, false, false, () -> false, b -> { });
}
