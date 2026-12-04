package com.dhj.actinium.compat.dragoncore;

import com.dhj.actinium.render.BufferBuilderStreamingDrawer;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.recording.ImmediateModeRecorder;
import com.gtnewhorizons.angelica.glsm.stacks.TextureBindingStack;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GLContext;

import java.nio.ByteBuffer;

/** Reads trusted GLSM state and submits runs while restoring the native state at each drain. */
public final class NativeFontGeometryImpl implements FontGeometrySubmitter, FontGeometryStateReader {
    private NativeFontGeometryImpl() {
    }

    /** Creates render-thread-local storage without initializing GL until capture is considered. */
    public static DragonCoreFontSession createSession() {
        NativeFontGeometryImpl nativeGeometry = new NativeFontGeometryImpl();
        OrderedFontGeometry geometry = new OrderedFontGeometryImpl(ByteBuffer.allocateDirect(80 * 1024), nativeGeometry);
        return new DragonCoreFontSessionImpl(geometry, NativeFontGeometryImpl::canCapture, nativeGeometry);
    }

    private static boolean canCapture() {
        if (!GLStateManager.isMainThread() || GLStateManager.BYPASS_CACHE || !GLStateManager.isCachingEnabled()
                || GLContext.getCapabilities() != GLStateManager.capabilities
                || !BufferBuilderStreamingDrawer.isEnabled()
                || DisplayListManager.getRecordMode() != DisplayListManager.RecordMode.NONE
                || ImmediateModeRecorder.isDrawing() || !ShaderManager.isEnabled()
                || (GLStateManager.getActiveProgram() != 0 && !ShaderManager.getInstance().isActive())) {
            return false;
        }
        GLContextState context = GLStateManager.ctx();
        TextureBindingStack texture = context.textures.getTextureUnitBindings(0);
        return context.activeTextureUnit.getValue() == 0 && texture.getTarget() == GL11.GL_TEXTURE_2D
            && !context.textures.getTexture1DStates(0).isEnabled()
            && !context.textures.getTexture3DStates(0).isEnabled()
            && !context.textures.getTextureCubeMapStates(0).isEnabled()
            && !context.textures.getTexGenSStates(0).isEnabled()
            && !context.textures.getTexGenTStates(0).isEnabled()
            && !context.textures.getTexGenRStates(0).isEnabled()
            && !context.textures.getTexGenQStates(0).isEnabled();
    }

    @Override
    public void select(OrderedFontGeometry geometry) {
        GLContextState context = GLStateManager.ctx();
        geometry.state(context.textures.getTextureUnitBindings(0).getBinding(),
            context.textures.getTextureUnitStates(0).isEnabled(), context.color.getRed(), context.color.getGreen(),
            context.color.getBlue(), context.color.getAlpha());
    }

    @Override
    public void submit(ByteBuffer vertices, int vertexCount, int texture, boolean textureEnabled,
                       float red, float green, float blue, float alpha) {
        GLContextState context = GLStateManager.ctx();
        int activeUnit = context.activeTextureUnit.getValue();
        TextureBindingStack binding = context.textures.getTextureUnitBindings(0);
        int nativeTexture = binding.getBinding();
        int nativeTarget = binding.getTarget();
        boolean nativeEnabled = context.textures.getTextureUnitStates(0).isEnabled();
        float nativeRed = context.color.getRed();
        float nativeGreen = context.color.getGreen();
        float nativeBlue = context.color.getBlue();
        float nativeAlpha = context.color.getAlpha();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            textureEnabled(textureEnabled);
            GLSMCurrentAttribs.glColor4f(red, green, blue, alpha);
            BufferBuilderStreamingDrawer.drawRaw(vertices, DefaultVertexFormats.POSITION_TEX, vertexCount, GL11.GL_QUADS, "DragonCoreFont");
        } finally {
            GLSMTextures.glBindTexture(nativeTarget == 0 ? GL11.GL_TEXTURE_2D : nativeTarget, nativeTexture);
            textureEnabled(nativeEnabled);
            GLSMCurrentAttribs.glColor4f(nativeRed, nativeGreen, nativeBlue, nativeAlpha);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + activeUnit);
        }
    }

    private static void textureEnabled(boolean enabled) {
        if (enabled) GLStateManager.glEnable(GL11.GL_TEXTURE_2D);
        else GLStateManager.glDisable(GL11.GL_TEXTURE_2D);
    }
}
