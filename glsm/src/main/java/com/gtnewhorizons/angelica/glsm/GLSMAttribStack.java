package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.stacks.BooleanStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.CowDispatch;
import com.gtnewhorizons.angelica.glsm.stacks.CowStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.RetainedState;
import com.gtnewhorizons.angelica.glsm.stacks.TextureBindingStack;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL45;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.CLIENT_ATTRIB_STACK_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_ATTRIB_STACK_DEPTH;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.RETAINED_SLOT;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.applyHintState;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.applyPointState;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.applyPolygonOffset;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.applyRetainedChanges;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.glUseProgram;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.lineWidthMax;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.lineWidthMin;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.programLifetimeGeneration;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.restorePixelStore;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMAttribStack {

    private static final int SAVED_RESTART = 1;
    private static final int SAVED_FIXED_RESTART = 2;

    private GLSMAttribStack() {}

    public static void glPushClientAttrib(int mask) {
        rejectExitCapture();
        final int slot = ctx().clientAttribStackPointer;
        if (slot >= CLIENT_ATTRIB_STACK_DEPTH) {
            recordError(GL11.GL_STACK_OVERFLOW);
            return;
        }
        ctx().vaos.saveClientArrays(slot, mask, ctx().boundVAO, ctx().boundVBO);
        ctx().clientAttribSavedTextureUnit[slot] = ctx().clientActiveTextureUnit;
        ctx().clientAttribSavedVertexFlags[slot] = ShaderManager.getInstance().getCurrentVertexFlags();
        if ((mask & GL11.GL_CLIENT_VERTEX_ARRAY_BIT) != 0) {
            final GLContextState glCtx = ctx();
            glCtx.clientAttribSavedRestart[slot] = (glCtx.primitiveRestartState.isEnabled() ? SAVED_RESTART : 0)
                | (glCtx.primitiveRestartFixedIndexState.isEnabled() ? SAVED_FIXED_RESTART : 0);
            glCtx.clientAttribSavedRestartIndex[slot] = glCtx.primitiveRestartIndex;
        }
        if ((mask & GL11.GL_CLIENT_PIXEL_STORE_BIT) != 0) {
            ctx().clientAttribSavedPixelUnpack[slot] = ctx().pixelUnpackState;
            ctx().clientAttribSavedPixelPack[slot] = ctx().pixelPackState;
        }
        ctx().clientAttribStackPointer = slot + 1;
    }

    public static void glPopClientAttrib() {
        rejectExitCapture();
        if (ctx().clientAttribStackPointer == 0) {
            recordError(GL11.GL_STACK_UNDERFLOW);
            return;
        }
        final int slot = --ctx().clientAttribStackPointer;
        final int mask = ctx().vaos.savedClientAttribMask(slot);
        if ((mask & GL11.GL_CLIENT_PIXEL_STORE_BIT) != 0) {
            restorePixelStore(ctx().clientAttribSavedPixelUnpack[slot], ctx().clientAttribSavedPixelPack[slot]);
            ctx().clientAttribSavedPixelUnpack[slot] = null;
            ctx().clientAttribSavedPixelPack[slot] = null;
        }
        if ((mask & GL11.GL_CLIENT_VERTEX_ARRAY_BIT) == 0) return;
        ctx().vaos.restoreClientArrays(slot);
        ctx().clientActiveTextureUnit = ctx().clientAttribSavedTextureUnit[slot];
        ShaderManager.getInstance().setCurrentVertexFlags(ctx().clientAttribSavedVertexFlags[slot]);
        final GLContextState glCtx = ctx();
        final int restart = glCtx.clientAttribSavedRestart[slot];
        glCtx.primitiveRestartState.setEnabled((restart & SAVED_RESTART) != 0);
        glCtx.primitiveRestartFixedIndexState.setEnabled((restart & SAVED_FIXED_RESTART) != 0);
        GLSMDraws.restorePrimitiveRestartIndex(glCtx, glCtx.clientAttribSavedRestartIndex[slot]);
    }

    public static void glPushAttrib(int mask) {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPushAttrib(mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (ctx().attribDepth == MAX_ATTRIB_STACK_DEPTH) {
            recordError(GL11.GL_STACK_OVERFLOW);
            return;
        }
        GLDebug.pushGroup("pushState");
        GLStateManager.pushState(mask);
    }

    public static void glPopAttrib() {
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordPopAttrib();
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (ctx().attribDepth == 0) {
            recordError(GL11.GL_STACK_UNDERFLOW);
            return;
        }
        GLDebug.popGroup();
        ctx().poppingAttributes = true;
        GLDebug.pushGroup("popState");
        try {
            popState();
        } finally {
            GLDebug.popGroup();
            ctx().poppingAttributes = false;
        }
    }

    public static void glPushAttrib() {
        glPushAttrib(GL11.GL_ENABLE_BIT);
    }

    public static void registerModifiedState(int id) {
        registerModifiedState(ctx(), id);
    }

    public static void registerModifiedState(GLContextState c, int id) {
        if (c.attribDepth > 0) {
            final int depth = c.attribDepth - 1;
            c.modifiedIds[depth][c.modifiedCount[depth]++] = id;
        }
    }

    public static int pushState(StateSet set) {
        return GLStateManager.pushState(set);
    }

    public static void pushState(int mask) {
        GLStateManager.pushState(mask);
    }

    public static void popStateTo(int depth) {
        GLStateManager.popStateTo(depth);
    }

    public static void popState() {
        GLStateManager.popState();
    }

    public static void retainModifiedState(int depth, RetainedState out) {
            final GLContextState glCtx = ctx();
            if (depth < 0 || depth != glCtx.attribDepth - 1) {
                throw new IllegalStateException("retainModifiedState: depth " + depth + " is not the open push (attrib depth " + glCtx.attribDepth + ")");
            }
            glCtx.retainedOwner = out;
            final int count = glCtx.modifiedCount[depth];
            final int[] ids = glCtx.modifiedIds[depth];
            final CowStateStack<?>[] stackById = glCtx.stackById;
            out.ensureCapacity(count);
            int retainedCount = 0;
            for (int i = 0; i < count; i++) {
                final int id = ids[i];
                if (GLStateManager.isIndexedBlendHeld(glCtx, stackById[id])) continue;
                stackById[id].captureSlot(RETAINED_SLOT);
                out.ids[retainedCount++] = id;
            }
            out.count = retainedCount;
            out.program = glCtx.activeProgram;
            out.programGen = programLifetimeGeneration;
        }

    public static void applyRetainedState(RetainedState in) {
        rejectExitCapture();
            final GLContextState glCtx = ctx();
            if (glCtx.retainedOwner != in) return;
            final CowStateStack<?>[] stackById = glCtx.stackById;
            final byte[] kindById = glCtx.kindById;
            final int[] ids = in.ids;
            final int count = in.count;
            int first = 0;
            while (first < count && !CowDispatch.slotChanged(kindById[ids[first]], stackById[ids[first]], RETAINED_SLOT)) first++;
            if (first < count) applyRetainedChanges(glCtx, in, first);
            if (in.program != glCtx.activeProgram && (in.program == 0 || in.programGen == programLifetimeGeneration)) {
                glUseProgram(in.program);
            }
        }

    public static void replayStateToBackend() {
        rejectExitCapture();
            final GLContextState glCtx = ctx();
            glCtx.invalidateModelDrawInputs();

        final var booleanStates = glCtx.allBooleanStates;
        final var booleanStateCount = booleanStates.size();
        final Object[] booleanStateArray = booleanStates.elements();
        for (int i = 0; i < booleanStateCount; i++) {
            ((BooleanStateStack) booleanStateArray[i]).applyToBackend();
            }

            replayTextureBindingsToBackend(glCtx);
            RENDER_BACKEND.bindVertexArray(glCtx.boundVAO != 0 ? glCtx.boundVAO : glCtx.defaultVAO);
            RENDER_BACKEND.bindBuffer(GL15.GL_ARRAY_BUFFER, glCtx.boundVBO);
            GLSMCurrentAttribs.replayGenericCurrent(glCtx);
            RENDER_BACKEND.useProgram(glCtx.activeProgram);
            glCtx.setEffectiveProgram(glCtx.activeProgram);
            glCtx.ffp.invalidateProgram();
            if (glCtx.provokingVertex != GL32.GL_LAST_VERTEX_CONVENTION) GLSMDraws.issueProvokingVertex(glCtx);
            if (glCtx.primitiveRestartIndex != 0) RENDER_BACKEND.primitiveRestartIndex(glCtx.primitiveRestartIndex);
            if (glCtx.primitiveRestartState.isEnabled()) glCtx.primitiveRestartState.applyToBackend();
            if (glCtx.primitiveRestartFixedIndexState.isEnabled()) glCtx.primitiveRestartFixedIndexState.applyToBackend();

            RENDER_BACKEND.depthFunc(glCtx.depthState.getFunc());
            RENDER_BACKEND.depthMask(glCtx.depthState.isMaskEnabled());
            RENDER_BACKEND.clearDepth(glCtx.depthState.getClearValue());

            GLStateManager.issueBlendFunc(glCtx.blendState);
            GLSMBlend.replayBufferBlendFuncs(glCtx);
            GLSMEnable.replayBufferBlendEnables(glCtx);
            RENDER_BACKEND.blendEquationSeparate(glCtx.blendState.getEquationRgb(), glCtx.blendState.getEquationAlpha());
            RENDER_BACKEND.blendColor(glCtx.blendState.getBlendColorR(), glCtx.blendState.getBlendColorG(), glCtx.blendState.getBlendColorB(), glCtx.blendState.getBlendColorA());
            GLSMBlend.replayBufferBlendEquations(glCtx);
            GLSMBlend.restoreColorMasks(glCtx);
            RENDER_BACKEND.clearColor(glCtx.clearColor.getRed(), glCtx.clearColor.getGreen(), glCtx.clearColor.getBlue(), glCtx.clearColor.getAlpha());
            RENDER_BACKEND.logicOp(glCtx.logicOpMode.getValue());

            RENDER_BACKEND.stencilFuncSeparate(GL11.GL_FRONT, glCtx.stencilState.getFuncFront(), glCtx.stencilState.getRefFront(), glCtx.stencilState.getValueMaskFront());
            RENDER_BACKEND.stencilFuncSeparate(GL11.GL_BACK, glCtx.stencilState.getFuncBack(), glCtx.stencilState.getRefBack(), glCtx.stencilState.getValueMaskBack());
            RENDER_BACKEND.stencilOpSeparate(GL11.GL_FRONT, glCtx.stencilState.getFailOpFront(), glCtx.stencilState.getZFailOpFront(), glCtx.stencilState.getZPassOpFront());
            RENDER_BACKEND.stencilOpSeparate(GL11.GL_BACK, glCtx.stencilState.getFailOpBack(), glCtx.stencilState.getZFailOpBack(), glCtx.stencilState.getZPassOpBack());
            RENDER_BACKEND.stencilMaskSeparate(GL11.GL_FRONT, glCtx.stencilState.getWriteMaskFront());
            RENDER_BACKEND.stencilMaskSeparate(GL11.GL_BACK, glCtx.stencilState.getWriteMaskBack());
            RENDER_BACKEND.clearStencil(glCtx.stencilState.getClearValue());

            replayViewportAndDepth(glCtx);
            replayScissorRects(glCtx);
            GLSMEnable.replayScissorEnables(glCtx);
            RENDER_BACKEND.lineWidth(Math.max(lineWidthMin, Math.min(lineWidthMax, glCtx.lineState.getWidth())));
            applyPointState(glCtx);
            applyHintState(glCtx);

            RENDER_BACKEND.polygonMode(GL11.GL_FRONT_AND_BACK, glCtx.polygonState.getFrontMode());
            applyPolygonOffset(glCtx);
            RENDER_BACKEND.cullFace(glCtx.polygonState.getCullFaceMode());
            RENDER_BACKEND.frontFace(glCtx.polygonState.getFrontFace());
            RENDER_BACKEND.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, glCtx.drawFramebuffer);
            RENDER_BACKEND.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, glCtx.readFramebuffer);
            GLSMFramebuffer.issueDrawBuffers(glCtx);
            RENDER_BACKEND.readBuffer(glCtx.readBuffer.getValue());
            if (glCtx.clipControl.getInt(0) != GL20.GL_LOWER_LEFT || glCtx.clipControl.getInt(1) != GL45.GL_NEGATIVE_ONE_TO_ONE) {
                RENDER_BACKEND.clipControl(glCtx.clipControl.getInt(0), glCtx.clipControl.getInt(1));
            }
            if (glCtx.clampReadColor.getValue() != GL30.GL_FIXED_ONLY) {
                RENDER_BACKEND.clampColor(GL30.GL_CLAMP_READ_COLOR, glCtx.clampReadColor.getValue());
            }
            if (glCtx.sampleMaskValue != ~0) RENDER_BACKEND.sampleMaski(0, glCtx.sampleMaskValue);
            if (glCtx.sampleCoverage.getFloat(0) != 1 || glCtx.sampleCoverage.getInt(1) != 0) {
                RENDER_BACKEND.sampleCoverage(glCtx.sampleCoverage.getFloat(0), glCtx.sampleCoverage.getInt(1) != 0);
            }
            if (glCtx.minSampleShadingValue != 0) RENDER_BACKEND.minSampleShading(glCtx.minSampleShadingValue);
            GLSMDraws.replayPatchParameters(glCtx);
        }

    static void restoreTextureBindingsToBackend(GLContextState glCtx, long unitsChanged, boolean activeUnitChanged) {
        boolean unitTouched = false;
        for (long units = unitsChanged; units != 0; units &= units - 1) {
            final int unit = Long.numberOfTrailingZeros(units);
            final int last = unit == Long.SIZE - 1 ? glCtx.maxBoundTextureUnit : unit;
            for (int i = unit; i <= last; i++) {
                final TextureBindingStack bindings = glCtx.textures.getTextureUnitBindings(i);
                final int targets = bindings.takeDirtyTargets();
                if (targets == 0) continue;
                RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + i);
                applyBoundTextures(i, bindings, targets);
                unitTouched = true;
            }
        }
        if (unitTouched || activeUnitChanged) RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + glCtx.activeTextureUnit.getValue());
    }

    private static void replayTextureBindingsToBackend(GLContextState glCtx) {
        boolean unitTouched = false;
        for (int unit = 0; unit <= glCtx.maxBoundTextureUnit; unit++) {
            final TextureBindingStack bindings = glCtx.textures.getTextureUnitBindings(unit);
            final int targets = bindings.occupiedSlots() | bindings.takeDirtyTargets();
            if (targets == 0) continue;
            RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + unit);
            applyBoundTextures(unit, bindings, targets);
            unitTouched = true;
        }
        if (unitTouched) RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + glCtx.activeTextureUnit.getValue());
    }

    private static void applyBoundTextures(int unit, TextureBindingStack bindings, int targets) {
        for (int slots = targets; slots != 0; slots &= slots - 1) {
            final int slot = Integer.numberOfTrailingZeros(slots);
            final int target = TextureTargets.target(slot);
            final int texture = bindings.getBindingAt(slot);
            RENDER_BACKEND.bindTexture(target, texture);
            GLSMTextures.notifyTextureBindSync(target, unit, texture);
        }
    }

    static void replayViewportAndDepth(GLContextState glCtx) {
        final var viewport = glCtx.viewportState;
        RENDER_BACKEND.viewport(viewport.x, viewport.y, viewport.width, viewport.height);
        RENDER_BACKEND.depthRange(viewport.depthRangeNear, viewport.depthRangeFar);
        if (!GLSMRasterizer.viewportFloatsIntegral(glCtx)) issueIndexedViewport(glCtx, 0);
        if (glCtx.viewportRects.isSplit()) {
            for (int i = 1, count = GLSMRasterizer.maxViewports(glCtx); i < count; i++) issueIndexedViewport(glCtx, i);
        }
        if (glCtx.depthRanges.isSplit()) {
            for (int i = 1, count = GLSMRasterizer.maxViewports(glCtx); i < count; i++) {
                RENDER_BACKEND.depthRangeIndexed(i, GLSMDepthStencilAlpha.depthRangeValue(glCtx, i, false),
                    GLSMDepthStencilAlpha.depthRangeValue(glCtx, i, true));
            }
        }
    }

    private static void issueIndexedViewport(GLContextState glCtx, int index) {
        RENDER_BACKEND.viewportIndexed(index, GLSMRasterizer.viewportValue(glCtx, index, 0), GLSMRasterizer.viewportValue(glCtx, index, 1),
            GLSMRasterizer.viewportValue(glCtx, index, 2), GLSMRasterizer.viewportValue(glCtx, index, 3));
    }

    static void replayScissorRects(GLContextState glCtx) {
        final var scissor = glCtx.scissorState;
        RENDER_BACKEND.scissor(scissor.x, scissor.y, scissor.width, scissor.height);
        if (glCtx.scissorRects.isSplit()) {
            for (int i = 1, count = GLSMRasterizer.maxViewports(glCtx); i < count; i++) {
                RENDER_BACKEND.scissorIndexed(i, GLSMRasterizer.scissorValue(glCtx, i, 0), GLSMRasterizer.scissorValue(glCtx, i, 1),
                    GLSMRasterizer.scissorValue(glCtx, i, 2), GLSMRasterizer.scissorValue(glCtx, i, 3));
            }
        }
    }

    public static boolean isPoppingAttributes() {
            return ctx().poppingAttributes;
        }

    public static int getAttribDepth() {
            return ctx().attribDepth;
        }
}
