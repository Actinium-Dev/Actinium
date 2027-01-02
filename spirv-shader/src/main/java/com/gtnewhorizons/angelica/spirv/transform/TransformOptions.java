package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;

import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderType.COMPUTE;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderType.FRAGMENT;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderType.GEOMETRY;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderType.VERTEX;

public record TransformOptions(
    boolean samplerlessReadonlyImages,
    boolean clipZRemap,
    boolean stripUnusedSamplers,
    int samplerSlots,
    int textureSlots,
    boolean hoistDerivatives,
    SpirvCompiler.Options compileOptions,
    ShaderType clipZStage,
    Set<ShaderType> injectedStages,
    Set<ShaderType> reflectedStages,
    Set<ShaderType> prewarmedStages,
    boolean nativeBufferTextures,
    boolean instanceIdFromZero
) {
    private static final Set<ShaderType> SDL_RASTER_STAGES = Set.of(VERTEX, FRAGMENT);

    public TransformOptions(boolean samplerlessReadonlyImages, boolean clipZRemap, boolean stripUnusedSamplers,
                            int samplerSlots, int textureSlots, boolean hoistDerivatives, SpirvCompiler.Options compileOptions) {
        this(samplerlessReadonlyImages, clipZRemap, stripUnusedSamplers, samplerSlots, textureSlots, hoistDerivatives,
            compileOptions, VERTEX, SDL_RASTER_STAGES, SDL_RASTER_STAGES, Set.of(VERTEX, FRAGMENT, GEOMETRY, COMPUTE));
    }

    public TransformOptions(boolean samplerlessReadonlyImages, boolean clipZRemap, boolean stripUnusedSamplers,
                            int samplerSlots, int textureSlots, boolean hoistDerivatives, SpirvCompiler.Options compileOptions,
                            ShaderType clipZStage, Set<ShaderType> injectedStages, Set<ShaderType> reflectedStages, Set<ShaderType> prewarmedStages) {
        this(samplerlessReadonlyImages, clipZRemap, stripUnusedSamplers, samplerSlots, textureSlots, hoistDerivatives,
            compileOptions, clipZStage, injectedStages, reflectedStages, prewarmedStages, false, false);
    }

    public TransformOptions {
        injectedStages = Set.copyOf(injectedStages);
        reflectedStages = Set.copyOf(reflectedStages);
        prewarmedStages = Set.copyOf(prewarmedStages);
    }
}
