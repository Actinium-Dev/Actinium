package com.gtnewhorizons.angelica.rendering.particles;

import com.dhj.actinium.config.ActiniumRuntimeOptions;
import com.dhj.actinium.mixinterface.features.iris.ParticleVertexRange;
import com.dhj.actinium.render.VanillaBufferBuilderRenderer;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizons.angelica.api.particles.ParticleRendering;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleQuadMesh;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.states.ViewportState;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;
import com.gtnewhorizons.angelica.rendering.RenderFailures;
import com.gtnewhorizons.angelica.rendering.tesr.InstanceRing;
import com.gtnewhorizons.angelica.rendering.tesr.MeshBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.TesrInstancingPipeline;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;

/**
 * Turns a particle run into instanced quad draws.
 *
 * Custom renderers keep their buffer until every quad of the unsubmitted range has decoded.
 */
public final class ParticleInstancer {

    private static final int STRIDE = ParticleInstancedAttribs.STRIDE;
    private static final int INITIAL_BYTES = 256 * STRIDE;
    private static final int DRAW_VERTEX_FLAGS = ParticleQuadMesh.VERTEX_FLAGS | VertexFlags.COLOR_BIT | VertexFlags.BRIGHTNESS_BIT;

    private static final Matrix4f LAYER_MODELVIEW = new Matrix4f();
    private static final Matrix4f CUSTOM_MODELVIEW = new Matrix4f();
    private static final ParticleTarget LAYER_TARGET = new ParticleTarget();
    private static final ParticleTarget CUSTOM_TARGET = new ParticleTarget();
    private static final ParticleParams SCRATCH = new ParticleParams();
    private static final ParticleRenderState STATE = new ParticleRenderState();
    private static final ObjectArrayList<Group> GROUP_POOL = new ObjectArrayList<>();
    private static ByteBuffer instances;
    private static int groupCount;
    private static int restoreDepth = -1;

    private static final class Group {
        final ParticleRenderState state = new ParticleRenderState();
        int start;
        boolean translucent;
    }

    private static boolean layerActive;
    private static TesrInstancingPipeline deferred;
    private static BufferBuilder immediateReplay;

    /** Rotation of the current run, in the order {@link ParticleQuadMesh} expects. */
    private static float rotX;
    private static float rotXZ;
    private static float rotZ;
    private static float rotYZ;
    private static float rotXY;

    private static long direct;
    private static long captured;
    private static long spilled;
    private static long undecodable;
    private static long draws;

    private ParticleInstancer() {}

    public static long getDirect() {
        return direct;
    }

    public static long getCaptured() {
        return captured;
    }

    public static long getSpilled() {
        return spilled;
    }

    public static long getUndecodable() {
        return undecodable;
    }

    public static long getDraws() {
        return draws;
    }

    /**
     * Opens the layer of one {@code renderParticles} run. Nothing is collected when the host option
     * that owns the batch is off or when no fixed function program can be generated.
     */
    public static void beginLayer() {
        layerActive = false;
        if (!ActiniumRuntimeOptions.useDeferredParticleBatching() || !ShaderManager.getInstance().isEnabled()) return;
        final DeferredWorldRenderingPipeline pipeline = pipeline();
        if (pipeline == null || pipeline.supportsInstancing(Instancing.PARTICLE)) {
            beginLayer(pipeline);
        }
    }

    static void beginLayer(TesrInstancingPipeline pipeline) {
        layerActive = true;
        if (instances != null) instances.clear();
        groupCount = 0;
        rotX = 0.0f;
        rotXZ = 0.0f;
        rotZ = 0.0f;
        rotYZ = 0.0f;
        rotXY = 0.0f;
        deferred = pipeline;
        LAYER_MODELVIEW.set(GLSMMatrices.getModelViewMatrix());
        LAYER_TARGET.save();
    }

