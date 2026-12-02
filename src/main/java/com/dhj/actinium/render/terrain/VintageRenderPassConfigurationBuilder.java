package com.dhj.actinium.render.terrain;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.google.common.collect.ImmutableListMultimap;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.BlockRenderLayer;
import com.dhj.actinium.resourcepack.ctm.BetterGlass;
import com.dhj.actinium.resourcepack.ctm.BetterGlass.Pass;
import com.dhj.actinium.resourcepack.ctm.TerrainPackRules;

import java.util.Locale;
import java.util.Map;

public class VintageRenderPassConfigurationBuilder {
    private static final BlockRenderLayer[] SOURCE_LAYERS = BlockRenderLayer.values();


    private static TerrainRenderPass.PipelineState blocksTextureState(boolean mipped) {
        return new TerrainRenderPass.PipelineState() {
            @Override
            public void setup() {
                apply(mipped);
            }

            @Override
            public void clear() {
                apply(mipped);
            }

            private void apply(boolean mippedValue) {
                // Forcefully reset the mipmap state to the expected value for terrain. Mods sometimes manage to corrupt it.
                Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                ((AbstractTexture) Minecraft.getMinecraft().getTextureManager().getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE)).setBlurMipmapDirect(false, mippedValue);
            }
        };
    }

    private static TerrainRenderPass.TerrainRenderPassBuilder builderForRenderType(BlockRenderLayer chunkRenderType, ChunkVertexType vertexType, boolean mipped) {
        var extraDefines = new Object2ObjectOpenHashMap<String, String>();

        if (ActiniumRuntime.options().quality.chunkFadeInDuration > 0) {
            extraDefines.put("CHUNK_FADE_IN_DURATION_MS", String.valueOf(ActiniumRuntime.options().quality.chunkFadeInDuration));
        }
        if (chunkRenderType == BlockRenderLayer.TRANSLUCENT
                && !BackendManager.RENDER_BACKEND.isSDLGPU()
                && ActiniumRuntime.options().performance.translucencyMode.composites()) {
            extraDefines.put("TRANSLUCENCY_SPLIT", "");
        }

        return TerrainRenderPass.builder().extraDefines(extraDefines).pipelineState(blocksTextureState(mipped)).vertexType(vertexType).primitiveType(QuadPrimitiveType.TRIANGULATED);
    }

    private static TerrainRenderPass.PipelineState glassState(boolean mipped, Pass pass, BetterGlass.Settings settings) {
        var textures = blocksTextureState(mipped);
        return pass == Pass.OVERLAY || !settings.culls(pass) ? new BetterGlassPipeline(textures, pass, settings) : textures;
    }

    public static RenderPassConfiguration<BlockRenderLayer> build(ChunkVertexType vertexType) {
        // Mipmapped sampling is only valid while mipmaps are actually enabled; otherwise the atlas
        // has a single level and the mipmap-tagged materials would sample an incomplete texture and
        // get discarded on alpha-test. The configuration is rebuilt on every resource reload, so this
        // reflects the current mipmap setting.
        boolean mipEnabled = Minecraft.getMinecraft().gameSettings.mipmapLevels > 0;
        return build(vertexType, mipEnabled, TerrainPackRules.snapshot());
    }

    /** Builds materials from the same published pack generation used by chunk meshing. */
    public static RenderPassConfiguration<BlockRenderLayer> build(ChunkVertexType vertexType, boolean mipEnabled,
            TerrainPackRules.Snapshot snapshot) {
        var glass = snapshot == null ? BetterGlass.Settings.DEFAULT : snapshot.glass();

        TerrainRenderPass solidPass, cutoutMippedPass, translucentPass, fluidPass;

        solidPass = builderForRenderType(BlockRenderLayer.SOLID, vertexType, mipEnabled)
                .name("solid")
                .fragmentDiscard(false)
                .useReverseOrder(false)
                .semantic(TerrainRenderPass.Semantic.SOLID)
                .writesDepth(true)
                .build();
        cutoutMippedPass = builderForRenderType(BlockRenderLayer.CUTOUT_MIPPED, vertexType, mipEnabled)
                .pipelineState(glassState(mipEnabled, Pass.CUTOUT_MIPPED, glass))
                .name("cutout_mipped")
                .fragmentDiscard(true)
                .useReverseOrder(false)
                .semantic(TerrainRenderPass.Semantic.CUTOUT)
                .writesDepth(true)
                .build();
        fluidPass = builderForRenderType(BlockRenderLayer.TRANSLUCENT, vertexType, mipEnabled)
                .pipelineState(glassState(mipEnabled, Pass.TRANSLUCENT, glass))
                .name("water")
                .fragmentDiscard(false)
                .useReverseOrder(true)
                .semantic(TerrainRenderPass.Semantic.WATER)
                .writesDepth(true)
                .useTranslucencySorting(ActiniumRuntime.options().performance.translucencyMode.sorts())
                .build();
        translucentPass = builderForRenderType(BlockRenderLayer.TRANSLUCENT, vertexType, mipEnabled)
                .pipelineState(glassState(mipEnabled, Pass.TRANSLUCENT, glass))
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
        cutoutMippedMaterial = new Material(cutoutMippedPass, AlphaCutoffParameter.ONE_TENTH, mipEnabled);

        vanillaRenderStages.put(BlockRenderLayer.SOLID, solidPass);
        vanillaRenderStages.put(BlockRenderLayer.TRANSLUCENT, fluidPass);
        vanillaRenderStages.put(BlockRenderLayer.TRANSLUCENT, translucentPass);

        // Vanilla samples BlockRenderLayer.CUTOUT at mip level 0 while CUTOUT_MIPPED is mipmapped.
        // Both layers share the consolidated pass here, so the material carries that bit (#191).
        if (ActiniumRuntime.options().performance.useRenderPassConsolidation
                && glass.culls(Pass.CUTOUT) == glass.culls(Pass.CUTOUT_MIPPED)) {
            cutoutMaterial = new Material(cutoutMippedPass, AlphaCutoffParameter.ONE_TENTH, false);
            vanillaRenderStages.put(BlockRenderLayer.CUTOUT, cutoutMippedPass);
            vanillaRenderStages.put(BlockRenderLayer.CUTOUT_MIPPED, cutoutMippedPass);
        } else {
            TerrainRenderPass cutoutPass;

            cutoutPass = builderForRenderType(BlockRenderLayer.CUTOUT, vertexType, false)
                    .pipelineState(glassState(false, Pass.CUTOUT, glass))
                    .name("cutout")
                    .fragmentDiscard(true)
                    .useReverseOrder(false)
                    .semantic(TerrainRenderPass.Semantic.CUTOUT)
                    .writesDepth(true)
                    .build();

            cutoutMaterial = new Material(cutoutPass, AlphaCutoffParameter.ONE_TENTH, false);
            vanillaRenderStages.put(BlockRenderLayer.CUTOUT, cutoutPass);
            vanillaRenderStages.put(BlockRenderLayer.CUTOUT_MIPPED, cutoutMippedPass);
        }

        Map<BlockRenderLayer, Material> renderTypeToMaterialMap = new Reference2ReferenceOpenHashMap<>(4,
                Reference2ReferenceOpenHashMap.VERY_FAST_LOAD_FACTOR);

        renderTypeToMaterialMap.put(BlockRenderLayer.SOLID, solidMaterial);
        renderTypeToMaterialMap.put(BlockRenderLayer.CUTOUT, cutoutMaterial);
        renderTypeToMaterialMap.put(BlockRenderLayer.CUTOUT_MIPPED, cutoutMippedMaterial);
        renderTypeToMaterialMap.put(BlockRenderLayer.TRANSLUCENT, translucentMaterial);

        for (BlockRenderLayer layer : SOURCE_LAYERS) {
            if (!renderTypeToMaterialMap.containsKey(layer)) {
                ActiniumRuntime.logger().warn("Falling back to cutout-like behavior for custom block render layer '{}'", layer);
                TerrainRenderPass pass = builderForRenderType(layer, vertexType, mipEnabled).name(layer.name().toLowerCase(Locale.ROOT)).fragmentDiscard(true).useReverseOrder(false).semantic(TerrainRenderPass.Semantic.CUTOUT).writesDepth(true).build();
                Material material = new Material(pass, AlphaCutoffParameter.ONE_TENTH, mipEnabled);
                vanillaRenderStages.put(layer, pass);
                renderTypeToMaterialMap.put(layer, material);
            }
        }

        var namedMaterials = new Object2ObjectOpenHashMap<String, Material>();
        if (snapshot != null && snapshot.usesPass(Pass.BACKFACE)) {
            var backface = builderForRenderType(BlockRenderLayer.CUTOUT, vertexType, false)
                    .name(Pass.BACKFACE.key())
                    .pipelineState(glassState(false, Pass.BACKFACE, glass))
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
            var overlay = builderForRenderType(BlockRenderLayer.TRANSLUCENT, vertexType, mipEnabled)
                    .name(Pass.OVERLAY.key())
                    .pipelineState(glassState(mipEnabled, Pass.OVERLAY, glass))
                    .extraDefines(Map.of())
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
                namedMaterials);
    }
}
