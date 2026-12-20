package com.gtnewhorizons.angelica.client.rendering;

import com.dhj.actinium.compat.replaymod.ReplayCapture;
import com.dhj.actinium.config.ActiniumRuntimeOptions;
import com.dhj.actinium.mixinterface.features.iris.ParticleVertexRange;
import com.dhj.actinium.render.VanillaBufferBuilderRenderer;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.tesr.MeshBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import dhj.embeddedt.embeddium.api.shader.buffer.BufferBuilderExtension;
import net.coderbot.iris.Iris;
import net.coderbot.iris.apiimpl.IrisApiV0Impl;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

/** Merges adjacent particle submissions while their original fixed-function state is live. */
public final class DeferredDrawBatcher {
    private static final Runnable FLUSH = DeferredDrawBatcher::draw;
    private static final VertexFormat LIT_PARTICLE = new VertexFormat(DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP)
        .addElement(DefaultVertexFormats.NORMAL_3B).addElement(DefaultVertexFormats.PADDING_1B);
    private static ByteBuffer vertices;
    private static VertexFormat format;
    private static int vertexCount;
    private static boolean active;
    private static boolean flushing;

    private DeferredDrawBatcher() {}

    public static boolean isActive() {
        return active;
    }

    public static boolean hasPendingDraws() {
        return vertexCount != 0;
    }

    /** The caller owns the builder. Only finished draw commands may be delayed. */
    public static void enter() {
        if (active || flushing || ReplayCapture.needsParticleCallbacks()
            || !ActiniumRuntimeOptions.useDeferredParticleBatching() || !ActiniumRuntimeOptions.allowDirectMemoryAccess()
            || !ShaderManager.isEnabled() || (Iris.enabled && IrisApiV0Impl.INSTANCE.isShaderPackInUse())) return;
        active = true;
    }

    /** Retain a stable layout even if the caller reuses and modifies its own VertexFormat. */
    private static VertexFormat particleFormat(VertexFormat layout) {
        if (DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP.equals(layout)) return DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP;
        if (DefaultVertexFormats.POSITION_TEX_COLOR.equals(layout)) return DefaultVertexFormats.POSITION_TEX_COLOR;
        if (DefaultVertexFormats.POSITION_TEX_LMAP_COLOR.equals(layout)) return DefaultVertexFormats.POSITION_TEX_LMAP_COLOR;
        if (DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL.equals(layout)) return DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL;
        return LIT_PARTICLE.equals(layout) ? LIT_PARTICLE : null;
    }

    private static boolean eligible(BufferBuilder buffer) {
        if (buffer.getDrawMode() != GL11.GL_QUADS || (buffer.getVertexCount() & 3) != 0
            || buffer instanceof ParticleVertexRange range && range.actinium$hasQuadMetadata()) return false;
        return GLStateManager.isCachingEnabled() && !GLStateManager.isForeignDraw()
            && !BatchStateGuard.isSuspended() && !DisplayListManager.isRecording()
            && !TessellatorManager.shouldInterceptBufferBuilderDraw() && !ModelPartBatcher.isBatchingActive()
            && GLSMPrograms.getActiveProgram() == 0 && GLStateManager.ctx().ffpInstancing == Instancing.NONE
            && GLSMTextures.getActiveTextureUnit() == 0 && !GLStateManager.getLightingState().isEnabled();
    }

    /** Returns true only after consuming this draw and releasing its builder for the next begin. */
    public static boolean capture(BufferBuilder buffer) {
        if (!active || flushing || !GLStateManager.isMainThread()) return false;
        final VertexFormat layout = particleFormat(buffer.getVertexFormat());
        if (layout == null || !eligible(buffer)) {
            flush();
            return false;
        }
        if (format != layout) flush();
        if (!(buffer instanceof BufferBuilderExtension extension) || extension.actinium$isDrawing()) {
            buffer.finishDrawing();
        }
        final int count = buffer.getVertexCount();
        if (count > 0) {
            final int bytes = Math.multiplyExact(count, layout.getSize());
            vertices = MeshBuffer.ensureCapacity(vertices, bytes, true);
            vertices.put(vertices.position(), buffer.getByteBuffer(), 0, bytes);
            vertices.position(vertices.position() + bytes);
            format = layout;
            vertexCount += count;
            BatchStateGuard.liveDraw = FLUSH;
        }
        buffer.reset();
        return true;
    }

    /** Preserve the caller's vertex bindings even when a draw interrupts a partially prepared VAO. */
    public static void flush() {
        if (hasPendingDraws()) BatchStateGuard.flushLiveDraw();
    }

    private static void draw() {
        BatchStateGuard.liveDraw = null;
        flushing = true;
        try {
            VanillaBufferBuilderRenderer.drawRaw(vertices.flip(), format, vertexCount, GL11.GL_QUADS, "DeferredParticle");
        } finally {
            reset();
            flushing = false;
        }
    }

    private static void reset() {
        if (BatchStateGuard.liveDraw == FLUSH) BatchStateGuard.liveDraw = null;
        if (vertices != null) vertices.clear();
        format = null;
        vertexCount = 0;
    }

    /** Abandons a failed callback's pending geometry. */
    public static void discard() {
        active = false;
        reset();
    }

    public static void exitAndFlush() {
        if (!active) return;
        active = false;
        flush();
    }
}
