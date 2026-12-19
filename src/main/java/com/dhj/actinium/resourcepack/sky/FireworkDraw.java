package com.dhj.actinium.resourcepack.sky;

import com.dhj.actinium.render.particle.ParticleDraw;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleFirework;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.entity.Entity;
import org.lwjgl.opengl.GL11;

/** Applies the pack blend while the particle splitter owns an independent draw. */
public final class FireworkDraw {
    private FireworkDraw() {}

    /** Selects firework particles affected by the active pack blend. */
    public static boolean applies(Particle particle) {
        return ResourcePackSky.hasFireworkBlend()
            && (particle instanceof ParticleFirework.Spark || particle instanceof ParticleFirework.Overlay);
    }

    /** Emits and flushes one particle under its pack's blend state. */
    public static void render(Particle particle, BufferBuilder buffer, int mode, VertexFormat format, Entity viewer, float tick,
                              float x, float z, float yz, float xy, float xz, ParticleDraw draw) {
        GLStateManager.pushState(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT);
        try {
            ResourcePackSky.applyFireworkBlend();
            buffer.begin(mode, format);
            draw.render(particle, buffer, viewer, tick, x, z, yz, xy, xz);
            Tessellator.getInstance().draw();
        } finally {
            GLStateManager.popState();
        }
    }
}
