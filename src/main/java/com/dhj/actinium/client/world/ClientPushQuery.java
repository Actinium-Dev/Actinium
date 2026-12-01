package com.dhj.actinium.client.world;

import com.dhj.actinium.mixinterface.client.world.ClientWorldEntityQueries;
import com.google.common.base.Predicate;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;

import java.util.List;

/** Routes living push candidates through the world's own query implementation. */
public final class ClientPushQuery {
    private ClientPushQuery() {}

    /** Uses the client-world entry point while logical server worlds keep their normal query. */
    public static List<Entity> query(World world, Entity excluded, AxisAlignedBB bounds,
                                      Predicate<? super Entity> predicate) {
        return world instanceof ClientWorldEntityQueries client
            ? client.actinium$queryPushEntities(excluded, bounds, predicate)
            : world.getEntitiesInAABBexcluding(excluded, bounds, predicate);
    }
}
