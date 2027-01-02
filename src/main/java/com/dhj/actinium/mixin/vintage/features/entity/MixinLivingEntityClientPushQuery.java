package com.dhj.actinium.mixin.vintage.features.entity;

import com.dhj.actinium.client.world.ClientPushQuery;
import com.google.common.base.Predicate;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

@Mixin(EntityLivingBase.class)
public abstract class MixinLivingEntityClientPushQuery {
    // RLTweaker replaces the entire query with HookWorld, which owns its collision radius.
    @Redirect(method = "collideWithNearbyEntities", require = 0, expect = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/World;getEntitiesInAABBexcluding(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;Lcom/google/common/base/Predicate;)Ljava/util/List;"))
    private List<Entity> actinium$queryPushCandidates(World world, Entity excluded, AxisAlignedBB bounds,
                                                      Predicate<? super Entity> predicate) {
        return ClientPushQuery.query(world, excluded, bounds, predicate);
    }
}
