package net.coderbot.iris.debug;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexAttribute;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.coderbot.iris.Iris;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.debug.flight.GlFlightRecording;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;

import java.util.Collection;
import java.util.Objects;
import com.gtnewhorizons.angelica.glsm.debug.RenderStageDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics.MainFramebuffer;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics.TargetPair;
import java.util.Map;
import java.util.HashMap;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics.Target;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics.Targets;

public final class IrisGlDebug {
    private static volatile RenderStageDiagnostics timings;
    private static volatile RenderStateDiagnostics state;
    private static volatile RenderPixelDiagnostics pixels;

    private IrisGlDebug() {
    }

    public static boolean isEnabled() {
        return IrisDebugOptions.enableActiniumGlDebug();
    }

    public static boolean isCloudControlDebugEnabled() {
        return IrisDebugOptions.enableCloudControlDebug();
    }

    public static void logDebugInfo(String message, Object... params) {
        if (state != null) state.logDebugInfo(message, params);
    }

    public static boolean shouldLogGlsmEvent() {
        return shouldCaptureGlState();
    }

    public static boolean shouldLogTextureUnitEvents() {
        return IrisDebugOptions.enableTextureUnitDebug();
    }

    public static boolean shouldLogPortalRenderEvents() {
        return IrisDebugOptions.enablePortalRenderDebug();
    }

    public static synchronized void installPixelDiagnostics(RenderPixelDiagnostics receiver) {
        if (pixels != null) throw new IllegalStateException("Render pixel diagnostics already installed");
        pixels = Objects.requireNonNull(receiver);
    }

    private static Targets pixelTargets(RenderTargets targets) {
        if (targets == null) return null;
        Map<Integer, Target> colors = new HashMap<>();
        for (int index = 0; index < targets.getRenderTargetCount(); index++) {
            RenderTarget target = targets.get(index);
            if (target != null) colors.put(index, new Target(target.getMainTexture(), target.getAltTexture(), target.getWidth(), target.getHeight()));
        }
        return new Targets(targets.getRenderTargetCount(), colors, targets.getDepthTexture(),
            targets.getDepthTextureNoTranslucents().getTextureId(), DHCompat.isDistantHorizonsLoaded(), DHCompat.hasRenderingEnabled());
    }

    public static synchronized void installStateDiagnostics(RenderStateDiagnostics receiver) {
        if (state != null) throw new IllegalStateException("Render state diagnostics already installed");
        state = Objects.requireNonNull(receiver);
    }

    public static MainFramebuffer mainFramebufferSnapshot() {
        Minecraft client = Minecraft.getMinecraft();
        Framebuffer main = client.getFramebuffer();
        return new MainFramebuffer(main == null ? -1 : main.framebufferObject,
            main == null ? -1 : main.framebufferTexture, main == null ? -1 : main.framebufferWidth,
            main == null ? -1 : main.framebufferHeight, client.displayWidth, client.displayHeight);
    }

    public static synchronized void installTimings(RenderStageDiagnostics receiver) {
        if (timings != null) throw new IllegalStateException("Render stage diagnostics already installed");
        timings = Objects.requireNonNull(receiver);
    }

    public static long beginWorldPassTiming(int pass) {
        return timings == null ? 0 : timings.beginWorld(pass);
    }

    public static void recordWorldPassStage(String stage) {
        if (timings != null) timings.nextWorldStage(stage);
    }

    public static void finishWorldPassTiming(long scope) {
        if (scope != 0) timings.endWorld(scope);
    }

    public static long beginRenderGlobalStageTiming() {
        return shouldCapturePerfTiming() ? System.nanoTime() : 0;
    }

    public static void recordRenderGlobalStageTiming(String stage, int pass, long startNanos) {
        if (timings != null) timings.renderGlobal(stage, pass, startNanos);
    }

    public static void recordRenderGlobalCounterTiming(String stage, int pass, long nanos,
                                                       int checked, int visible, int rendered, int outlined, int multipass) {
        if (timings != null) timings.entities(stage, pass, nanos, checked, visible, rendered, outlined, multipass);
    }

