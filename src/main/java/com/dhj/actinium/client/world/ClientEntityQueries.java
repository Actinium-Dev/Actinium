package com.dhj.actinium.client.world;

import com.google.common.base.Predicate;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.chunk.IChunkProvider;

import java.util.List;

/** Collects player candidates for the client world's living-entity push calculation. */
public interface ClientEntityQueries {
    /** Creates reusable predicate state owned by one client world. */
    static ClientEntityQueries create() {
        return new ClientEntityQueriesImpl();
    }

    /** Returns an independent mutable snapshot in the original chunk and section order. */
    List<Entity> query(IChunkProvider chunks, Entity excluded, AxisAlignedBB bounds,
                       Predicate<? super Entity> predicate);
}
