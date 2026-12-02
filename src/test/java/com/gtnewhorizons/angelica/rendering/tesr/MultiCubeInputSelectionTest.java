package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.shadercompat.ShaderGlint;
import net.coderbot.batchedentityrendering.impl.AngelicaBufferSource;
import net.coderbot.iris.layer.PassOverride;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrTestSupport.STREAM;
import static com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrTestSupport.cubes;
import static com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrTestSupport.layerFor;
import static com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrTestSupport.onlyGroup;
import static com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrTestSupport.template;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiCubeInputSelectionTest {
    private final InstanceRing ring = new InstanceRing();
    private final RetainedTesrGroups groups = new RetainedTesrGroups(new AngelicaBufferSource());
    private final InstancedTemplateRenderer renderer = new InstancedTemplateRenderer(ring);
    private final Matrix4f pose = new Matrix4f();
    private final CubeParams[] cubes = cubes(3);
    private boolean previousGpu;

    @BeforeEach
    void disableOptionalGpuInput() {
        previousGpu = ActiniumRuntime.options().performance.enableGpuCubeData;
        ActiniumRuntime.options().performance.enableGpuCubeData = false;
    }

    @AfterEach
    void restoreOptions() {
        groups.clear();
        ActiniumRuntime.options().performance.enableGpuCubeData = previousGpu;
    }

    @Test
    void smallRepeatedMeshesUseOneRecordPerPartWithoutGpuInput() {
        begin(true, true);
        final TemplateBuffer[] meshes = uniqueTemplates(2);
        queue(meshes, 2, STREAM, null);
        final RetainedTesrGroups.Group group = onlyGroup(groups);
        assertEquals(4, group.templateColumns.size);
        assertEquals(0, group.cubeColumns.size);
        group.recordTemplateDraws(2);
        group.finishModelInputHints();

        begin(true, true);
        queue(meshes, 2, STREAM, null);
        assertEquals(4, group.templateColumns.size, "four actual mesh draws remain within the measured template range");
        assertEquals(0, group.cubeColumns.size);
    }

    @Test
    void manyMeshesAndRunsKeepCubeInputAndReconsiderASmallerSourceSet() {
        final TemplateBuffer[] meshes = uniqueTemplates(16);
        begin(true, true);
        queue(meshes, 8, STREAM, null);
        final RetainedTesrGroups.Group group = onlyGroup(groups);
        group.recordTemplateDraws(16);
        group.finishModelInputHints();

        begin(true, true);
        queue(meshes, 8, STREAM, null);
        assertEquals(0, group.templateColumns.size);
        assertEquals(128, group.cubeColumns.size);
        group.finishModelInputHints();

        final TemplateBuffer[] reduced = {meshes[0], meshes[1]};
        begin(true, true);
        queue(reduced, 2, STREAM, null);
        group.finishModelInputHints();
        begin(true, true);
        queue(reduced, 2, STREAM, null);
        assertEquals(4, group.templateColumns.size, "a smaller existing source set must leave the earlier cube choice");
        assertEquals(0, group.cubeColumns.size);
    }

    @Test
    void actualSharedMeshDrawsOverrideTheNumberOfTemplateOwners() {
        final TemplateBuffer[] aliases = new TemplateBuffer[16];
        for (int i = 0; i < aliases.length; i++) aliases[i] = template();
        begin(true, true);
        queue(aliases, 1, STREAM, null);
        final RetainedTesrGroups.Group group = onlyGroup(groups);
        group.recordTemplateDraws(1);
        group.finishModelInputHints();

        begin(true, true);
        queue(aliases, 8, STREAM, null);
        assertEquals(128, group.templateColumns.size, "eight draws of shared geometry remain cheaper than 128 owner buckets");
        assertEquals(0, group.cubeColumns.size);
    }

    @Test
    void unavailableTemplateVariantAndOrderedMaterialsKeepTheirCubeInput() {
        final TemplateBuffer[] meshes = {template()};
        begin(false, false);
        queue(meshes, 1, STREAM, null);
        assertEquals(1, onlyGroup(groups).cubeColumns.size);
        groups.clear();

        for (TesrMaterial material : new TesrMaterial[] {
            TesrMaterial.builder().stream().translucent().build(),
            TesrMaterial.builder().stream().special(TesrMaterial.SpecialRender.GLINT).build(),
            TesrMaterial.builder().stream().special(TesrMaterial.SpecialRender.ITEM_GLINT).build(),
            TesrMaterial.builder().stream().depthEqual().build(),
            TesrMaterial.builder().stream().noDepthWrite().build()
        }) {
            begin(true, true);
            queue(meshes, 1, material, null);
            final RetainedTesrGroups.Group group = onlyGroup(groups);
            assertEquals(0, group.templateColumns.size, material.toString());
            assertEquals(1, group.cubeColumns.size, material.toString());
            groups.clear();
        }
    }

    @Test
    void atlasInputRequiresItsOwnTemplateVariantAndSingleCubesKeepDirectInput() {
        final TemplateBuffer[] meshes = {template()};
        final EntityTextureAtlas.Slot slot = new EntityTextureAtlas.Slot(null, 0, 0, 16, 16);
        begin(true, false);
        queue(meshes, 1, STREAM, slot);
        assertEquals(1, onlyGroup(groups).cubeColumns.size);
        groups.clear();
        begin(false, true);
        queue(meshes, 1, STREAM, slot);
        assertEquals(1, onlyGroup(groups).templateColumns.size);
        assertTrue(onlyGroup(groups).templateColumns.anyAtlasSlot);
        groups.clear();

        begin(true, true);
        final RenderLayer layer = layerFor(STREAM);
        groups.queue(0, meshes[0], cubes(1), 1, layer, STREAM, pose, 0, -1, 0, 0, 0, null, null);
        assertEquals(1, onlyGroup(groups).cubeColumns.size);
        assertEquals(0, onlyGroup(groups).templateColumns.size);
    }

    @Test
    void scopedTargetsSelectTheirOwnTemplateVariantAndRefreshAfterPassChanges() {
        final EntityRenderCommands.DrawInputs inputs = new EntityRenderCommands.DrawInputs().set(
            null, 0, STREAM, PassOverride.NONE, false, 0, 0, ShaderGlint.NO_TINT, DrawState.DISABLED, false, true, false);
        final RetainedTesrGroups.ModelTarget target = new RetainedTesrGroups.ModelTarget();
        final RenderLayer layer = layerFor(STREAM);
        final TemplateBuffer mesh = template();
        final EntityTextureAtlas.Slot slot = new EntityTextureAtlas.Slot(null, 0, 0, 16, 16);
        for (boolean matrix : new boolean[]{false, true}) {
            for (boolean atlas : new boolean[]{false, true}) {
                begin(matrix, atlas);
                groups.bindModelTarget(target, layer, 0, inputs);
                groups.queueAndRecord(target, mesh, cubes, 1, pose, 0, -1, 0, 0, 0, null, null, true, inputs);
                final RetainedTesrGroups.Group group = onlyGroup(groups);
                assertEquals(matrix ? 1 : 0, group.templateColumns.size);
                assertEquals(matrix ? 0 : 1, group.cubeColumns.size);
                groups.queueAndRecord(target, mesh, cubes, 1, pose, 0, -1, 0, 0, 0, null, slot, true, inputs);
                assertEquals((matrix ? 1 : 0) + (atlas ? 1 : 0), group.templateColumns.size);
                assertEquals((matrix ? 0 : 1) + (atlas ? 0 : 1), group.cubeColumns.size);
            }
        }
    }

    private void begin(boolean matrix, boolean atlas) {
        groups.beginPass(pose, 0, 0, 0, renderer, new RetainedTesrTestSupport.CountingPipeline(matrix, true, atlas));
    }

    private static TemplateBuffer[] uniqueTemplates(int count) {
        final TemplateBuffer source = template();
        final TemplateBuffer[] result = new TemplateBuffer[count];
        for (int index = 0; index < count; index++) {
            final int[] data = source.data.clone();
            data[0] = Float.floatToRawIntBits(index * 0.01F);
            result[index] = new TemplateBuffer(data, source.vertexCount, GL11.GL_QUADS);
        }
        return result;
    }

    private void queue(TemplateBuffer[] meshes, int runs, TesrMaterial material, EntityTextureAtlas.Slot slot) {
        final RenderLayer layer = layerFor(material);
        for (int run = 0; run < runs; run++) {
            final Matrix4f texture = new Matrix4f().translation(run * 0.01F, 0, 0);
            for (TemplateBuffer mesh : meshes) {
                groups.queue(0, mesh, cubes, 1, layer, material, pose, 0, -1, 0, 0, 0, texture, slot);
            }
        }
    }
}
