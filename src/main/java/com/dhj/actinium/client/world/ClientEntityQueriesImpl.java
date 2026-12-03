package com.dhj.actinium.client.world;

import com.google.common.base.Predicate;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Uses the existing section type index instead of testing every nearby entity. */
final class ClientEntityQueriesImpl implements ClientEntityQueries {
    /** Keeps nested predicate callbacks from overwriting an active query. */
    private QueryState[] states = createStates(4);
    /** Selects the state for the current synchronous client-world query. */
    private int depth;

    @Override
    public List<Entity> query(IChunkProvider chunks, Entity excluded, AxisAlignedBB bounds,
                              Predicate<? super Entity> predicate) {
        final QueryState state = stateAt(depth);
        depth++;
        state.excluded = excluded;
        state.predicate = predicate;
        try {
            final List<Entity> result = new ArrayList<>();
            final int minX = MathHelper.floor((bounds.minX - World.MAX_ENTITY_RADIUS) / 16.0D);
            final int maxX = MathHelper.floor((bounds.maxX + World.MAX_ENTITY_RADIUS) / 16.0D);
            final int minZ = MathHelper.floor((bounds.minZ - World.MAX_ENTITY_RADIUS) / 16.0D);
            final int maxZ = MathHelper.floor((bounds.maxZ + World.MAX_ENTITY_RADIUS) / 16.0D);
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    final Chunk chunk = chunks.getLoadedChunk(x, z);
                    if (chunk != null) {
                        chunk.getEntitiesOfTypeWithinAABB(EntityPlayer.class, bounds, result, state);
                    }
                }
            }
            return result;
        } finally {
            state.excluded = null;
            state.predicate = null;
            depth--;
        }
    }

    private QueryState stateAt(int index) {
        if (index == states.length) {
            final int previous = states.length;
            states = Arrays.copyOf(states, previous * 2);
            for (int i = previous; i < states.length; i++) states[i] = new QueryState();
        }
        return states[index];
    }

    private static QueryState[] createStates(int count) {
        final QueryState[] states = new QueryState[count];
        for (int i = 0; i < count; i++) states[i] = new QueryState();
        return states;
    }

    /** Reuses the caller's exclusion predicate without allocating a wrapper per query. */
    private static final class QueryState implements Predicate<Entity> {
        /** Excludes the caller before invoking its original team predicate. */
        Entity excluded;
        /** Retains the original pushability, player and team rules for this invocation. */
        Predicate<? super Entity> predicate;

        @Override
        public boolean apply(Entity entity) {
            return entity != excluded && predicate.apply(entity);
        }
    }
}
