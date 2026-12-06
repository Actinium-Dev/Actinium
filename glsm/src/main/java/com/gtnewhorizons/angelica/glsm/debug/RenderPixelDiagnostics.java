package com.gtnewhorizons.angelica.glsm.debug;

import java.util.Map;

/** Receives copied texture metadata for enabled framebuffer and cloud pixel probes. */
public interface RenderPixelDiagnostics {
    /** Checks the GL diagnostic setting and world readiness. */
    boolean isEnabled();
    /** Checks the cloud-control diagnostic setting. */
    boolean isCloudEnabled();
    /** Copies the two history textures and their level-zero dimensions. */
    record Target(int mainTexture, int altTexture, int width, int height) {}
    /** Copies the shader resources needed by a probe without retaining shader objects. */
    record Targets(int count, Map<Integer, Target> colors, int depth, int depthNoTranslucents,
                   boolean dhLoaded, boolean dhRendering) {
        public Targets { colors = Map.copyOf(colors); }
        /** Returns a present color target, or null if the shader has not allocated it. */
        public Target get(int index) { return colors.get(index); }
    }

    /** Starts the named framebuffer sampling phase. */
    void beginFramebufferSamplePhase(String phase);

    /** Ends framebuffer sampling for the current phase. */
    void endFramebufferSamplePhase();

    /** Replaces the sampling phase and returns the enclosing phase. */
    String replaceFramebufferSamplePhase(String phase);

    /** Restores the enclosing sampling phase after nested rendering. */
    void restoreFramebufferSamplePhase(String phase);

    /** Samples five viewport points to diagnose white or uniform output. */
    void logWhiteScreenProbe(String label);

    /** Samples the textures selected by fullscreen sampler uniforms. */
    void logFullscreenSamplerSamples(String stageName, String sourceName, int program, boolean dhLoaded, boolean dhRendering);

    /** Samples color attachments of the original read framebuffer. */
    void logCurrentFramebufferSamples(String label, int localColorAttachments);

    /** Samples the color history used by the composite chain. */
    void logCompositeChainPixels(String stage, String subject, Targets renderTargets);

    /** Samples composite color and distant depth storage. */
    void logCompositeDepthPixels(String stage, String subject, Targets renderTargets, int dhDepthTex, int dhDepthTex1);

    /** Relates cloud history, depth textures and current framebuffer pixels. */
    void logCloudTerrainChainPixels(
        String stage,
        String subject,
        Targets renderTargets,
        int dhDepthTex,
        int dhDepthTex1
    );

    /** Samples cloud control values and selected color history. */
    void logCloudControlPixels(String stage, String subject, Targets renderTargets);

    /** Relates framebuffer output pixels to texture, blend and matrix state. */
    void logFramebufferOutputState(
        String label,
        int framebufferTexture,
        int framebufferWidth,
        int framebufferHeight,
        int framebufferTextureWidth,
        int framebufferTextureHeight,
        int outputWidth,
        int outputHeight,
        boolean disableBlend
    );
}
