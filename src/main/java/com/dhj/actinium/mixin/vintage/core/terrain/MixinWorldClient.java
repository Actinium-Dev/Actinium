package com.dhj.actinium.mixin.vintage.core.terrain;

import com.dhj.actinium.client.world.ClientEntityQueries;
import com.dhj.actinium.mixinterface.client.world.ClientWorldEntityQueries;
import com.google.common.base.Predicate;
import dhj.embeddedt.embeddium.impl.render.chunk.map.ChunkTracker;
import dhj.embeddedt.embeddium.impl.render.chunk.map.ChunkTrackerHolder;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(WorldClient.class)
public class MixinWorldClient implements ChunkTrackerHolder, ClientWorldEntityQueries {
    private final ChunkTracker celeritas$tracker = new ChunkTracker();
    @Unique
    private final ClientEntityQueries actinium$entityQueries = ClientEntityQueries.create();

    /** Keeps field initializers outside the constructor body identified by Mixin's line-range extractor. */
    public MixinWorldClient() {
    }

    // Custom providers can override both loadChunk and tick without calling their superclass.
    @Inject(method = "tick", at = @At("RETURN"))
    private void actinium$reconcileLoadedColumns(CallbackInfo ci) {
        if (((WorldClient) (Object) this).getChunkProvider() instanceof AccessorChunkProviderClient provider) {
            this.celeritas$tracker.reconcile(provider.celeritas$getLoadedChunks().keySet());
        }
    }

    @Override
    public ChunkTracker sodium$getTracker() {
        return celeritas$tracker;
    }

    @Override
    public List<Entity> actinium$queryPushEntities(Entity excluded, AxisAlignedBB bounds,
                                                   Predicate<? super Entity> predicate) {
        return actinium$entityQueries.query(((WorldClient) (Object) this).getChunkProvider(), excluded, bounds, predicate);
    }
}
