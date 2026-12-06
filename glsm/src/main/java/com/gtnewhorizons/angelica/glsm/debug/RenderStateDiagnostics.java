package com.gtnewhorizons.angelica.glsm.debug;

import java.util.Collection;
import java.util.Set;

/** Receives copied rendering metadata and performs enabled GL state diagnostics. */
public interface RenderStateDiagnostics {
    /** Checks the live diagnostic setting and world readiness before any GL query. */
    boolean isEnabled();

    /** Captures the game's main framebuffer and display dimensions without retaining game objects. */
    record MainFramebuffer(int framebuffer, int texture, int width, int height, int displayWidth, int displayHeight) {}

    /** Copies the two history textures selected by the fullscreen pass. */
    record TargetPair(int mainTexture, int altTexture) {}

    /** Publishes a host diagnostic message while state capture is enabled. */
    void logDebugInfo(String message, Object... params);

    /** Consumes and reports a draw error with submitted and current buffer state. */
    void checkDrawError(String stage, String source, int drawMode, int vertexFlags, int stride, int vertexCount, String format, int vao, int vbo);

    /** Records each sampler assignment, including repeated initialization. */
    void logSamplerInitialization(int program, String mode, String name, int location, int assignedUnit);

    /** Records sampler remapping decisions and the requested names. */
    void logSamplerIntercept(int program, String mode, int requestedUnit, boolean override, String... names);

    /** Records the input availability used to select a render pipeline. */
    void logPipelineInputs(String stage, String phase, String availability, boolean shadow, boolean mainBound, boolean fullscreen, boolean postChain);

    /** Reads sampler uniforms for the program selected by the host. */
    void logProgramSamplerState(String stage, int program, String availability, String phase);

    /** Remembers the latest stage so later driver errors retain their rendering context. */
    void markStage(String stage);

    /** Reports a supplied game error with the main framebuffer snapshot. */
    void logMinecraftGlError(String message, int error);

    /** Checks the current GL error and reports it with a named checkpoint. */
    void check(String stage);

    /** Reports the locations expected by a terrain program. */
    void logCeleritasProgram(String passName, int program, Collection<String> attributes);

    /** Reads effective terrain samplers, uniforms, and alpha-test state. */
    void logCeleritasTerrainState(String passName, int program, boolean hasAlphaTestOverride, float expectedAlphaReference);

    /** Records a terrain material sample and its local position. */
    void logTerrainMaterialSample(String source, int blockId, int renderType, int lightValue, int localX, int localY, int localZ, float u, float v);

    /** Records the midpoint and all four source UV coordinates. */
    void logTerrainMidTexSample(
        int blockId,
        int localX,
        int localY,
        int localZ,
        float midU,
        float midV,
        float[] vertexUs,
        float[] vertexVs
    );

    /** Records each shadow pass and its workload without time filtering. */
    void logShadowPassState(String stage, boolean terrain, boolean translucent, boolean entities, boolean player, boolean blockEntities, int visibleChunks, int renderedEntities, int renderedBlockEntities);

    /** Records terrain layer submission during shadow rendering. */
    void logShadowTerrainLayer(String stage, String passName, int visibleChunks);

    /** Reports camera and renderer origins used for shadow entities. */
    void logShadowEntityState(String stage, double cameraX, double cameraY, double cameraZ, double renderPosX, double renderPosY, double renderPosZ, double viewerPosX, double viewerPosY, double viewerPosZ, int entityCount);

    /** Records an entity shadow draw and its matrices. */
    void logShadowEntityDraw(String entityType, double x, double y, double z, float yaw, float partialTicks);

    /** Records the reason an entity was excluded from a pass. */
    void logEntityCullSample(String reason, String entityType, int pass);

    /** Reports per-pass entity selection and skip counts. */
    void logEntityLoopSummary(String stage, int pass, int gathered, int rendered, int shadowSkipped, int frustumSkipped, int celeritasSkipped, int blockSkipped, boolean irisEntities, String phase);

    /** Records phase entry and the supplied entity matrix uniforms. */
    void logEntityPhase(String entityType, String previousPhase, boolean beganEntityPhase, String uniformModelView, String uniformProjection);

    /** Records the renderer chosen for a world entity. */
    void logEntityRenderCall(String stage, String entityType, String rendererType, String phase, int entityId);

    /** Reports blend, alpha, depth, and color-mask state for a world stage. */
    void logWorldPassState(String stage, String phase, String subject);

    /** Reads sampler assignments and the first four texture bindings. */
    void logActiveTextureBindings(String stage, String phase, String subject);

    /** Records why the host skipped selecting a shader pipeline. */
    void logPipelineSkip(String stage, String phase, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain);

    /** Relates requested program changes to the current program. */
    void logPassBind(String stage, String phase, int previousProgram, int nextProgram);

    /** Records each phase transition and the host input state. */
    void logPhaseChange(String stage, String previousPhase, String nextPhase, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, String inputs);

    /** Reports the predicates and result of a shader override decision. */
    void logProgramOverrideDecision(String stage, String phase, int oldProgram, int newProgram, int activePassProgram, boolean shouldOverrideShaders, boolean renderingLevel, boolean ownedProgram, boolean unlockedDepthColor, boolean invokedOverride);

    /** Records external program replacement in the current world phase. */
    void logModProgramOverride(String stage, String phase, String inputs, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, int previousProgram, int activePassProgram);

    /** Reports color and depth attachment identities. */
    void logCurrentFramebufferAttachments(String stage, String phase, int maxAttachments);

    /** Records the selected pipeline condition and effective blend state. */
    void logPipelineMatch(String stage, String phase, String condition, boolean shadow, boolean mainBound, boolean renderingWorld, boolean fullscreen, boolean postChain, int program);

    /** Reports the uniform locations expected by a fullscreen pass. */
    void logFullscreenProgram(String stageName, String sourceName, int program, int[] drawBuffers);

    /** Relates fullscreen samplers to copied history textures and DH availability. */
    void logFullscreenPassState(String stageName, String sourceName, int program, int[] drawBuffers, Set<Integer> readsFromAlt, TargetPair history, boolean dhLoaded, boolean dhRendering);
}
