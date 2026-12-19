package com.dhj.actinium.render.particle;

import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;

/** The terminal draw may be a wrapped call, including a third-party redirect. */
@FunctionalInterface
public interface ParticleDraw {
    /** Only special capture passes need the redirect. Keep the normal path free of varargs and boxing. */
    static ParticleDraw forPass(Operation<Void> original) {
        return ReplayCapture.needsParticleCallbacks() ? original::call : Particle::renderParticle;
    }

    void render(Particle particle, BufferBuilder buffer, Entity viewer, float tick,
                float x, float z, float yz, float xy, float xz);
}