    public static void recordTerrainRendererTiming(String pass, long total, long fill, long tessellation,
                                                   long uniforms, long draw, int regions, int batches, int commands) {
        if (timings != null) timings.terrain(pass, total, fill, tessellation, uniforms, draw, regions, batches, commands);
    }

    public static void pollTimings(boolean force) {
        if (timings != null) timings.poll(force);
    }

    public static void checkDrawError(String stage, String source, int drawMode, int vertexFlags, int stride, int vertexCount, String format, int vao, int vbo) {
        if (state != null) state.checkDrawError(stage, source, drawMode, vertexFlags, stride, vertexCount, format, vao, vbo);
    }

    public static boolean shouldCaptureGlState() {
        if (!isEnabled() || !Iris.isWorldReadyForShaderpackLoad()) {
            return false;
        }

        return true;
    }

    public static boolean shouldCapturePerfTiming() {
        return timings != null && timings.isEnabled();
    }

    public static boolean shouldCaptureGpuPerfTiming() {
        return isGpuPerfDebugEnabled();
    }

    public static boolean shouldCheckPreRenderGlErrors() {
        return IrisDebugOptions.enableFrameGlErrorCheck();
    }

    public static boolean shouldCheckPostRenderGlErrors() {
        return IrisDebugOptions.enablePostRenderGlErrorCheck();
    }

    private static boolean isGpuPerfDebugEnabled() {
        return IrisDebugOptions.enableActiniumGpuPerfDebug();
    }

    public static void logSamplerInitialization(int program, String mode, String name, int location, int assignedUnit) {
        if (state != null) state.logSamplerInitialization(program, mode, name, location, assignedUnit);
    }

    public static void logSamplerIntercept(int program, String mode, int requestedUnit, boolean override, String... names) {
        if (state != null) state.logSamplerIntercept(program, mode, requestedUnit, override, names);
    }

    public static void logPipelineInputs(String stage, String phase, String availability, boolean shadow, boolean mainBound, boolean fullscreen, boolean postChain) {
        if (state != null) state.logPipelineInputs(stage, phase, availability, shadow, mainBound, fullscreen, postChain);
    }

    public static void logProgramSamplerState(String stage, int program, String availability, String phase) {
        if (state != null) state.logProgramSamplerState(stage, program, availability, phase);
    }

    public static void markStage(String stage) {
        if (state != null) state.markStage(stage);
        GlFlightRecording.markStage(stage);
        if (GlFlightRecording.isEnabled()
            && (stage.endsWith(":end") || stage.endsWith(":done") || stage.endsWith(":return"))) {
            GLStateManager.gpuCheckpoint(GpuCommandType.PASS_END);
        }
    }

    public static void beginFramebufferSamplePhase(String phase) {
        if (pixels != null) pixels.beginFramebufferSamplePhase(phase);
    }

    public static void endFramebufferSamplePhase() {
        if (pixels != null) pixels.endFramebufferSamplePhase();
    }

    public static String replaceFramebufferSamplePhase(String phase) {
        return pixels == null ? null : pixels.replaceFramebufferSamplePhase(phase);
    }

    public static void restoreFramebufferSamplePhase(String phase) {
        if (pixels != null) pixels.restoreFramebufferSamplePhase(phase);
    }

    public static void logMinecraftGlError(String message, int error) {
        if (state != null) state.logMinecraftGlError(message, error);
    }

    public static void check(String stage) {
        if (!shouldCaptureGlState()) return;
        markStage(stage);
        if (state != null) state.check(stage);
    }

    public static void logWhiteScreenProbe(String label) {
        if (pixels != null && pixels.isEnabled()) pixels.logWhiteScreenProbe(label);
    }

    public static void logCeleritasProgram(String passName, int program, Collection<GlVertexAttribute> attributes) {
        if (state != null && shouldCaptureGlState()) {
            state.logCeleritasProgram(passName, program, attributes.stream().map(GlVertexAttribute::getName).toList());
        }
    }

    public static void logCeleritasTerrainState(String passName, int program, boolean hasAlphaTestOverride, float expectedAlphaReference) {
        if (state != null) state.logCeleritasTerrainState(passName, program, hasAlphaTestOverride, expectedAlphaReference);
    }