    /** Returns false only when the caller should draw with the original arguments. */
    public static boolean renderParticle(Particle particle, BufferBuilder runBuffer, Entity entity, float partialTicks,
        float rotationX, float rotationXZ, float rotationZ, float rotationYZ, float rotationXY) {
        final float scale = ParticleRendering.renderScale(particle);
        if (scale == 0) return true;
        if (!layerActive || ParticleDrawBoundary.isWatching()) {
            if (!ParticleDrawBoundary.isWatching()) ParticleRunSplitter.bindRunParticleIds(runBuffer, particle);
            if (scale == 1) return false;
            particle.renderParticle(runBuffer, entity, partialTicks, rotationX * scale, rotationXZ * scale,
                rotationZ * scale, rotationYZ * scale, rotationXY * scale);
            return true;
        }

        // A later instance must not pass an earlier vertex waiting for the shared draw.
        final boolean eligible = runBuffer.getVertexCount() == 0
            && runBuffer.getDrawMode() == GL11.GL_QUADS
            && runBuffer.getVertexFormat() == DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP
            && GLSMTextures.getActiveTextureUnit() == 0
            && (deferred != null || GLSMPrograms.getActiveProgram() == 0)
            && layerMatches();
        final ParticleDescriptor descriptor = eligible
            ? ParticleDescriptorRegistry.forParticle(particle) : ParticleDescriptorRegistry.CAPTURE;
        final int ids = ParticleIds.of(particle);
        if (descriptor == ParticleDescriptorRegistry.CAPTURE && ParticleIds.programReadsMaterial()) {
            ParticleRunSplitter.bindRunParticleIds(runBuffer, ids);
        }
        SCRATCH.packedIds = ids;
        rotX = rotationX;
        rotXZ = rotationXZ;
        rotZ = rotationZ;
        rotYZ = rotationYZ;
        rotXY = rotationXY;

        if (descriptor != ParticleDescriptorRegistry.CAPTURE) {
            STATE.sample();
            SCRATCH.brightness = particle.getBrightnessForRender(partialTicks);
            if (!descriptor.describe(particle, partialTicks, SCRATCH, STATE)) return true;

            SCRATCH.half *= scale;
            startGroup(STATE, currentTranslucent());
            emit();
            direct++;
            return true;
        }

        final TesrInstancingPipeline activePipeline = deferred;
        final boolean wasDeferring = DeferredDrawBatcher.isActive();
        boolean submitted;
        ParticleDrawBoundary.watch(runBuffer);
        try {
            // Decode against the original camera axes so the instance keeps the scaled half extent.
            particle.renderParticle(runBuffer, entity, partialTicks, rotationX * scale, rotationXZ * scale,
                rotationZ * scale, rotationYZ * scale, rotationXY * scale);
        } finally {
            submitted = ParticleDrawBoundary.endWatch();
            if (submitted) {
                beginLayer(activePipeline);
                if (wasDeferring) DeferredDrawBatcher.enter();
            }
        }
        if (submitted || !eligible) return true;

        final int added = runBuffer.getVertexCount();
        if (added == 0) return true;
        if (added % ParticleQuadMesh.VERTEX_COUNT != 0) {
            spilled++;
            return true;
        }
        if (!(runBuffer instanceof ParticleVertexRange range) || !range.actinium$canRewindParticleVertices()
            || GLSMTextures.getActiveTextureUnit() != 0 || (deferred == null && GLSMPrograms.getActiveProgram() != 0)
            || !layerMatches()
            || !captureQuads(runBuffer.getByteBuffer(), added)) {
            undecodable++;
            return true;
        }

        range.actinium$rewindParticleVertices(0);
        captured += added / ParticleQuadMesh.VERTEX_COUNT;
        return true;
    }

    /** Roll back the entire renderer if any face requires the original vertex stream. */
    private static boolean captureQuads(ByteBuffer vertices, int count) {
        final int start = instances == null ? 0 : instances.position();
        final int previousGroups = groupCount;
        for (int first = 0; first < count; first += ParticleQuadMesh.VERTEX_COUNT) {
            if (!ParticleQuadDecoder.decode(vertices, first, rotX, rotXZ, rotZ, rotYZ, rotXY, SCRATCH)) {
                if (first != 0) {
                    instances.position(start);
                    groupCount = previousGroups;
                }
                return false;
            }
            if (first == 0) {
                STATE.sample();
                startGroup(STATE, currentTranslucent());
            }
            emit();
        }
        return true;
    }

