package com.gtnewhorizons.angelica.glsm.hooks;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import org.taumc.glsl.grammar.GLSLParser;

/** Receives the final source of each transformed shader stage before program compilation. */
@FunctionalInterface
public interface ShaderTransformPostProcessor {
    /** Processes a formatted stage when its original syntax tree no longer matches the source. */
    void onTransformed(String transformedSource, ShaderType shaderType);

    /** Allows processors to reuse a syntax tree whose offsets still match the formatted body. */
    default void onTransformed(String transformedSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, ShaderType shaderType) {
        onTransformed(transformedSource, shaderType);
    }

    /** Caching processors release their compiled stages when the transform workers become idle. */
    default void clearCache() {}
}