    public static void logTerrainMaterialSample(String source, int blockId, int renderType, int lightValue, int localX, int localY, int localZ, float u, float v) {
        if (state != null) state.logTerrainMaterialSample(source, blockId, renderType, lightValue, localX, localY, localZ, u, v);
    }

    public static boolean shouldLogTerrainMidTex(int blockId) {
        if (!shouldCaptureGlState()) {
            return false;
        }

        return true;
    }

    public static void logTerrainMidTexSample(
        int blockId,
        int localX,
        int localY,
        int localZ,
        float midU,
        float midV,
        float[] vertexUs,
        float[] vertexVs
    ) {
        if (state != null) state.logTerrainMidTexSample(blockId, localX, localY, localZ, midU, midV, vertexUs, vertexVs);
    }

    public static void logShadowPassState(String stage, boolean terrain, boolean translucent, boolean entities, boolean player, boolean blockEntities, int visibleChunks, int renderedEntities, int renderedBlockEntities) {
        if (state != null) state.logShadowPassState(stage, terrain, translucent, entities, player, blockEntities, visibleChunks, renderedEntities, renderedBlockEntities);
    }

    public static void logShadowTerrainLayer(String stage, String passName, int visibleChunks) {
        if (state != null) state.logShadowTerrainLayer(stage, passName, visibleChunks);
    }

    public static void logShadowEntityState(String stage, double cameraX, double cameraY, double cameraZ, double renderPosX, double renderPosY, double renderPosZ, double viewerPosX, double viewerPosY, double viewerPosZ, int entityCount) {
        if (state != null) state.logShadowEntityState(stage, cameraX, cameraY, cameraZ, renderPosX, renderPosY, renderPosZ, viewerPosX, viewerPosY, viewerPosZ, entityCount);
    }

    public static void logShadowEntityDraw(String entityType, double x, double y, double z, float yaw, float partialTicks) {
        if (state != null) state.logShadowEntityDraw(entityType, x, y, z, yaw, partialTicks);
    }

    public static void logEntityCullSample(String reason, String entityType, int pass) {
        if (state != null) state.logEntityCullSample(reason, entityType, pass);
    }

    public static void logEntityLoopSummary(String stage, int pass, int gathered, int rendered, int shadowSkipped, int frustumSkipped, int celeritasSkipped, int blockSkipped, boolean irisEntities, String phase) {
        if (state != null) state.logEntityLoopSummary(stage, pass, gathered, rendered, shadowSkipped, frustumSkipped, celeritasSkipped, blockSkipped, irisEntities, phase);
    }

    public static void logEntityPhase(String entityType, String previousPhase, boolean beganEntityPhase, String uniformModelView, String uniformProjection) {
        if (state != null) state.logEntityPhase(entityType, previousPhase, beganEntityPhase, uniformModelView, uniformProjection);
    }

    public static void logEntityRenderCall(String stage, String entityType, String rendererType, String phase, int entityId) {
        if (state != null) state.logEntityRenderCall(stage, entityType, rendererType, phase, entityId);
    }

    public static void logWorldPassState(String stage, String phase, String subject) {
        if (state != null) state.logWorldPassState(stage, phase, subject);
    }

    public static void logActiveTextureBindings(String stage, String phase, String subject) {
        if (state != null) state.logActiveTextureBindings(stage, phase, subject);
    }

    public static void logPipelineSkip(String stage, String phase, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain) {
        if (state != null) state.logPipelineSkip(stage, phase, shadow, mainBound, renderingWorld, fullscreen, postChain);
    }

    public static void logPassBind(String stage, String phase, int previousProgram, int nextProgram) {
        if (state != null) state.logPassBind(stage, phase, previousProgram, nextProgram);
    }

    public static void logPhaseChange(String stage, String previousPhase, String nextPhase, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, String inputs) {
        if (state != null) state.logPhaseChange(stage, previousPhase, nextPhase, shadow, mainBound, renderingWorld, fullscreen, postChain, inputs);
    }

