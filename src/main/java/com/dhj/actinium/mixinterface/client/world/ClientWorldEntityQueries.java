package com.dhj.actinium.mixinterface.client.world;

import com.google.common.base.Predicate;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;

import java.util.List;

/** Exposes the client world's specialized living push query without changing World queries. */
public interface ClientWorldEntityQueries {
    /** Returns an independent mutable player snapshot using the supplied original team predicate. */
    List<Entity> actinium$queryPushEntities(Entity excluded, AxisAlignedBB bounds,
                                           Predicate<? super Entity> predicate);
}
