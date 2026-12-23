package mcbc.tactical;

import mcbc.tactical.jobs.JobRunView;
import mcbc.tactical.model.WorldRef;
import mcbc.tactical.area.AreaSelection;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.Objects;
import java.util.function.Supplier;

/** Exception-safe confirmation boundary shared by pointer and keyboard activation. */
final class TacticalConfirmation {
    record Outcome(JobRunView result, String rejection) {
        static Outcome ignored() {
            return new Outcome(null, null);
        }

        static Outcome rejected(String reason) {
            return new Outcome(null, reason);
        }

        static Outcome queued(JobRunView result) {
            return new Outcome(Objects.requireNonNull(result, "result"), null);
        }

        boolean acted() {
            return result != null || rejection != null;
        }
    }

    private TacticalConfirmation() {
    }

    static boolean isActivationKey(int key) {
        return key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER;
    }

    /**
     * Screens receive key auto-repeat as further presses. Only the first press of an activation key
     * after its release may confirm; holding Enter can never submit twice.
     */
    static final class ActivationLatch {
        private boolean returnHeld;
        private boolean keypadHeld;

        boolean press(int key) {
            if (key == InputConstants.KEY_RETURN) {
                boolean fresh = !returnHeld;
                returnHeld = true;
                return fresh;
            }
            if (key == InputConstants.KEY_NUMPADENTER) {
                boolean fresh = !keypadHeld;
                keypadHeld = true;
                return fresh;
            }
            return false;
        }

        void release(int key) {
            if (key == InputConstants.KEY_RETURN) returnHeld = false;
            if (key == InputConstants.KEY_NUMPADENTER) keypadHeld = false;
        }
    }

    static Outcome trySubmit(
        boolean layoutSupported,
        TacticalJobWorkflow workflow,
        AreaSelection selection,
        Supplier<WorldRef> worldResolver
    ) {
        Objects.requireNonNull(workflow, "workflow");
        Objects.requireNonNull(worldResolver, "worldResolver");
        if (!layoutSupported || !workflow.ready()) return Outcome.ignored();

        try {
            WorldRef world = worldResolver.get();
            if (world == null) {
                return Outcome.rejected("Job not queued: current server/save identity could not be resolved.");
            }
            JobRunView result = workflow.confirm(selection, world);
            return result == null
                ? Outcome.rejected("Job not queued: the area or operation changed before confirmation.")
                : Outcome.queued(result);
        }
        catch (RuntimeException exception) {
            return Outcome.rejected("Job not queued: " + safeMessage(exception));
        }
    }

    private static String safeMessage(RuntimeException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "confirmation failed safely." : message;
    }
}
