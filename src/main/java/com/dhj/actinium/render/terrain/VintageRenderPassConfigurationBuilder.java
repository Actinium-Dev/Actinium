package com.dhj.actinium.render.terrain;

import com.dhj.actinium.render.terrain.compile.CutoutGlass;
import com.dhj.actinium.render.terrain.compile.VintageTranslucentMaterials;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.texture.TextureMapExtension;
import com.google.common.collect.ImmutableListMultimap;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.AtlasEdgeMask;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.TerrainSampling;
import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import dhj.embeddedt.embeddium.impl.texture.TexelSampling;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.BlockRenderLayer;
import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.shaderpack.ShaderPack;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import com.dhj.actinium.resourcepack.ctm.BetterGlass;
import com.dhj.actinium.resourcepack.ctm.BetterGlass.Pass;
import com.dhj.actinium.resourcepack.ctm.TerrainPackRules;

import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

public class VintageRenderPassConfigurationBuilder {
    public static final int ATLAS_EDGE_MASK_TEXTURE_UNIT = 3;
    private static final BlockRenderLayer[] SOURCE_LAYERS = BlockRenderLayer.values();


    private static TerrainRenderPass.PipelineState blocksTextureState(boolean mipped, TerrainSampling sampling) {
        var filtered = sampling instanceof TerrainSampling.EdgeMasked masked ? masked : null;
        boolean linear = filtered != null && filtered.texelSampling() == TexelSampling.LINEAR;
        int anisotropy = mipped ? resolveTerrainAnisotropy() : 1;
        return new TerrainRenderPass.PipelineState() {
            private float previousAnisotropy = Float.NaN;
            private int previousMaskBinding;
            private boolean maskBindingCaptured;
            private int previousMaskSampler;
            private boolean maskSamplerCaptured;

            @Override
            public int atlasAnisotropy() {
                return anisotropy > 1 && Iris.getCurrentPack().map(ShaderPack::breaksAnisotropy).orElse(false)
                        ? 1 : anisotropy;
            }

            @Override
            public void setup() {
                boolean builtIn = !ShaderProviderHolder.isActive();
                int previousActiveUnit = GLStateManager.getActiveTextureUnit();
                try {
                    setAtlasFiltering(builtIn && linear, atlasAnisotropy(), false);
                    if (!builtIn || filtered == null) {
                        return;
                    }

                    previousMaskBinding = GLStateManager.getTextures()
                            .getTextureUnitBindings(ATLAS_EDGE_MASK_TEXTURE_UNIT).getBinding();
                    maskBindingCaptured = true;
                    if (RenderSystem.supportsSamplerObjects()) {
                        previousMaskSampler = GLSMQueries.glGetIntegeri(GL33.GL_SAMPLER_BINDING,
                                ATLAS_EDGE_MASK_TEXTURE_UNIT);
                        maskSamplerCaptured = true;
                        GLSMTextures.glBindSampler(ATLAS_EDGE_MASK_TEXTURE_UNIT, 0);
                    }
                    GLStateManager.glActiveTexture(OpenGlHelper.defaultTexUnit + ATLAS_EDGE_MASK_TEXTURE_UNIT);
                    GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, filtered.mask().handle());
                    filtered.mask().upload();
                } catch (RuntimeException | Error failure) {
                    try {
                        clear();
                    } catch (RuntimeException | Error cleanupFailure) {
                        failure.addSuppressed(cleanupFailure);
                    }
                    throw failure;
                } finally {
                    GLStateManager.glActiveTexture(OpenGlHelper.defaultTexUnit + previousActiveUnit);
                }
            }

            @Override
            public void clear() {
                int previousActiveUnit = GLStateManager.getActiveTextureUnit();
                try {
                    if (maskBindingCaptured) {
                        GLStateManager.glActiveTexture(OpenGlHelper.defaultTexUnit + ATLAS_EDGE_MASK_TEXTURE_UNIT);
                        GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, previousMaskBinding);
                        maskBindingCaptured = false;
                    }
                } finally {
                    try {
                        restoreMaskSampler();
                    } finally {
                        try {
                            setAtlasFiltering(false, 1, true);
                        } finally {
                            GLStateManager.glActiveTexture(OpenGlHelper.defaultTexUnit + previousActiveUnit);
                        }
                    }
                }
            }

            private void restoreMaskSampler() {
                if (maskSamplerCaptured) {
                    GLSMTextures.glBindSampler(ATLAS_EDGE_MASK_TEXTURE_UNIT, previousMaskSampler);
                    maskSamplerCaptured = false;
                }
            }

