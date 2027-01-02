package com.dhj.actinium.render.terrain;

import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Render-thread registrations follow world attachments, including secondary cameras. */
public final class TerrainReload implements TerrainScope {
    static final TerrainReload INSTANCE = new TerrainReload();
    private final List<Binding> attached = new ArrayList<>();
    private boolean reloading;
    private boolean resuming;

    TerrainReload() {}

    /** A listener may install the first factory and attach a camera during the same reload. */
    public static @Nullable TerrainScope suspendSubscribed() {
        // With no pack modules a nested model bake has no separate pack frame.
        return INSTANCE.reloading ? null : INSTANCE.begin();
    }

    /** A renderer created by a reload listener must retire its new manager inside its current GL boundary. */
    Binding attach(Runnable suspend, Runnable resume) {
        var binding = new Binding(suspend, resume);
        this.attached.add(binding);
        return binding;
    }

    /** A callback can detach another renderer or attach a new one while we visit the original set. */
    TerrainScope begin() {
        if (this.reloading || this.resuming) {
            throw new IllegalStateException("Nested terrain resource reload");
        }
        this.reloading = true;
        if (this.attached.isEmpty()) return this;

        try {
            for (var binding : List.copyOf(this.attached)) {
                if (!binding.live || binding.suspended) continue;
                binding.suspended = true;
                binding.suspend.run();
            }
        } catch (RuntimeException | Error failure) {
            try {
                this.close();
            } catch (RuntimeException | Error cleanup) {
                if (failure != cleanup) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        return this;
    }

    /** Restore every surviving attachment, including ones created during model baking. */
    @Override
    public void close() {
        this.reloading = false;
        if (this.attached.isEmpty()) return;

        this.resuming = true;
        Throwable failure = null;
        try {
            for (var binding : List.copyOf(this.attached)) {
                if (!binding.live || !binding.suspended) continue;
                binding.suspended = false;
                try {
                    binding.resume.run();
                } catch (RuntimeException | Error problem) {
                    if (failure == null) failure = problem;
                    else if (failure != problem) failure.addSuppressed(problem);
                }
            }
        } finally {
            this.resuming = false;
        }
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
    }

    /** A replacement world gets a distinct binding even when it reuses the same renderer. */
    final class Binding implements TerrainScope {
        private final Runnable suspend;
        private final Runnable resume;
        private boolean live = true;
        private boolean suspended = reloading;

        private Binding(Runnable suspend, Runnable resume) {
            this.suspend = suspend;
            this.resume = resume;
        }

        boolean suspended() {
            return this.suspended;
        }

        @Override
        public void close() {
            this.live = false;
            attached.remove(this);
        }
    }
}
