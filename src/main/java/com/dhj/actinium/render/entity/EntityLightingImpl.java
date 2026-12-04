package com.dhj.actinium.render.entity;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;

import java.util.Arrays;
import java.util.function.Supplier;

/** Retains light locations only for the current thread's balanced render scopes. */
final class EntityLightingImpl implements EntityLighting {
    /** Reuses one scope stack for the explicit client render owner. */
    private static final EntityLighting CLIENT = new EntityLightingImpl(EntityLightSourceImpl::new);
    /** Isolates render and server callers without allocating lookup state per entity. */
    private static final ThreadLocal<EntityLighting> THREADS = ThreadLocal.withInitial(
        () -> new EntityLightingImpl(EntityLightSourceImpl::new));

    /** Creates storage only when the nesting stack grows. */
    private final Supplier<EntityLightSource> sourceFactory;
    /** Supplies uncached lookups outside a render invocation. */
    private final State outside;
    /** Keeps parent samples intact across nested entity rendering. */
    private State[] states;
    /** Identifies the currently active state. */
    private int depth;

    EntityLightingImpl(Supplier<EntityLightSource> sourceFactory) {
        this.sourceFactory = sourceFactory;
        this.outside = new State(sourceFactory.get());
        this.states = new State[4];
        for (int i = 0; i < states.length; i++) states[i] = new State(sourceFactory.get());
    }

    static EntityLighting current() {
        return ClientRenderThread.isCurrent() ? CLIENT : THREADS.get();
    }

    @Override
    public int begin(Entity entity) {
        if (depth == states.length) {
            final int previous = states.length;
            states = Arrays.copyOf(states, previous * 2);
            for (int i = previous; i < states.length; i++) states[i] = new State(sourceFactory.get());
        }
        states[depth].entity = entity;
        return depth++;
    }

    @Override
    public int beginRenderer(Entity entity) {
        return depth != 0 && states[depth - 1].entity == entity ? -1 : begin(entity);
    }

    @Override
    public void end(int scope) {
        if (scope < 0) return;
        if (scope != depth - 1) throw new IllegalStateException("Entity lighting scopes ended out of order");
        states[scope].clear();
        depth = scope;
    }

    @Override
    public int packedLight(Entity entity) {
        final State state = select(entity);
        final boolean scoped = state != outside;
        try {
            if (!state.prepareColumn(entity)) return state.source.mergeEntityLight(entity, 0);
            state.prepareHeight(MathHelper.floor(entity.posY + entity.getEyeHeight()));
            if (!state.packedCached) {
                state.packed = state.source.packedLight(state.x, state.y, state.z, scoped);
                state.packedCached = true;
            }
            return state.source.mergeEntityLight(entity, state.packed);
        } finally {
            if (!scoped) state.clear();
        }
    }

    @Override
    public float brightness(Entity entity) {
        final State state = select(entity);
        final boolean scoped = state != outside;
        try {
            if (!state.prepareColumn(entity)) return 0.0F;
            state.prepareHeight(MathHelper.floor(entity.posY + entity.getEyeHeight()));
            final int sky = state.source.skySubtracted();
            if (!state.brightnessCached || sky != state.brightnessSky) {
                state.brightness = state.packedCached && state.source.hasPackedLocation()
                    ? state.source.brightnessFromPackedLocation(state.x, state.y, state.z, sky)
                    : state.source.brightness(state.x, state.y, state.z);
                state.brightnessSky = sky;
                state.brightnessCached = true;
            }
            return state.brightness;
        } finally {
            if (!scoped) state.clear();
        }
    }

    private State select(Entity entity) {
        return depth != 0 && states[depth - 1].entity == entity ? states[depth - 1] : outside;
    }

    private static final class State {
        /** Owns the mutable position and any retained world locations. */
        final EntityLightSource source;
        /** Restricts reuse to the current entity invocation. */
        Entity entity;
        /** Identifies the block sample and the sky subtraction used for the cached float. */
        int x, y, z, packed, brightnessSky;
        /** Retains the float result until the position or sky subtraction changes. */
        float brightness;
        /** Distinguishes unseen values from valid zero light and unloaded columns. */
        boolean columnCached, loaded, heightCached, packedCached, brightnessCached;

        State(EntityLightSource source) {
            this.source = source;
        }

        boolean prepareColumn(Entity entity) {
            final int bx = MathHelper.floor(entity.posX);
            final int bz = MathHelper.floor(entity.posZ);
            if (source.bind(entity) || !columnCached || bx != x || bz != z) {
                x = bx;
                z = bz;
                loaded = source.isColumnLoaded(x, z);
                columnCached = true;
                heightCached = packedCached = brightnessCached = false;
            }
            return loaded;
        }

        void prepareHeight(int by) {
            if (!heightCached || by != y) {
                y = by;
                heightCached = true;
                packedCached = brightnessCached = false;
            }
        }

        void clear() {
            entity = null;
            columnCached = heightCached = packedCached = brightnessCached = false;
            source.clear();
        }
    }
}
