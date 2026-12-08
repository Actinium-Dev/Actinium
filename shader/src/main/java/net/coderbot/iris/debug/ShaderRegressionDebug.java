package net.coderbot.iris.debug;

import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.BlockIds;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.Color;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.MetadataSample;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.Position;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.RenderState;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.ResolvedIds;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import java.util.ArrayList;
import java.util.Objects;
import net.coderbot.iris.block_rendering.BlockMaterialMapping;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import org.joml.Vector4f;

/** Copies shader-owned state for the independently installed regression diagnostics. */
public final class ShaderRegressionDebug {
    private static volatile ShaderDiagnostics diagnostics;

    private ShaderRegressionDebug() {}

    /** Installs the DEBUG receiver before any render events are collected. */
    public static void install(ShaderDiagnostics receiver) { diagnostics = Objects.requireNonNull(receiver); }

    public static boolean isEnabled() {
        ShaderDiagnostics active = diagnostics;
        return active != null && active.isEnabled();
    }

    public static void logEntityColor(String stage, EntityLivingBase entity, float r, float g, float b, float a) {
        ShaderDiagnostics active = diagnostics;
        if (active == null || !active.isEnabled()) return;
        active.entityColor(stage, entity.getClass().getName(), new Color(r, g, b, a),
            entity.hurtTime, entity.deathTime, state());
    }

    public static void logEntityPhase(String stage, Entity entity, Render<?> renderer, String previousPhase, boolean beganEntityPhase) {
        ShaderDiagnostics active = diagnostics;
        if (active == null || !active.isEnabled()) return;
        // The enclosing render entry can run even when the entity has no registered renderer.
        String rendererName = renderer == null ? "<none>" : renderer.getClass().getName();
        active.entityPhase(stage, entity.getClass().getName(), rendererName, previousPhase, beganEntityPhase, state());
    }

    public static void logItemState(String stage, ItemStack stack) {
        ShaderDiagnostics active = diagnostics;
        if (active == null || !active.isEnabled()) return;
        Vector4f color = CapturedRenderingState.INSTANCE.getCurrentEntityColor();
        String itemName = "empty";
        if (stack != null && !stack.isEmpty() && stack.getItem() != null) {
            itemName = String.valueOf(stack.getItem().getRegistryName());
        }
        active.itemState(stage, itemName, new Color(color.x(), color.y(), color.z(), color.w()), state());
    }

    public static void logTerrainState(String stage, Block block, BlockPos pos, BlockRenderLayer layer,
                                       int metadata, int shaderMetadata, int vanillaBlockId, int shaderBlockId,
                                       short renderType, byte lightValue) {
        ShaderDiagnostics active = diagnostics;
        if (active == null || !active.isEnabled()) return;
        active.terrainState(stage, String.valueOf(block.getRegistryName()), position(pos), String.valueOf(layer),
            new BlockIds(metadata, shaderMetadata, vanillaBlockId, shaderBlockId), renderType, lightValue);
    }

    public static void logTerrainIdResolution(Block block, BlockPos pos, int metadata, int shaderMetadata,
                                              int providerId, int actualStateId, int nbtId, int resolvedId) {
        ShaderDiagnostics active = diagnostics;
        if (active == null || !active.isEnabled()) return;
        active.terrainIdResolution(String.valueOf(block.getRegistryName()), position(pos), metadata, shaderMetadata,
            new ResolvedIds(providerId, actualStateId, nbtId, resolvedId));
    }

    public static void logBlockMetaMap(String label, Block block, int... metadataKeys) {
        ShaderDiagnostics active = diagnostics;
        if (active == null || !active.isEnabled() || block == null) return;
        Reference2ObjectMap<Block, Int2IntMap> matches = BlockRenderingSettings.INSTANCE.getBlockMetaMatches();
        Int2IntMap metaMap = matches != null ? matches.get(block) : null;
        var samples = new ArrayList<MetadataSample>();
        if (metadataKeys != null) {
            for (int metadata : metadataKeys) {
                samples.add(new MetadataSample(metadata, metaMap == null ? -1 : metaMap.get(metadata),
                    metaMap == null ? -1 : BlockMaterialMapping.resolveId(metaMap, metadata)));
            }
        }
        active.blockMetaMap(label, String.valueOf(block.getRegistryName()), metaMap != null, samples);
    }

    private static RenderState state() {
        return new RenderState(String.valueOf(GbufferPrograms.getCurrentPhase()),
            CapturedRenderingState.INSTANCE.getCurrentRenderedEntity(), CapturedRenderingState.INSTANCE.getCurrentRenderedItem());
    }

    private static Position position(BlockPos pos) { return new Position(pos.getX(), pos.getY(), pos.getZ()); }
}