    private static boolean layerMatches() {
        return LAYER_TARGET.matches() && LAYER_MODELVIEW.equals(GLSMMatrices.getModelViewMatrix());
    }

    static void beforeCustomDraw() {
        DeferredDrawBatcher.exitAndFlush();
        endLayer(true);
    }

    /** Submits each group under its own material, including passes without an instanced variant. */
    public static void endLayer() {
        endLayer(false);
    }

    private static void endLayer(boolean beforeCustomDraw) {
        if (!layerActive) return;

        // Independent buffers were submitted before the still-open shared draw.
        DeferredDrawBatcher.flush();
        if (groupCount == 0 || (!beforeCustomDraw && layerMatches())) {
            submitLayer();
            return;
        }

        final int vao = GLStateManager.getBoundVAO();
        final int vbo = GLStateManager.getBoundVBO();
        CUSTOM_TARGET.save();
        CUSTOM_MODELVIEW.set(GLSMMatrices.getModelViewMatrix());
        try {
            LAYER_TARGET.apply();
            if (!LAYER_MODELVIEW.equals(CUSTOM_MODELVIEW)) GLSMMatrices.setModelViewMatrix(LAYER_MODELVIEW);
            submitLayer();
        } finally {
            CUSTOM_TARGET.apply();
            if (!CUSTOM_MODELVIEW.equals(GLSMMatrices.getModelViewMatrix())) {
                GLSMMatrices.setModelViewMatrix(CUSTOM_MODELVIEW);
            }
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        }
    }

    private static void submitLayer() {
        layerActive = false;
        Throwable failure = null;
        try {
            if (groupCount > 0) {
                restoreDepth = GLSMAttribStack.pushState(StateSet.BATCH);
                final int end = instances.position();
                for (int i = 0; i < groupCount; i++) {
                    final Group group = GROUP_POOL.get(i);
                    final int limit = i + 1 < groupCount ? GROUP_POOL.get(i + 1).start : end;
                    instances.limit(limit).position(group.start);
                    flush(group, instances);
                }
            }
        } catch (Throwable t) {
            failure = t;
        } finally {
            if (restoreDepth >= 0) {
                try {
                    GLSMAttribStack.popStateTo(restoreDepth);
                } catch (Throwable t) {
                    failure = RenderFailures.suppress(failure, t);
                } finally {
                    restoreDepth = -1;
                }
                if (deferred != null) {
                    try {
                        GbufferPrograms.setTranslucencyDeclaration(ParticleRunSplitter.currentRunTranslucent());
                    } catch (Throwable t) {
                        failure = RenderFailures.suppress(failure, t);
                    }
                }
            }
            if (instances != null) instances.clear();
            groupCount = 0;
            deferred = null;
        }
        RenderFailures.rethrowWrapped(failure);
    }

    /** Abandons an interrupted run without submitting its partial geometry. */
    public static void discardLayer() {
        layerActive = false;
        deferred = null;
        groupCount = 0;
    }

    /** Drops every cached group and the quad mesh on world unload or a shader pack change. */
    public static void clear() {
        discardLayer();
        immediateReplay = null;
        instances = null;
        GROUP_POOL.clear();
        ParticleQuadMesh.delete();
        ParticleDescriptorRegistry.clearCache();
    }

    private static boolean currentTranslucent() {
        return deferred != null && ParticleRunSplitter.currentRunTranslucent();
    }

    private static void emit() {
        instances = MeshBuffer.ensureCapacity(instances, STRIDE, true);
        ParticleInstancedAttribs.writeInstance(memAddress0(instances) + instances.position(),
            SCRATCH.centerX, SCRATCH.centerY, SCRATCH.centerZ, SCRATCH.half,
            SCRATCH.u0, SCRATCH.v0, SCRATCH.u1, SCRATCH.v1,
            SCRATCH.colorABGR, SCRATCH.brightness, SCRATCH.packedIds);
        instances.position(instances.position() + STRIDE);
    }

