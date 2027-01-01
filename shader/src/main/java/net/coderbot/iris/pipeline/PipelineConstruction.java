package net.coderbot.iris.pipeline;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.gl.program.LinkedProgram;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/** Owners register resources before their enclosing pass or pipeline can be returned. */
public final class PipelineConstruction {
    private final ObjectArrayList<Consumer<Throwable>> releases = new ObjectArrayList<>();

    public void onFailure(Runnable release) {
        onFailure(failure -> release.run());
    }

    public void onFailure(Consumer<Throwable> release) {
        releases.add(release);
    }

    <P extends LinkedProgram> P own(P program) {
        onFailure(program::discard);
        return program;
    }

    public void abort(Throwable failure) {
        for (int i = releases.size() - 1; i >= 0; i--) {
            var action = releases.get(i);
            cleanup(failure, () -> action.accept(failure));
        }
        releases.clear();
    }

    /** During a failed load, finish releasing independent resources and keep the original cause. */
    public static void cleanup(@Nullable Throwable failure, Runnable release) {
        try {
            release.run();
        } catch (RuntimeException | Error cleanup) {
            if (failure == null) throw cleanup;
            if (cleanup != failure) failure.addSuppressed(cleanup);
        }
    }
}