    public static void logProgramOverrideDecision(String stage, String phase, int oldProgram, int newProgram, int activePassProgram, boolean shouldOverrideShaders, boolean renderingLevel, boolean ownedProgram, boolean unlockedDepthColor, boolean invokedOverride) {
        if (state != null) state.logProgramOverrideDecision(stage, phase, oldProgram, newProgram, activePassProgram, shouldOverrideShaders, renderingLevel, ownedProgram, unlockedDepthColor, invokedOverride);
    }

    public static void logModProgramOverride(String stage, String phase, String inputs, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, int previousProgram, int activePassProgram) {
        if (state != null) state.logModProgramOverride(stage, phase, inputs, shadow, mainBound, renderingWorld, fullscreen, postChain, previousProgram, activePassProgram);
    }

    public static void logCurrentFramebufferAttachments(String stage, String phase, int maxAttachments) {
        if (state != null) state.logCurrentFramebufferAttachments(stage, phase, maxAttachments);
    }

    public static void logPipelineMatch(String stage, String phase, String condition, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, int program) {
        if (state != null) state.logPipelineMatch(stage, phase, condition, shadow, mainBound, renderingWorld, fullscreen, postChain, program);
    }

    public static void logFullscreenProgram(String stageName, String sourceName, int program, int[] drawBuffers) {
        if (state != null) state.logFullscreenProgram(stageName, sourceName, program, drawBuffers);
    }

    public static void logFullscreenPassState(String stageName, String sourceName, int program, int[] drawBuffers,
                                               IntSet readsFromAlt, RenderTargets renderTargets) {
        if (state == null || !shouldCaptureGlState()) return;
        RenderTarget history = renderTargets.getRenderTargetCount() > 3 ? renderTargets.get(3) : null;
        TargetPair pair = history == null ? null : new TargetPair(history.getMainTexture(), history.getAltTexture());
        state.logFullscreenPassState(stageName, sourceName, program, drawBuffers, readsFromAlt, pair,
            DHCompat.isDistantHorizonsLoaded(), DHCompat.hasRenderingEnabled());
    }

    public static void logFullscreenSamplerSamples(String stageName, String sourceName, int program) {
        if (pixels != null && pixels.isEnabled()) pixels.logFullscreenSamplerSamples(stageName, sourceName, program, DHCompat.isDistantHorizonsLoaded(), DHCompat.hasRenderingEnabled());
    }

    public static void logCurrentFramebufferSamples(String label, int localColorAttachments) {
        if (pixels != null && pixels.isEnabled()) pixels.logCurrentFramebufferSamples(label, localColorAttachments);
    }

    public static void logCompositeChainPixels(String stage, String subject, RenderTargets renderTargets) {
        if (pixels != null && pixels.isCloudEnabled()) pixels.logCompositeChainPixels(stage, subject, pixelTargets(renderTargets));
    }

    public static void logCompositeDepthPixels(String stage, String subject, RenderTargets renderTargets, int dhDepthTex, int dhDepthTex1) {
        if (pixels != null && pixels.isCloudEnabled()) pixels.logCompositeDepthPixels(stage, subject, pixelTargets(renderTargets), dhDepthTex, dhDepthTex1);
    }

    public static void logCloudTerrainChainPixels(
        String stage,
        String subject,
        RenderTargets renderTargets,
        int dhDepthTex,
        int dhDepthTex1
    ) {
        if (pixels != null && pixels.isEnabled()) pixels.logCloudTerrainChainPixels(stage, subject, pixelTargets(renderTargets), dhDepthTex, dhDepthTex1);
    }

    public static void logCloudControlPixels(String stage, String subject, RenderTargets renderTargets) {
        if (pixels != null && pixels.isCloudEnabled()) pixels.logCloudControlPixels(stage, subject, pixelTargets(renderTargets));
    }

    public static void logFramebufferOutputState(
        String label,
        int framebufferTexture,
        int framebufferWidth,
        int framebufferHeight,
        int framebufferTextureWidth,
        int framebufferTextureHeight,
        int outputWidth,
        int outputHeight,
        boolean disableBlend
    ) {
        if (pixels != null && pixels.isEnabled()) pixels.logFramebufferOutputState(label, framebufferTexture, framebufferWidth, framebufferHeight, framebufferTextureWidth, framebufferTextureHeight, outputWidth, outputHeight, disableBlend);
    }

}