    private static void startGroup(ParticleRenderState state, boolean translucent) {
        if (groupCount > 0) {
            final Group group = GROUP_POOL.get(groupCount - 1);
            if (group.translucent == translucent && group.state.matches(state)) return;
        }
        if (groupCount == GROUP_POOL.size()) GROUP_POOL.add(new Group());
        final Group group = GROUP_POOL.get(groupCount++);
        group.state.set(state);
        group.translucent = translucent;
        if (instances == null) instances = MeshBuffer.ensureCapacity(null, INITIAL_BYTES, true);
        group.start = instances.position();
    }

    private static DeferredWorldRenderingPipeline pipeline() {
        if (!Iris.enabled) return null;
        return Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline ? pipeline : null;
    }

    private static InstanceRing ring() {
        return TesrBatchRenderer.INSTANCE.instanceRing();
    }

    private static void flush(Group group, ByteBuffer list) {
        final int count = list.remaining() / STRIDE;
        group.state.apply();

        if (deferred != null) {
            GbufferPrograms.setTranslucencyDeclaration(group.translucent);
            deferred.rebindCurrentPass();
            if (!deferred.hasInstancedVariant(Instancing.PARTICLE)) {
                replayGroup(group.state, list);
                return;
            }
        }

        final long base = ring().upload(list, STRIDE);

        if (deferred != null) {
            final TesrInstancingPipeline pipeline = deferred;
            final boolean savedMaterial = ParticleIds.push();
            Throwable failure = null;
            try {
                pipeline.bindInstancedVariant(Instancing.PARTICLE);
                issueDraw(base, count, false);
            } catch (Throwable drawFailure) {
                failure = drawFailure;
            } finally {
                try {
                    try {
                        pipeline.rebindCurrentPass();
                    } finally {
                        ParticleIds.pop(savedMaterial);
                    }
                } catch (Throwable cleanup) {
                    failure = RenderFailures.suppress(failure, cleanup);
                }
            }
            RenderFailures.rethrowWrapped(failure);
        } else {
            issueDraw(base, count, true);
        }
    }

    private static final class ParticleTarget {
        private final ViewportState viewport = new ViewportState();
        private int readFramebuffer, drawFramebuffer, program;

        void save() {
            readFramebuffer = GLSMFramebuffer.getReadFramebuffer();
            drawFramebuffer = GLSMFramebuffer.getDrawFramebuffer();
            program = GLSMPrograms.getActiveProgram();
            viewport.set(GLSMRasterizer.getViewportState());
        }

        boolean matches() {
            final ViewportState current = GLSMRasterizer.getViewportState();
            return drawFramebuffer == GLSMFramebuffer.getDrawFramebuffer()
                && readFramebuffer == GLSMFramebuffer.getReadFramebuffer() && program == GLSMPrograms.getActiveProgram()
                && viewport.x == current.x && viewport.y == current.y
                && viewport.width == current.width && viewport.height == current.height;
        }

        void apply() {
            if (drawFramebuffer != GLSMFramebuffer.getDrawFramebuffer()) GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            if (readFramebuffer != GLSMFramebuffer.getReadFramebuffer()) GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            GLSMRasterizer.glViewport(viewport.x, viewport.y, viewport.width, viewport.height);
            if (program != GLSMPrograms.getActiveProgram()) GLSMPrograms.glUseProgram(program);
        }
    }

