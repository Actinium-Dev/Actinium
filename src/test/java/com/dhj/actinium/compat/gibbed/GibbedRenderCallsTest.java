package com.dhj.actinium.compat.gibbed;

import fonnymunkey.gibbed.util.IModelRenderer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelBase;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GibbedRenderCallsTest {
    @Test void selectsExtensionForSingleAndFullModels() {
        ExtendedModel renderer = new ExtendedModel();
        GibbedRenderCalls.single(renderer, .0625f);
        GibbedRenderCalls.full(renderer, .5f);
        assertEquals(List.of("extension_single:0.0625", "extension_full:0.5"), renderer.calls);
    }

    @Test void invokesOriginalPathsWhenExtensionIsAbsent() {
        OriginalModel renderer = new OriginalModel();
        GibbedRenderCalls.single(renderer, .0625f);
        GibbedRenderCalls.full(renderer, .5f);
        assertEquals(List.of("original_single:0.0625", "original_full:0.5"), renderer.calls);
    }

    private static class OriginalModel extends ModelRenderer implements IModelRenderer {
        final List<String> calls = new ArrayList<>();
        OriginalModel() { super(new ModelBase() {}); }
        @Override public void gibbed$renderSingular(float scale) { calls.add("original_single:" + scale); }
        @Override public void render(float scale) { calls.add("original_full:" + scale); }
        @Override public void gibbed$initDefaultStates() { throw new AssertionError("Unexpected initialization"); }
        @Override public void gibbed$setToDefaultStates() { throw new AssertionError("Unexpected reset"); }
        @Override public float gibbed$getDefaultRotationPointX() { throw new AssertionError("Unexpected rotation query"); }
        @Override public float gibbed$getDefaultRotationPointY() { throw new AssertionError("Unexpected rotation query"); }
        @Override public float gibbed$getDefaultRotationPointZ() { throw new AssertionError("Unexpected rotation query"); }
    }

    private static final class ExtendedModel extends OriginalModel implements ActiniumModelRenderer {
        @Override public void actinium$renderGibbedSingleModelPart(float scale) { calls.add("extension_single:" + scale); }
        @Override public void actinium$renderGibbedModel(float scale) { calls.add("extension_full:" + scale); }
    }
}
