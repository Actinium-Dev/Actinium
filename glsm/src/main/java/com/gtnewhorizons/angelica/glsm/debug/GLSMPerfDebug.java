package com.gtnewhorizons.angelica.glsm.debug;

import java.util.Objects;

/** Exposes GL measurement points while the DEBUG artifact owns collection and reporting. */
public final class GLSMPerfDebug {
    private static volatile GlPerfDiagnostics diagnostics;

    private GLSMPerfDebug() {}

    /** Installs the diagnostic receiver before GUI settings are applied. */
    public static void install(GlPerfDiagnostics receiver) {
        diagnostics = Objects.requireNonNull(receiver);
    }

    public static boolean isEnabled() {
        GlPerfDiagnostics active = diagnostics;
        return active != null && active.isEnabled();
    }

    static boolean setConfiguredEnabled(boolean enabled) {
        GlPerfDiagnostics active = diagnostics;
        return active != null && active.configure(enabled);
    }

    public static long now() { return System.nanoTime(); }

    public static long begin(Stage stage) {
        GlPerfDiagnostics active = diagnostics;
        return active == null ? 0L : active.begin(stage);
    }

    public static void end(Stage stage, long token) {
        GlPerfDiagnostics active = diagnostics;
        if (active != null) active.end(stage, token);
    }

    public static void record(Stage stage, long startNanos, long endNanos) {
        GlPerfDiagnostics active = diagnostics;
        if (active != null) active.record(stage, startNanos, endNanos);
    }

    public static void count(Source source) {
        GlPerfDiagnostics active = diagnostics;
        if (active != null) active.count(source);
    }

    public static void countBufferBuilder(String source, int drawMode, int vertexCount) {
        GlPerfDiagnostics active = diagnostics;
        if (active != null) active.countBufferBuilder(source, drawMode, vertexCount);
    }

    public static void countClientArrayUpload(String source, int totalBytes) {
        GlPerfDiagnostics active = diagnostics;
        if (active != null) active.countClientArrayUpload(source, totalBytes);
    }

    public static void recordFencePoll(FenceSource source, long startNanos, long endNanos) {
        GlPerfDiagnostics active = diagnostics;
        if (active != null) active.recordFencePoll(source, startNanos, endNanos);
    }

    public static void recordFenceReclaim(int bytes) {
        GlPerfDiagnostics active = diagnostics;
        if (active != null) active.recordFenceReclaim(bytes);
    }

    public static void recordFenceQueueDepth(int depth) {
        GlPerfDiagnostics active = diagnostics;
        if (active != null) active.recordFenceQueueDepth(depth);
    }

    public static void pollCounters() {
        GlPerfDiagnostics active = diagnostics;
        if (active != null) active.pollCounters();
    }

    /** Identifies the buffer owner in the fence poll report. */
    public enum FenceSource {
        TESSELLATOR(Stage.STREAM_FENCE_POLL_TESSELLATOR),
        BUFFER_BUILDER(Stage.STREAM_FENCE_POLL_BUFFER_BUILDER),
        ENTITY_INSTANCES(Stage.STREAM_FENCE_POLL_ENTITY_INSTANCES),
        UNATTRIBUTED(Stage.STREAM_FENCE_POLL);

        /** Associates a fence owner with its CPU measurement point. */
        public final Stage stage;

        FenceSource(Stage stage) {
            this.stage = stage;
        }
    }