    private static void issueDraw(long base, int count, boolean ffp) {
        ParticleQuadMesh.update(rotX, rotXZ, rotZ, rotYZ, rotXY);
        final ImmediateExtendedAttribHandler extensionHandler = GLSMHooks.immediateExtendedHandler;
        if (extensionHandler != null && extensionHandler.wantsExtended()) {
            FfpExtendedAttribs.setNeutralCurrentValues();
        }
        GLSMVertexInput.glBindVertexArray(ParticleQuadMesh.vao());
        GLStateManager.ctx().vaos.setVertexFlags(DRAW_VERTEX_FLAGS);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, ring().bufferId());
        ParticleInstancedAttribs.pointInstanceAttribs(base);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        try {
            if (ffp) GLSMPrograms.setFfpInstancing(Instancing.PARTICLE);
            GLSMDraws.glDrawArraysInstanced(GL11.GL_QUADS, 0, ParticleQuadMesh.VERTEX_COUNT, count);
            draws++;
        } finally {
            GLSMPrograms.setFfpInstancing(Instancing.NONE);
            GLSMVertexInput.glBindVertexArray(0);
        }
    }

    private static void replayGroup(ParticleRenderState state, ByteBuffer list) {
        if (immediateReplay == null) immediateReplay = new BufferBuilder(256);
        final boolean readsMaterial = ParticleIds.programReadsMaterial();
        final boolean savedMaterial = readsMaterial && ParticleIds.push();
        try {
            while (list.hasRemaining()) {
                final int start = list.position();
                int end = list.limit();
                if (readsMaterial) {
                    final int ids = list.getInt(start + ParticleInstancedAttribs.OFFSET_IDS);
                    end = start + STRIDE;
                    while (end < list.limit() && list.getInt(end + ParticleInstancedAttribs.OFFSET_IDS) == ids) {
                        end += STRIDE;
                    }
                    ParticleIds.bind(ids);
                }
                immediateReplay.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
                replayGroupAsVertices(state, list, (end - start) / STRIDE, immediateReplay, rotX, rotXZ, rotZ, rotYZ, rotXY);
                immediateReplay.finishDrawing();
                VanillaBufferBuilderRenderer.draw(immediateReplay, "ParticleReplay");
                list.position(end);
            }
        } finally {
            ParticleIds.pop(savedMaterial);
        }
    }

    /** Rebuilds ordinary billboard vertices for a shader pass without a particle instance variant. */
    static void replayGroupAsVertices(ParticleRenderState state, ByteBuffer list, int count, BufferBuilder run,
                                      float rotX, float rotXZ, float rotZ, float rotYZ, float rotXY) {
        state.apply();
        for (int i = 0; i < count; i++) {
            final int base = list.position() + i * STRIDE;
            final float cx = list.getFloat(base);
            final float cy = list.getFloat(base + 4);
            final float cz = list.getFloat(base + 8);
            final float half = list.getFloat(base + 12);
            final float u0 = list.getFloat(base + ParticleInstancedAttribs.OFFSET_UV);
            final float v0 = list.getFloat(base + ParticleInstancedAttribs.OFFSET_UV + 4);
            final float u1 = list.getFloat(base + ParticleInstancedAttribs.OFFSET_UV + 8);
            final float v1 = list.getFloat(base + ParticleInstancedAttribs.OFFSET_UV + 12);
            final int color = list.getInt(base + ParticleInstancedAttribs.OFFSET_COLOR);
            final int light = ((int) list.getFloat(base + ParticleInstancedAttribs.OFFSET_LIGHTMAP) & 0xFFFF)
                | ((int) list.getFloat(base + ParticleInstancedAttribs.OFFSET_LIGHTMAP + 4) << 16);

            for (int corner = 0; corner < ParticleQuadMesh.VERTEX_COUNT; corner++) {
                final float a = ParticleQuadMesh.cornerA(corner);
                final float b = ParticleQuadMesh.cornerB(corner);
                final float ah = a * half;
                final float bh = b * half;
                run.pos(cx + ParticleQuadMesh.offsetX(ah, bh, rotX, rotYZ),
                        cy + ParticleQuadMesh.offsetY(bh, rotXZ),
                        cz + ParticleQuadMesh.offsetZ(ah, bh, rotZ, rotXY))
                    .tex(a < 0.0f ? u0 : u1, b < 0.0f ? v0 : v1)
                    .color(color & 255, (color >> 8) & 255, (color >> 16) & 255, (color >>> 24) & 255)
                    .lightmap((light >> 16) & 0xFFFF, light & 0xFFFF)
                    .endVertex();
            }
        }
    }
}
