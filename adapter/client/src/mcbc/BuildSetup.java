package mcbc;

import java.util.function.Consumer;
import mcb.bot.Builder;

/**
 * What whoever starts a build asks of it. {@link #PLAYER} is what /mcbc build asks. It does not change, and a restart after
 * a death takes it over.
 *
 * @param tempLeast   the temporary blocks to have before it starts
 * @param scaffolding whether it wants scaffolding before it starts
 * @param autoFill    whether the supply containers may be filled for it ({@link AutoFill})
 * @param clearPasses how often it goes over the box before building, while each pass leaves fewer blocks (the first included)
 * @param strict      whether it passes only with every cell right ({@link mcb.build.Judge.Result#passStrict})
 * @param toolWork    whether farmland and dirt paths are made with a hoe or shovel from placed dirt (MCB_TOOLWORK) instead
 *                    of placed from their items
 * @param grassDirt   whether dirt will do for grass under a block that turns it to dirt anyway (MCB_GRASSDIRT)
 * @param builder     sets the planner's own switches, before anything is broken or placed (bot thread)
 */
public record BuildSetup(int tempLeast, boolean scaffolding, boolean autoFill, int clearPasses, boolean strict, boolean toolWork, boolean grassDirt, Consumer<Builder> builder) {
    public static final BuildSetup PLAYER = new BuildSetup(32, true, true, 1, false, false, false, b -> { });
}
