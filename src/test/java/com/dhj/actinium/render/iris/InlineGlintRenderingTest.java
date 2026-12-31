package com.dhj.actinium.render.iris;

import com.dhj.actinium.render.ArmorGlintBatching;
import com.dhj.actinium.resourcepack.item.ItemPackRendering;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.CapturedStateScope;
import net.coderbot.iris.uniforms.GlintMode;
import net.coderbot.iris.uniforms.RecordingStateRecorder;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHandSide;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InlineGlintRenderingTest {
    @Test
    void onlyShieldDrawsOverrideTheOuterGlintAndForwardTheOriginalArguments() {
        Bootstrap.register();
        var state = CapturedRenderingState.INSTANCE;
        try (var ignored = new CapturedStateScope()) {
            state.setInlineGlint(GlintMode.ARMOR);
            var draws = new ArrayList<GlintMode>();
            for (var stack : List.of(new ItemStack(Items.BANNER), new ItemStack(Items.SHIELD))) {
                InlineGlintRendering.renderByItem(stack, 0.5f, arguments -> {
                    assertArrayEquals(new Object[]{stack, 0.5f}, arguments);
                    draws.add(state.getInlineGlint());
                    return null;
                });
                assertEquals(GlintMode.ARMOR, state.getInlineGlint());
            }
            assertEquals(List.of(GlintMode.ARMOR, GlintMode.NONE), draws);
        }
    }

    @Test
    void customArmorForwardsEachDrawOnceWithTheOriginalAnimationArguments() {
        var model = new ModelBase() {};
        var calls = new ArrayList<Object[]>();
        Operation<Void> original = arguments -> {
            calls.add(arguments);
            return null;
        };
        assertFalse(InlineGlintRendering.drawArmor(null, true, model, null, 1, 2, 3, 4, 5, 6, original));
        assertNull(ArmorGlintBatching.captureBase(model, null, null, true, 1, 2, 3, 4, 5, 6, original));
        assertNull(ArmorGlintBatching.drawGlintLayer(model, null, 7, 8, 9, 10, 11, 12, original, 0, null));
        assertNull(ArmorGlintBatching.drawGlintLayer(model, null, 13, 14, 15, 16, 17, 18, original, 1, null));
        assertEquals(3, calls.size());
        assertArrayEquals(new Object[]{model, null, 1f, 2f, 3f, 4f, 5f, 6f}, calls.get(0));
        assertArrayEquals(new Object[]{model, null, 7f, 8f, 9f, 10f, 11f, 12f}, calls.get(1));
        assertArrayEquals(new Object[]{model, null, 13f, 14f, 15f, 16f, 17f, 18f}, calls.get(2));
    }

    @Test
    void nestedDrawsRestoreTheOuterProjectionAndKeepMaterialIds() {
        var state = CapturedRenderingState.INSTANCE;
        try (var ignored = new CapturedStateScope()) {
            state.setCurrentEntityAndItem(50021, -1);
            state.setCurrentBlockEntity(41000);
            state.setInlineGlint(GlintMode.NONE);
            long plain = state.entityInfo(state.getCurrentRenderedItem());
            assertTrue(InlineGlintRendering.draw(GlintMode.ARMOR, outer -> {
                long armor = state.entityInfo(state.getCurrentRenderedItem());
                assertEquals(GlintMode.ARMOR, GlintMode.fromEntityInfo(armor));
                assertEquals(50021, InstancedAttribs.unpackId(armor, 0));
                assertEquals(41000, InstancedAttribs.unpackId(armor, 16));
                assertEquals(-1, InstancedAttribs.unpackId(armor, 32));
                assertFalse(InlineGlintRendering.draw(GlintMode.NONE, plainModel -> {
                    assertEquals(plain, state.entityInfo(state.getCurrentRenderedItem()));
                    return null;
                }));
                assertThrows(IllegalStateException.class, () -> InlineGlintRendering.draw(GlintMode.ITEM, item -> {
                    assertEquals(GlintMode.ITEM, state.getInlineGlint());
                    throw new IllegalStateException("failed nested model");
                }));
                assertEquals(armor, state.entityInfo(state.getCurrentRenderedItem()));
                return null;
            }));
            assertEquals(plain, state.entityInfo(state.getCurrentRenderedItem()));
        }
    }

    @Test
    void replayableCommandsPreserveTheOuterModelOnScopeExit() {
        var state = CapturedRenderingState.INSTANCE;
        try (var ignored = new CapturedStateScope()) {
            state.setInlineGlint(GlintMode.NONE);
            var recorder = new RecordingStateRecorder();
            state.setStateRecorder(recorder);
            try {
                InlineGlintRendering.draw(GlintMode.ENTITY, model -> {
                    state.pushCurrentEntityAndItem();
                    try {
                        state.setInlineGlint(GlintMode.ITEM);
                    } finally {
                        state.popCurrentEntityAndItem();
                    }
                    assertEquals(GlintMode.ENTITY, state.getInlineGlint());
                    return null;
                });
                assertEquals(List.of("inlineGlint(ENTITY)", "entityScope(true)", "inlineGlint(ITEM)",
                    "entityScope(false)", "inlineGlint(NONE)"), recorder.events);
            } finally {
                state.setStateRecorder(null);
            }
        }
    }

    @Test
    void nestedPerspectiveCannotEnableWorldGlintOnAGuiModel() {
        ItemPackRendering.withPerspective(TransformType.FIRST_PERSON_LEFT_HAND, EnumHandSide.RIGHT, () -> {
            assertFalse(ItemPackRendering.guiPerspective());
            ItemPackRendering.withPerspective(TransformType.GUI, EnumHandSide.RIGHT, () ->
                ItemPackRendering.withPerspective(TransformType.NONE, EnumHandSide.RIGHT,
                    () -> assertTrue(ItemPackRendering.guiPerspective())));
            assertFalse(ItemPackRendering.guiPerspective());
        });
    }
}
