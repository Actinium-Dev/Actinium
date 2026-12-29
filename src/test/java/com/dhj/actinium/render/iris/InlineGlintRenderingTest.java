package com.dhj.actinium.render.iris;

import com.dhj.actinium.resourcepack.item.ItemPackRendering;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.CapturedStateScope;
import net.coderbot.iris.uniforms.GlintMode;
import net.coderbot.iris.uniforms.RecordingStateRecorder;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.util.EnumHandSide;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InlineGlintRenderingTest {
    @Test
    void nestedDrawsRestoreTheOuterProjectionAndKeepMaterialIds() {
        var state = CapturedRenderingState.INSTANCE;
        try (var ignored = new CapturedStateScope()) {
            state.setCurrentEntityAndItem(50021, -1);
            state.setCurrentBlockEntity(41000);
            state.setInlineGlint(GlintMode.NONE);
            long plain = state.entityInfo(state.getCurrentRenderedItem());
            assertTrue(InlineGlintRendering.draw(GlintMode.ARMOR, () -> {
                long armor = state.entityInfo(state.getCurrentRenderedItem());
                assertEquals(GlintMode.ARMOR, GlintMode.fromEntityInfo(armor));
                assertEquals(50021, InstancedAttribs.unpackId(armor, 0));
                assertEquals(41000, InstancedAttribs.unpackId(armor, 16));
                assertEquals(-1, InstancedAttribs.unpackId(armor, 32));
                assertFalse(InlineGlintRendering.draw(GlintMode.NONE,
                    () -> assertEquals(plain, state.entityInfo(state.getCurrentRenderedItem()))));
                assertThrows(IllegalStateException.class, () -> InlineGlintRendering.draw(GlintMode.ITEM, () -> {
                    assertEquals(GlintMode.ITEM, state.getInlineGlint());
                    throw new IllegalStateException("failed nested model");
                }));
                assertEquals(armor, state.entityInfo(state.getCurrentRenderedItem()));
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
                InlineGlintRendering.draw(GlintMode.ENTITY, () -> {
                    state.pushCurrentEntityAndItem();
                    try {
                        state.setInlineGlint(GlintMode.ITEM);
                    } finally {
                        state.popCurrentEntityAndItem();
                    }
                    assertEquals(GlintMode.ENTITY, state.getInlineGlint());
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
