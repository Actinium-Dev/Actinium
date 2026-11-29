package com.dhj.actinium.resourcepack.ctm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import javax.annotation.Nullable;
import javax.vecmath.Matrix4f;

import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmQuadProcessor;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmSubmap;
import com.dhj.actinium.resourcepack.ctm.client.ctm.QuadClipper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.BakedModelWrapper;
import org.apache.commons.lang3.tuple.Pair;

/** Associates CTM metadata with only the matching faces of one baked model. */
final class CtmBakedModel extends BakedModelWrapper<IBakedModel> {
    private final Map<Integer, Map<String, FaceOverride>> overrides;
    private final Map<BakedQuad, BakedQuad> quads = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<BakedQuad, List<BakedQuad>> itemQuads = Collections.synchronizedMap(new WeakHashMap<>());

    CtmBakedModel(IBakedModel original, Map<Integer, Map<String, FaceOverride>> overrides) {
        super(original);
        this.overrides = overrides;
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable IBlockState state, @Nullable EnumFacing side, long seed) {
        List<BakedQuad> source = originalModel.getQuads(state, side, seed);
        List<BakedQuad> result = null;
        for (int i = 0; i < source.size(); i++) {
            BakedQuad quad = source.get(i);
            Map<String, FaceOverride> byTexture = overrides.get(quad.getTintIndex());
            FaceOverride override = byTexture == null ? null : byTexture.get(quad.getSprite().getIconName());
            if (override != null) {
                if (result == null) {
                    result = new ArrayList<>(source.subList(0, i));
                }
                if (state == null) {
                    result.addAll(itemQuads.computeIfAbsent(quad, override::item));
                } else {
                    result.add(quads.computeIfAbsent(quad, override::apply));
                }
            } else if (result != null) {
                result.add(quad);
            }
        }
        return result == null ? source : List.copyOf(result);
    }

    @Override
    public Pair<? extends IBakedModel, Matrix4f> handlePerspective(ItemCameraTransforms.TransformType type) {
        var perspective = originalModel.handlePerspective(type);
        return Pair.of(perspective.getLeft() == originalModel ? this : perspective.getLeft(), perspective.getRight());
    }

    record FaceOverride(TextureAtlasSprite sprite, TerrainPackRules.Rule rule) {
        BakedQuad apply(BakedQuad quad) {
            BakedQuad replaced = quad.getSprite() == sprite ? quad
                    : QuadClipper.transformUVs(quad, quad.getSprite(), sprite, CtmSubmap.X1);
            return new CtmModelQuad(replaced, rule);
        }

        List<BakedQuad> item(BakedQuad quad) {
            var processor = (CtmQuadProcessor) rule.processor();
            BakedQuad detached = new BakedQuad(quad.getVertexData().clone(), quad.getTintIndex(), quad.getFace(),
                    quad.getSprite(), quad.shouldApplyDiffuseLighting(), quad.getFormat());
            return processor.processItemQuad(detached).stream()
                    .map(output -> CtmModelQuad.itemLight(output, rule.light())).toList();
        }
    }
}