    public enum Stage {
        STREAM_DRAW("stream.draw"),
        STREAM_DRAW_DIRECT("stream.drawDirect"),
        STREAM_UPLOAD_AND_DRAW("stream.uploadAndDraw"),
        STREAM_PERSISTENT_UPLOAD("stream.persistentUpload"),
        STREAM_ORPHAN_UPLOAD("stream.orphanUpload"),
        STREAM_FENCE_CREATE("stream.fenceCreate", true),
        STREAM_FENCE_POLL("stream.fencePoll", true),
        STREAM_FENCE_POLL_TESSELLATOR("stream.fencePoll.tessellator", true),
        STREAM_FENCE_POLL_BUFFER_BUILDER("stream.fencePoll.bufferBuilder", true),
        STREAM_FENCE_POLL_ENTITY_INSTANCES("stream.fencePoll.entityInstances", true),
        STREAM_FENCE_WAIT("stream.fenceWait", true),
        STREAM_SHADER_PREDRAW("stream.shaderPreDraw"),
        STREAM_DRAW_CALL("stream.drawCall"),
        FFP_PREDRAW("ffp.preDraw"),
        FFP_UNIFORMS("ffp.uniforms"),
        GL_PREPARE_CLIENT_ARRAYS("gl.prepareClientArrays"),
        GL_CLIENT_ARRAY_UPLOAD("gl.clientArrayUpload"),
        QUAD_ARRAYS("quad.arrays"),
        QUAD_ELEMENTS("quad.elements"),
        QUAD_SCRATCH_UPLOAD_DRAW("quad.scratchUploadDraw"),
        BUFFERBUILDER_STREAM_DRAW("bufferbuilder.streamDraw"),
        BUFFERBUILDER_PERSISTENT_UPLOAD("bufferbuilder.persistentUpload"),
        BUFFERBUILDER_ORPHAN_UPLOAD("bufferbuilder.orphanUpload"),
        BUFFERBUILDER_DRAW_CALL("bufferbuilder.drawCall"),
        BUFFERBUILDER_INITIAL_VAO_BIND("bufferbuilder.initialVaoBind"),
        BUFFERBUILDER_PREPARE_DRAW("bufferbuilder.prepareDraw"),
        BUFFERBUILDER_CHECK_DRAW_ERRORS("bufferbuilder.checkDrawErrors"),
        BUFFERBUILDER_RESTORE_BINDINGS("bufferbuilder.restoreBindings"),
        SHADOW_RENDER("shadow.renderShadows", true),
        SHADOW_SETUP_TERRAIN("shadow.setupShadowTerrain", true),
        SHADOW_OPAQUE_TERRAIN("shadow.opaqueTerrain", true),
        SHADOW_ENTITIES("shadow.entities", true),
        SHADOW_TRANSLUCENT_TERRAIN("shadow.translucentTerrain", true),
        SHADOW_COMPOSITE("shadow.composite", true),
        CHUNK_UPLOAD("chunk.upload"),
        CHUNK_UPDATE_CHUNKS("chunk.updateChunks", true),
        CHUNK_OCCLUSION_SEARCH("chunk.occlusionSearch", true);

        /**
         * Shared declaration-order values; callers must not modify this array.
         */
        public static final Stage[] VALUES = values();

        /** Stable profiling name shared across collectors and reports. */
        public final String label;
        /** Keeps infrequent or frame-level operations out of fine-grained sampling. */
        public final boolean alwaysSample;

        Stage(String label) {
            this(label, false);
        }

        Stage(String label, boolean alwaysSample) {
            this.label = label;
            this.alwaysSample = alwaysSample;
        }
    }

    public enum Source {
        STREAM_TESSELLATOR("source.streamTessellator"),
        DIRECT_LIVE_IMMEDIATE("source.directLiveImmediate"),
        DIRECT_COMPILE_EXECUTE("source.directCompileExecute"),
        DIRECT_EXTERNAL("source.directExternal"),
        DEPTHTEX1_COPY("iris.depthtex1.copied"),
        DEPTHTEX1_SKIPPED("iris.depthtex1.skipped"),
        DEPTHTEX2_COPY("iris.depthtex2.copied"),
        DEPTHTEX2_SKIPPED("iris.depthtex2.skipped"),
        SHADOWTEX1_COPY("iris.shadowtex1.copied"),
        SHADOWTEX1_SKIPPED("iris.shadowtex1.skipped"),
        SSBO_REBOUND("iris.ssbo.rebound"),
        SSBO_REUSED("iris.ssbo.reused");

        /**
         * Shared declaration-order values; callers must not modify this array.
         */
        public static final Source[] VALUES = values();

        /** Stable source name used in supplemental counters. */
        public final String label;

        Source(String label) {
            this.label = label;
        }
    }

}