            private void setAtlasFiltering(boolean linear, int filterAnisotropy, boolean restoring) {
                GLStateManager.glActiveTexture(OpenGlHelper.defaultTexUnit);
                Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                ((AbstractTexture) Minecraft.getMinecraft().getTextureManager().getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE))
                        .setBlurMipmapDirect(linear, mipped);
                int parameter = EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT;
                if (!restoring && mipped && BackendManager.RENDER_BACKEND.isAnisotropicSupported()) {
                    previousAnisotropy = GLSMTextures.glGetTexParameterf(GL11.GL_TEXTURE_2D, parameter);
                    if (previousAnisotropy != filterAnisotropy) {
                        GLSMTextures.glTexParameterf(GL11.GL_TEXTURE_2D, parameter, filterAnisotropy);
                    } else {
                        previousAnisotropy = Float.NaN;
                    }
                } else if (restoring && !Float.isNaN(previousAnisotropy)) {
                    GLSMTextures.glTexParameterf(GL11.GL_TEXTURE_2D, parameter, previousAnisotropy);
                    previousAnisotropy = Float.NaN;
                }
            }
        };
    }

    public static int maxTerrainAnisotropy() {
        if (!BackendManager.RENDER_BACKEND.isAnisotropicSupported()) {
            return 1;
        }
        return Math.clamp((int) GLSMQueries.glGetFloat(
                EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT), 1, 16);
    }

    private static int resolveTerrainAnisotropy() {
        int configured = ActiniumRuntime.options().quality.terrainAnisotropy;
        return configured > 1 ? Math.min(configured, maxTerrainAnisotropy()) : 1;
    }

    public static boolean supportsTexelBlending() {
        return RenderSystem.supportsIntegerTextureSampling() && !ShaderLoader.useLegacyGlsl();
    }

    private static TerrainSampling createTerrainSampling() {
        var quality = ActiniumRuntime.options().quality;
        boolean linear = quality.texelSampling == TexelSampling.LINEAR;
        if ((!quality.useRgssTextureFiltering && !linear) || !supportsTexelBlending()) {
            return TerrainSampling.NATIVE;
        }

        TextureMapExtension atlas = (TextureMapExtension) Minecraft.getMinecraft().getTextureMapBlocks();
        boolean rgss = quality.useRgssTextureFiltering && atlas.celeritas$getMipLevel() > 0;
        if (!rgss && !linear) {
            return TerrainSampling.NATIVE;
        }
        AtlasEdgeMask mask = AtlasEdgeMask.create(atlas.celeritas$getAtlasWidth(), atlas.celeritas$getAtlasHeight(),
                atlas.celeritas$getMipLevel(), atlas.celeritas$getSpriteRects());
        return mask == null ? TerrainSampling.NATIVE
                : new TerrainSampling.EdgeMasked(mask, resolveTerrainAnisotropy() > 1, rgss, quality.texelSampling);
    }

    private static TerrainRenderPass.TerrainRenderPassBuilder builderForRenderType(BlockRenderLayer chunkRenderType,
            ChunkVertexType vertexType, boolean mipped, TerrainSampling sampling) {
        return builderForRenderType(chunkRenderType, vertexType, mipped, sampling, false);
    }

    private static TerrainRenderPass.TerrainRenderPassBuilder builderForRenderType(BlockRenderLayer chunkRenderType,
            ChunkVertexType vertexType, boolean mipped, TerrainSampling sampling, boolean filterTranslucent) {
        var extraDefines = new Object2ObjectOpenHashMap<String, String>();
        if (filterTranslucent) {
            extraDefines.put("ACTINIUM_TRANSLUCENT_MINIFICATION", "");
        }

        if (chunkRenderType == BlockRenderLayer.TRANSLUCENT
                && RenderSystem.isOpenGL()
                && ActiniumRuntime.options().performance.translucencyMode.composites()) {
            extraDefines.put("TRANSLUCENCY_SPLIT", "");
        }

        return TerrainRenderPass.builder()
                .chunkFadeInDurationMs(ActiniumRuntime.options().quality.chunkFadeInDuration)
                .extraDefines(extraDefines).pipelineState(blocksTextureState(mipped, sampling))
                .vertexType(vertexType)
                .primitiveType(GLSMDraws.fixedProvokingVertex() == GL32.GL_FIRST_VERTEX_CONVENTION
                    ? QuadPrimitiveType.TRIANGULATED_FIRST_VERTEX : QuadPrimitiveType.TRIANGULATED);
    }

    private static TerrainRenderPass.PipelineState glassState(boolean mipped, Pass pass, BetterGlass.Settings settings,
            TerrainSampling sampling) {
        var textures = blocksTextureState(mipped, sampling);
        return pass == Pass.OVERLAY || !settings.culls(pass) ? new BetterGlassPipeline(textures, pass, settings) : textures;
    }

    static TerrainRenderPass customPass(TerrainRenderPass.TerrainRenderPassBuilder builder, String layerName) {
        // Lumenized and GTCEu share the main depth attachment with their bloom framebuffer.
        // Keep testing against solid terrain without occluding the subsequent translucent pass.
        return builder.name(layerName.toLowerCase(Locale.ROOT)).fragmentDiscard(true)
                .useReverseOrder(false).semantic(TerrainRenderPass.Semantic.CUTOUT)
                .writesDepth(!layerName.equals("BLOOM")).build();
    }

    static <L extends Enum<L>> void registerCustomLayers(L[] layers, boolean shaders, Material cutout,
            Map<L, Material> materials, ImmutableListMultimap.Builder<L, TerrainRenderPass> stages,
            Function<L, Material> createMaterial) {
        for (L layer : layers) {
            if (materials.containsKey(layer)) continue;
            // CTM still queries BLOOM for its masked faces. Iris needs them in the cutout G-buffer
            // before deferred lighting, and the late bloom callback must not draw that pass again.
            if (shaders && layer.name().equals("BLOOM")) {
                materials.put(layer, cutout);
                continue;
            }
            Material material = createMaterial.apply(layer);
            materials.put(layer, material);
            stages.put(layer, material.pass);
        }
    }

    public static RenderPassConfiguration<BlockRenderLayer> build(ChunkVertexType vertexType) {
        // Single-level atlases must never select mipmapped materials.
        boolean mipEnabled = Minecraft.getMinecraft().gameSettings.mipmapLevels > 0;
        // Only the live renderer owns a current GL context. Pack inspection also builds pass layouts.
        boolean builtIn = !ShaderProviderHolder.isActive() && supportsTexelBlending();
        int atlasLevels = builtIn && mipEnabled
                ? ((TextureMapExtension) Minecraft.getMinecraft().getTextureMapBlocks()).celeritas$getMipLevel() : 0;
        return build(vertexType, mipEnabled, TerrainPackRules.snapshot(), builtIn, atlasLevels);
    }

    /** Builds materials from the same published pack generation used by chunk meshing. */
    public static RenderPassConfiguration<BlockRenderLayer> build(ChunkVertexType vertexType, boolean mipEnabled,
            TerrainPackRules.Snapshot snapshot) {
        return build(vertexType, mipEnabled, snapshot, false);
    }

    static RenderPassConfiguration<BlockRenderLayer> build(ChunkVertexType vertexType, boolean mipEnabled,
            TerrainPackRules.Snapshot snapshot, boolean builtInModernGl) {
        return build(vertexType, mipEnabled, snapshot, builtInModernGl, 0);
    }

    private static RenderPassConfiguration<BlockRenderLayer> build(ChunkVertexType vertexType, boolean mipEnabled,
            TerrainPackRules.Snapshot snapshot, boolean builtInModernGl, int atlasLevels) {
        var glass = snapshot == null ? BetterGlass.Settings.DEFAULT : snapshot.glass();
        TerrainSampling sampling = createTerrainSampling();
        boolean coverage = builtInModernGl && sampling == TerrainSampling.NATIVE;
        boolean filterSurfaces = coverage && mipEnabled && ActiniumRuntime.options().quality.terrainAnisotropy <= 1;
        Map<String, String> cutoutDefines = coverage ? Map.of("ACTINIUM_GLASS_COVERAGE", "") : Map.of();

        TerrainRenderPass solidPass, cutoutMippedPass, translucentPass, fluidPass;

        solidPass = builderForRenderType(BlockRenderLayer.SOLID, vertexType, mipEnabled, sampling)
                .extraDefines(filterSurfaces ? Map.of("ACTINIUM_SOLID_MINIFICATION", "") : Map.of())
                .name("solid")
                .fragmentDiscard(false)
                .useReverseOrder(false)
                .semantic(TerrainRenderPass.Semantic.SOLID)
                .writesDepth(true)
                .build();
        cutoutMippedPass = builderForRenderType(BlockRenderLayer.CUTOUT_MIPPED, vertexType, mipEnabled, sampling)
                .extraDefines(cutoutDefines)
                .pipelineState(glassState(mipEnabled, Pass.CUTOUT_MIPPED, glass, sampling))
                .name("cutout_mipped")
                .fragmentDiscard(true)
                .useReverseOrder(false)
                .semantic(TerrainRenderPass.Semantic.CUTOUT)
                .writesDepth(true)
                .build();
        fluidPass = builderForRenderType(BlockRenderLayer.TRANSLUCENT, vertexType, mipEnabled, sampling)
                .pipelineState(glassState(mipEnabled, Pass.TRANSLUCENT, glass, sampling))
                .name("water")
                .fragmentDiscard(false)
                .useReverseOrder(true)
                .semantic(TerrainRenderPass.Semantic.WATER)
                .writesDepth(true)
                .useTranslucencySorting(ActiniumRuntime.options().performance.translucencyMode.sorts())
                .build();
        translucentPass = builderForRenderType(BlockRenderLayer.TRANSLUCENT, vertexType, mipEnabled, sampling, filterSurfaces)
                .pipelineState(glassState(mipEnabled, Pass.TRANSLUCENT, glass, sampling))
                .name("translucent")
                .fragmentDiscard(false)
                .useReverseOrder(true)
                .semantic(TerrainRenderPass.Semantic.TRANSLUCENT)
                // Keep late pass-one TESRs visible when the terrain writes to the main target.
                .writesDepth(false)
                .useTranslucencySorting(ActiniumRuntime.options().performance.translucencyMode.sorts())
                .build();

        ImmutableListMultimap.Builder<BlockRenderLayer, TerrainRenderPass> vanillaRenderStages = ImmutableListMultimap.builder();

        Material solidMaterial, cutoutMaterial, cutoutMippedMaterial, translucentMaterial, fluidMaterial;
        solidMaterial = new Material(solidPass, AlphaCutoffParameter.ZERO, mipEnabled);
        translucentMaterial = new Material(translucentPass, AlphaCutoffParameter.ZERO, mipEnabled);
        fluidMaterial = new Material(fluidPass, AlphaCutoffParameter.ZERO, mipEnabled);
        cutoutMippedMaterial = new Material(cutoutMippedPass, AlphaCutoffParameter.HALF, mipEnabled);

        vanillaRenderStages.put(BlockRenderLayer.SOLID, solidPass);
        vanillaRenderStages.put(BlockRenderLayer.TRANSLUCENT, fluidPass);
        vanillaRenderStages.put(BlockRenderLayer.TRANSLUCENT, translucentPass);

        // Vanilla samples BlockRenderLayer.CUTOUT at mip level 0 while CUTOUT_MIPPED is mipmapped.
        // Both layers share the consolidated pass here, so the material carries that bit (#191).
        if (ActiniumRuntime.options().performance.useRenderPassConsolidation
                && glass.culls(Pass.CUTOUT) == glass.culls(Pass.CUTOUT_MIPPED)) {
            cutoutMaterial = new Material(cutoutMippedPass, AlphaCutoffParameter.HALF, false);
            vanillaRenderStages.put(BlockRenderLayer.CUTOUT, cutoutMippedPass);
            vanillaRenderStages.put(BlockRenderLayer.CUTOUT_MIPPED, cutoutMippedPass);
        } else {
            TerrainRenderPass cutoutPass;

            cutoutPass = builderForRenderType(BlockRenderLayer.CUTOUT, vertexType, false, sampling)
                    .extraDefines(cutoutDefines)
                    .pipelineState(glassState(false, Pass.CUTOUT, glass, sampling))
                    .name("cutout")
                    .fragmentDiscard(true)
                    .useReverseOrder(false)
                    .semantic(TerrainRenderPass.Semantic.CUTOUT)
                    .writesDepth(true)
                    .build();

            cutoutMaterial = new Material(cutoutPass, AlphaCutoffParameter.HALF, false);
            vanillaRenderStages.put(BlockRenderLayer.CUTOUT, cutoutPass);
            vanillaRenderStages.put(BlockRenderLayer.CUTOUT_MIPPED, cutoutMippedPass);
        }

        Map<BlockRenderLayer, Material> renderTypeToMaterialMap = new Reference2ReferenceOpenHashMap<>(4,
                Reference2ReferenceOpenHashMap.VERY_FAST_LOAD_FACTOR);

        renderTypeToMaterialMap.put(BlockRenderLayer.SOLID, solidMaterial);
        renderTypeToMaterialMap.put(BlockRenderLayer.CUTOUT, cutoutMaterial);
        renderTypeToMaterialMap.put(BlockRenderLayer.CUTOUT_MIPPED, cutoutMippedMaterial);
        renderTypeToMaterialMap.put(BlockRenderLayer.TRANSLUCENT, translucentMaterial);

        var namedMaterials = new Object2ObjectOpenHashMap<String, Material>();
        if (filterSurfaces) {
            namedMaterials.put(VintageTranslucentMaterials.SOLID_FLUID, Material.solidFluid(solidPass));
        }
        boolean shaderTerrain = ShaderProviderHolder.isActive()
                && BlockRenderingSettings.INSTANCE.shouldUseExtendedVertexFormat();
        registerCustomLayers(SOURCE_LAYERS, shaderTerrain, cutoutMaterial,
                renderTypeToMaterialMap, vanillaRenderStages, layer -> {
            ActiniumRuntime.logger().warn("Falling back to cutout-like behavior for custom block render layer '{}'", layer);
            boolean bloom = filterSurfaces && atlasLevels > 0 && layer.name().equals("BLOOM");
            var builder = builderForRenderType(layer, vertexType, mipEnabled, sampling);
            if (bloom) {
                builder.extraDefines(Map.of("ACTINIUM_BLOOM_LEVELS", Integer.toString(Math.min(4, atlasLevels))));
            }
            TerrainRenderPass pass = customPass(builder, layer.name());
            if (mipEnabled && layer.name().equals("BLOOM")) {
                namedMaterials.put(CutoutGlass.BLOOM_CUTOUT_KEY, new Material(pass, AlphaCutoffParameter.HALF, false));
            }
            if (bloom) {
                namedMaterials.put(CutoutGlass.BLOOM_KEY, Material.coverageBloom(pass));
            }
            return new Material(pass, AlphaCutoffParameter.HALF, mipEnabled);
        });

        if (coverage) {
            namedMaterials.put(CutoutGlass.KEY, Material.coverageCutout(cutoutMaterial.pass));
        }
        if (snapshot != null && snapshot.usesPass(Pass.BACKFACE)) {
            var backface = builderForRenderType(BlockRenderLayer.CUTOUT, vertexType, false, sampling)
                    .name(Pass.BACKFACE.key())
                    .pipelineState(glassState(false, Pass.BACKFACE, glass, sampling))
                    .fragmentDiscard(true)
                    .semantic(TerrainRenderPass.Semantic.CUTOUT)
                    .writesDepth(true)
                    .build();
            namedMaterials.put(Pass.BACKFACE.key(), new Material(backface, AlphaCutoffParameter.ONE_TENTH, false));
            vanillaRenderStages.put(BlockRenderLayer.CUTOUT, backface);
            if (cutoutMaterial.pass == cutoutMippedMaterial.pass) {
                vanillaRenderStages.put(BlockRenderLayer.CUTOUT_MIPPED, backface);
            }
        }
        if (snapshot != null && snapshot.usesPass(Pass.OVERLAY)) {
            var overlay = builderForRenderType(BlockRenderLayer.TRANSLUCENT, vertexType, mipEnabled, sampling)
                    .name(Pass.OVERLAY.key())
                    .pipelineState(glassState(mipEnabled, Pass.OVERLAY, glass, sampling))
                    .extraDefines(Map.of())
                    .chunkFadeInDurationMs(0)
                    .hasNoLightmap(!glass.lightmap())
                    .fragmentDiscard(!glass.blend().enabled())
                    .semantic(TerrainRenderPass.Semantic.TRANSLUCENT)
                    .useReverseOrder(true)
                    .useTranslucencySorting(ActiniumRuntime.options().performance.translucencyMode.sorts())
                    .writesDepth(false)
                    .build();
            namedMaterials.put(Pass.OVERLAY.key(), new Material(overlay,
                    glass.blend().enabled() ? AlphaCutoffParameter.ZERO : AlphaCutoffParameter.ONE_TENTH, mipEnabled));
        }
        var vanillaRenderStageMap = vanillaRenderStages.build();

        return new RenderPassConfiguration<>(renderTypeToMaterialMap,
                vanillaRenderStageMap.asMap(),
                solidMaterial,
                cutoutMippedMaterial,
                translucentMaterial,
                fluidMaterial,
                namedMaterials,
                sampling);
    }
}
