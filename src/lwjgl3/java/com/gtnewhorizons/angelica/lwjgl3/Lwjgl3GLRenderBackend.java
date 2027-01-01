package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.DepthEcho;
import com.gtnewhorizons.angelica.glsm.DepthPeel;
import com.gtnewhorizons.angelica.glsm.GLESCaps;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.DebugMessageHandler;
import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.backend.WindowBackends;
import com.gtnewhorizons.angelica.glsm.shader.SpirvShaderTranslator;
import com.gtnewhorizons.angelica.glsm.states.Color4;
import com.gtnewhorizons.angelica.glsm.streaming.GlGpuCubeInstancesImpl;
import com.gtnewhorizons.angelica.glsm.streaming.GlSharedCubeInstancesImpl;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeInstances;
import com.gtnewhorizons.angelica.glsm.texture.ProxyTexture;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import org.lwjgl.opengl.ARBClearTexture;
import org.lwjgl.opengl.ARBParallelShaderCompile;
import org.lwjgl.opengl.ARBPolygonOffsetClamp;
import org.lwjgl.opengl.ARBTextureBufferObject;
import org.lwjgl.opengl.DrawableGL;
import org.lwjgl.opengl.EXTDirectStateAccess;
import org.lwjgl.opengl.EXTPolygonOffsetClamp;
import org.lwjgl.opengl.EXTShaderImageLoadStore;
import org.lwjgl.opengl.EXTTextureBufferObject;
import org.lwjgl.opengl.GL;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL40C;
import org.lwjgl.opengl.GL41C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.opengl.GL46C;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.opengl.GLDebugMessageCallback;
import org.lwjgl.opengl.KHRParallelShaderCompile;
import org.lwjgl.opengl.ARBBaseInstance;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Pointer;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.ShortBuffer;
import java.util.List;
import java.util.Locale;

/**
 * LWJGL3 GL implementation of {@link RenderBackend}.
 *
 * NOTE: This is _not_ redirected by lwjgl3ify at runtime and targets lwjgl3 directly
 */
public final class Lwjgl3GLRenderBackend extends RenderBackend {
    @Override
    public boolean isAnisotropicSupported() {
        return caps != null && (caps.GL_EXT_texture_filter_anisotropic || caps.GL_ARB_texture_filter_anisotropic);
    }

    private boolean gpuCubeSupportKnown;
    private boolean gpuCubeSupported;

    @Override
    public boolean supportsGpuCubeData() {
        if (!gpuCubeSupportKnown) {
            gpuCubeSupported = GlSharedCubeInstancesImpl.isSupported(this) || GlGpuCubeInstancesImpl.isSupported(this);
            gpuCubeSupportKnown = true;
        }
        return gpuCubeSupported;
    }

    @Override
    public GpuCubeInstances createGpuCubeInstances() {
        if (GlSharedCubeInstancesImpl.isSupported(this)) return new GlSharedCubeInstancesImpl(this);
        return supportsGpuCubeData() ? new GlGpuCubeInstancesImpl(this) : null;
    }

    @Override
    public long getInteger64Indexed(int pname, int index) {
        return GL32C.glGetInteger64i(pname, index);
    }

    @Override
    public long getInteger64(int pname) {
        return GL32C.glGetInteger64(pname);
    }
    @Override
    public boolean isEnabledIndexed(int cap, int index) {
        return GL30C.glIsEnabledi(cap, index);
    }
    private GLCapabilities caps;
    private GlesFunctions gles;
    private GLDebugMessageCallback debugCallback;
    private GLDebugMessageCallback appDebugCallback;
    private boolean debugOutputActive;
    private boolean amdShaderSourceWorkaround;

    @Override
    public void init() {
        caps = GL.getCapabilities();
        gles = RenderSystem.isGLES() ? new GlesFunctions() : null;
        gpuCubeSupportKnown = false;
        // The Windows AMD driver truncates the source string LWJGL passes as a CharSequence;
        // handing it a null-terminated byte buffer through the raw entry point avoids that.
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            final String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
            if (vendor != null) {
                final String normalizedVendor = vendor.toLowerCase(Locale.ROOT);
                amdShaderSourceWorkaround = normalizedVendor.startsWith("amd")
                    || normalizedVendor.startsWith("ati technologies")
                    || normalizedVendor.startsWith("advanced micro devices");
            }
        }
    }

    @Override
    public void shutdown() {
        stopFileDrop();
        gles = null;
    }

    @Override
    public boolean supportsFileDrop() {
        return WindowBackends.get().supportsFileDrop();
    }

    @Override
    public void startFileDrop() {
        WindowBackends.get().startFileDrop();
    }

    @Override
    public void stopFileDrop() {
        WindowBackends.get().stopFileDrop();
    }

    @Override
    public List<String> pollDroppedFiles() {
        return WindowBackends.get().pollDroppedFiles();
    }

    @Override
    public boolean isAvailable() {
        try {
            Class.forName("org.lwjgl.opengl.GL31C");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Override
    public String getName() {
        return "OpenGL (LWJGL3)";
    }

    @Override
    public boolean hasContext() {
        try {
            if (GL.getCapabilities() == null) {
                return false;
            }
            return WindowBackends.get().currentContextHandle() != 0L;
        } catch (IllegalStateException | UnsatisfiedLinkError e) {
            return false;
        }
    }

    @Override
    public boolean isCurrent() {
        return hasContext();
    }

    @Override
    public int getPriority() { return 50; }

    @Override
    public int getMinGLSLVersion() {return 330;}

    @Override
    public void flush() {GL11C.glFlush();}

    @Override
    public void finish() {GL11C.glFinish();}

    private static boolean capAllowed(int cap) {
        if (RenderSystem.isGLES()) return GLESCaps.isCapAllowed(cap, true, RenderSystem.hasClipCullDistance());
        return !RenderSystem.isRasterCapabilityEmulated(cap);
    }

    @Override
    public void enable(int cap) {
        if (!capAllowed(cap)) return;
        GL11C.glEnable(cap);
    }

    @Override
    public void enablei(int cap, int index) {
        if (!capAllowed(cap)) return;
        GL30C.glEnablei(cap, index);
    }

    @Override
    public void disable(int cap) {
        if (!capAllowed(cap)) return;
        GL11C.glDisable(cap);
    }

    @Override
    public void disablei(int cap, int index) {
        if (!capAllowed(cap)) return;
        GL30C.glDisablei(cap, index);
    }

    @Override
    public void blendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        if (gles != null) JNI.callV(buf, srcRGB, dstRGB, srcAlpha, dstAlpha, gles.blendFuncSeparatei);
        else GL40C.glBlendFuncSeparatei(buf, srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    @Override
    public void blendFunc(int sfactor, int dfactor) {
        GL11C.glBlendFunc(sfactor, dfactor);
    }

    @Override
    public void blendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        GL14C.glBlendFuncSeparate(srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    @Override
    public void blendEquation(int mode) {
        GL14C.glBlendEquation(mode);
    }

    @Override
    public void blendEquationSeparate(int modeRGB, int modeAlpha) {
        GL20C.glBlendEquationSeparate(modeRGB, modeAlpha);
    }

    @Override
    public void blendColor(float red, float green, float blue, float alpha) {
        GL14C.glBlendColor(red, green, blue, alpha);
    }

    @Override
    public void depthFunc(int func) {
        GL11C.glDepthFunc(func);
    }

    @Override
    public void depthMask(boolean flag) {
        GL11C.glDepthMask(flag);
    }

    @Override
    public void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        GL11C.glColorMask(red, green, blue, alpha);
    }

    @Override
    public void cullFace(int mode) {
        GL11C.glCullFace(mode);
    }

    @Override
    public void frontFace(int mode) {
        GL11C.glFrontFace(mode);
    }

    @Override
    public void polygonMode(int face, int mode) {
        if (gles == null) GL11C.glPolygonMode(face, mode);
    }

    @Override
    public void polygonOffset(float factor, float units) {
        GL11C.glPolygonOffset(factor, units);
    }

    @Override
    public void polygonOffsetClamp(float factor, float units, float clamp) {
        if (caps == null) {
            super.polygonOffsetClamp(factor, units, clamp);
        } else if (caps.OpenGL46) {
            GL46C.glPolygonOffsetClamp(factor, units, clamp);
        } else if (caps.GL_ARB_polygon_offset_clamp) {
            ARBPolygonOffsetClamp.glPolygonOffsetClamp(factor, units, clamp);
        } else if (caps.GL_EXT_polygon_offset_clamp) {
            EXTPolygonOffsetClamp.glPolygonOffsetClampEXT(factor, units, clamp);
        } else {
            super.polygonOffsetClamp(factor, units, clamp);
        }
    }

    @Override
    public void stencilFunc(int func, int ref, int mask) {
        GL11C.glStencilFunc(func, ref, mask);
    }

    @Override
    public void stencilOp(int sfail, int dpfail, int dppass) {
        GL11C.glStencilOp(sfail, dpfail, dppass);
    }

    @Override
    public void stencilMask(int mask) {
        GL11C.glStencilMask(mask);
    }

    @Override
    public void stencilFuncSeparate(int face, int func, int ref, int mask) {
        GL20C.glStencilFuncSeparate(face, func, ref, mask);
    }

    @Override
    public void stencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        GL20C.glStencilOpSeparate(face, sfail, dpfail, dppass);
    }

    @Override
    public void stencilMaskSeparate(int face, int mask) {
        GL20C.glStencilMaskSeparate(face, mask);
    }

    @Override
    public void viewport(int x, int y, int width, int height) {
        GL11C.glViewport(x, y, width, height);
    }

    @Override
    public void depthRange(double nearVal, double farVal) {
        if (gles != null) JNI.callV((float) nearVal, (float) farVal, gles.depthRangef);
        else GL11C.glDepthRange(nearVal, farVal);
    }

    @Override
    public void scissor(int x, int y, int width, int height) {
        GL11C.glScissor(x, y, width, height);
    }

    @Override
    public void clearColor(float red, float green, float blue, float alpha) {
        GL11C.glClearColor(red, green, blue, alpha);
    }

    @Override
    public void clearDepth(double depth) {
        if (gles != null) JNI.callV((float) depth, gles.clearDepthf);
        else GL11C.glClearDepth(depth);
    }

    @Override
    public void clearStencil(int s) {
        GL11C.glClearStencil(s);
    }

    @Override
    public void clearColorBuffers(int[] types, float red, float green, float blue, float alpha) {
        try (var stack = MemoryStack.stackPush()) {
            for (int slot = 0; slot < types.length; slot++) {
                switch (types[slot]) {
                    case GL11C.GL_INT -> GL30C.glClearBufferiv(GL11C.GL_COLOR, slot, stack.ints((int) red, (int) green, (int) blue, (int) alpha));
                    case GL11C.GL_UNSIGNED_INT -> GL30C.glClearBufferuiv(GL11C.GL_COLOR, slot, stack.ints(
                        unsignedClearValue(red), unsignedClearValue(green), unsignedClearValue(blue), unsignedClearValue(alpha)));
                    default -> GL30C.glClearBufferfv(GL11C.GL_COLOR, slot, stack.floats(red, green, blue, alpha));
                }
            }
        }
    }

    @Override
    public void clear(int mask) {
        if (gles != null && (mask & GL11C.GL_COLOR_BUFFER_BIT) != 0 && GLStateManager.isCachingEnabled()
            && clearUnclampedColor(GLStateManager.ctx().clearColor)) {
            mask &= ~GL11C.GL_COLOR_BUFFER_BIT;
            if (mask == 0) return;
        }
        GL11C.glClear(mask);
    }

    private static boolean clearUnclampedColor(Color4 color) {
        float red = color.getRed(), green = color.getGreen(), blue = color.getBlue(), alpha = color.getAlpha();
        if (red == Color4.clamp01(red) && green == Color4.clamp01(green)
            && blue == Color4.clamp01(blue) && alpha == Color4.clamp01(alpha)) return false;
        int target = GL30C.GL_DRAW_FRAMEBUFFER;
        if (GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING) == 0
            || GL30C.glCheckFramebufferStatus(target) != GL30C.GL_FRAMEBUFFER_COMPLETE) return false;

        // ES clamps glClearColor at assignment, even for floating-point attachments.
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer value = stack.floats(red, green, blue, alpha);
            int count = GL11C.glGetInteger(GL20C.GL_MAX_DRAW_BUFFERS);
            for (int slot = 0; slot < count; slot++) {
                int attachment = GL11C.glGetInteger(GL20C.GL_DRAW_BUFFER0 + slot);
                if (attachment == GL11C.GL_NONE || GL30C.glGetFramebufferAttachmentParameteri(target, attachment,
                    GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == GL11C.GL_NONE) continue;
                int type = GL30C.glGetFramebufferAttachmentParameteri(target, attachment, GL30C.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE);
                if (type != GL11C.GL_INT && type != GL11C.GL_UNSIGNED_INT) {
                    GL30C.glClearBufferfv(GL11C.GL_COLOR, slot, value);
                }
            }
        }
        return true;
    }

    @Override
    public void lineWidth(float width) {
        GL11C.glLineWidth(width);
    }

    @Override
    public void pointSize(float size) {
        if (gles == null) GL11C.glPointSize(size);
    }

    @Override
    public void logicOp(int opcode) {
        if (gles == null) GL11C.glLogicOp(opcode);
    }

    @Override
    public void hint(int target, int mode) {
        if (gles == null || target == GL20C.GL_FRAGMENT_SHADER_DERIVATIVE_HINT || target == GL14.GL_GENERATE_MIPMAP_HINT) {
            GL11C.glHint(target, mode);
        }
    }

    @Override
    public void drawArrays(int mode, int first, int count) {
        submitOpenGLDraw(() -> GL11C.glDrawArrays(mode, first, count));
    }

    @Override
    public void drawElements(int mode, int count, int type, long indices) {
        // Only peeling and depth capture need a replayable draw. Avoid allocating a closure per model part.
        if (DepthPeel.active() || DepthEcho.armed()) {
            submitOpenGLDraw(() -> GL11C.glDrawElements(mode, count, type, indices));
        } else {
            GL11C.glDrawElements(mode, count, type, indices);
        }
    }

    @Override
    public void drawElements(int mode, ByteBuffer indices) {
        submitOpenGLDraw(() -> GL11C.glDrawElements(mode, indices));
    }

    @Override
    public void drawElements(int mode, IntBuffer indices) {
        submitOpenGLDraw(() -> GL11C.glDrawElements(mode, indices));
    }

    @Override
    public void drawElements(int mode, ShortBuffer indices) {
        submitOpenGLDraw(() -> GL11C.glDrawElements(mode, indices));
    }

    @Override
    public void drawElements(int mode, int count, int type, ByteBuffer indices) {
        submitOpenGLDraw(() -> GL11C.glDrawElements(mode, count, type, MemoryUtilities.memAddress(indices)));
    }

    @Override
    public void drawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        submitOpenGLDraw(() -> GL31C.glDrawElementsInstanced(mode, count, type, indices, primcount));
    }

    @Override
    public boolean supportsInstancedDrawing() {
        return gles != null || GL.getCapabilities().OpenGL33;
    }

    @Override
    public void drawArraysInstanced(int mode, int first, int count, int primcount) {
        submitOpenGLDraw(() -> GL31C.glDrawArraysInstanced(mode, first, count, primcount));
    }

    @Override
    public void provokingVertex(int provokeMode) {
        if (gles == null) GL32C.glProvokingVertex(provokeMode);
    }

    @Override
    public void multiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        if (gles == null || IndirectMultidraw.supported()) {
            submitOpenGLDraw(() -> IndirectMultidraw.draw(mode, type, indirect, drawcount, stride));
            return;
        }
        int step = stride == 0 ? 5 * Integer.BYTES : stride;
        submitOpenGLDraw(() -> {
            for (int i = 0; i < drawcount; i++) {
                JNI.callPV(mode, type, indirect + (long) i * step, gles.drawElementsIndirect);
            }
        });
    }

    @Override
    public void multiDrawArraysIndirect(int mode, long indirect, int drawcount, int stride) {
        if (gles == null) {
            submitOpenGLDraw(() -> GL43C.glMultiDrawArraysIndirect(mode, indirect, drawcount, stride));
            return;
        }
        int step = stride == 0 ? 4 * Integer.BYTES : stride;
        submitOpenGLDraw(() -> {
            for (int i = 0; i < drawcount; i++) {
                JNI.callPV(mode, indirect + (long) i * step, gles.drawArraysIndirect);
            }
        });
    }

    @Override
    public void copyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        GL31C.glCopyBufferSubData(readTarget, writeTarget, readOffset, writeOffset, size);
    }

    @Override
    public void drawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        submitOpenGLDraw(() -> GL32C.glDrawElementsBaseVertex(mode, count, type, indices, baseVertex));
    }

    @Override
    public void multiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        if (gles == null) {
            submitOpenGLDraw(() -> GL32C.nglMultiDrawElementsBaseVertex(mode, pCount, type, pIndices, drawcount, pBaseVertex));
            return;
        }
        submitOpenGLDraw(() -> {
            for (int i = 0; i < drawcount; i++) {
                long offset = (long) i * Integer.BYTES;
                int count = MemoryUtilities.memGetInt(pCount + offset);
                if (count == 0) continue;
                long indices = MemoryUtilities.memGetAddress(pIndices + (long) i * Pointer.POINTER_SIZE);
                GL32C.glDrawElementsBaseVertex(mode, count, type, indices, MemoryUtilities.memGetInt(pBaseVertex + offset));
            }
        });
    }

    @Override
    public void multiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        if (gles == null) {
            submitOpenGLDraw(() -> GL14C.glMultiDrawArrays(mode, firsts, counts));
            return;
        }
        if (counts.remaining() < firsts.remaining()) throw new IllegalArgumentException("Missing draw counts");
        submitOpenGLDraw(() -> {
            for (int i = 0; i < firsts.remaining(); i++) {
                GL11C.glDrawArrays(mode, firsts.get(firsts.position() + i), counts.get(counts.position() + i));
            }
        });
    }

    @Override
    public void multiDrawArrays(int mode, int[] firsts, int[] counts) {
        if (gles != null) multiDrawArrays(mode, IntBuffer.wrap(firsts), IntBuffer.wrap(counts));
        else submitOpenGLDraw(() -> GL14C.glMultiDrawArrays(mode, firsts, counts));
    }

    @Override
    public void primitiveRestartIndex(int index) {
        if (gles == null) GL31C.glPrimitiveRestartIndex(index);
    }

    @Override
    public void pointParameterf(int pname, float param) {
        if (gles == null) GL14C.glPointParameterf(pname, param);
    }

    @Override
    public void pointParameteri(int pname, int param) {
        if (gles == null) GL14C.glPointParameteri(pname, param);
    }

    @Override
    public void drawBuffer(int mode) {
        if (gles != null) GL20C.glDrawBuffers(mode);
        else GL11C.glDrawBuffer(mode);
    }

    @Override
    public void dispatchCompute(int numGroupsX, int numGroupsY, int numGroupsZ) {
        if (gles != null) JNI.callV(numGroupsX, numGroupsY, numGroupsZ, gles.dispatchCompute);
        else GL43C.glDispatchCompute(numGroupsX, numGroupsY, numGroupsZ);
    }

    @Override
    public void dispatchComputeIndirect(long offset) {
        if (gles != null) JNI.callPV(offset, gles.dispatchComputeIndirect);
        else GL43C.glDispatchComputeIndirect(offset);
    }

    @Override
    public int genTextures() {
        return GL11C.glGenTextures();
    }

    @Override
    public void genTextures(IntBuffer textures) {
        GL11C.glGenTextures(textures);
    }

    @Override
    public void deleteTextures(int texture) {
        GL11C.glDeleteTextures(texture);
    }

    private static ProxyTexture proxyTexture() {
        GLContextState context = GLStateManager.ctx();
        if (context.proxyTexture == null) {
            context.proxyTexture = new ProxyTexture(GL11C.glGetInteger(GL11C.GL_MAX_TEXTURE_SIZE),
                GL11C.glGetInteger(GL12C.GL_MAX_3D_TEXTURE_SIZE), GL11C.glGetInteger(GL13C.GL_MAX_CUBE_MAP_TEXTURE_SIZE),
                GL11C.glGetInteger(GL30C.GL_MAX_ARRAY_TEXTURE_LAYERS));
        }
        return context.proxyTexture;
    }

    private boolean recordProxy(int target, int level, int internalFormat, int width, int height, int depth) {
        if (gles == null || !TextureInfoCache.isProxyTarget(target)) return false;
        proxyTexture().record(target, level, internalFormat, width, height, depth, true);
        return true;
    }

    private int textureTarget(int target) {
        return gles == null ? target : GlesPixelTransfer.textureTarget(target);
    }

    @Override
    public void bindTexture(int target, int texture) {
        GL11C.glBindTexture(textureTarget(target), texture);
    }

    @Override
    public void texBuffer(int target, int internalFormat, int buffer) {
        if (gles != null || caps.OpenGL31) {
            GL31C.glTexBuffer(target, internalFormat, buffer);
        } else if (caps.GL_ARB_texture_buffer_object) {
            ARBTextureBufferObject.glTexBufferARB(target, internalFormat, buffer);
        } else if (caps.GL_EXT_texture_buffer_object) {
            EXTTextureBufferObject.glTexBufferEXT(target, internalFormat, buffer);
        } else {
            super.texBuffer(target, internalFormat, buffer);
        }
    }

    @Override
    public void activeTexture(int texture) {
        GL13C.glActiveTexture(texture);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        if (gles != null) GlesPixelTransfer.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
        else GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, DoubleBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        if (gles != null) GlesPixelTransfer.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
        else GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, FloatBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        if (gles != null) GlesPixelTransfer.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
        else GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        if (gles != null) GlesPixelTransfer.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
        else GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixelBufferOffset) {
        if (recordProxy(target, level, internalFormat, width, height, 1)) return;
        if (gles != null) GlesPixelTransfer.texImage2D(target, level, internalFormat, width, height, border, format, type, pixelBufferOffset);
        else GL11C.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixelBufferOffset);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        if (gles != null) GlesPixelTransfer.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
        else GL11C.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        if (gles != null) GlesPixelTransfer.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
        else GL11C.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public void copyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        GL11C.glCopyTexSubImage2D(target, level, xoffset, yoffset, x, y, width, height);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, ByteBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, 1, 1)) return;
        if (gles != null) GlesPixelTransfer.texImage2D(GL11C.GL_TEXTURE_2D, level, internalFormat, width, 1, border, format, type, pixels);
        else GL11C.glTexImage1D(target, level, internalFormat, width, border, format, type, pixels);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, long pixelBufferOffset) {
        if (recordProxy(target, level, internalFormat, width, 1, 1)) return;
        if (gles != null) GlesPixelTransfer.texImage2D(GL11C.GL_TEXTURE_2D, level, internalFormat, width, 1, border, format, type, pixelBufferOffset);
        else GL11C.glTexImage1D(target, level, internalFormat, width, border, format, type, pixelBufferOffset);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, depth)) return;
        if (gles != null) GlesPixelTransfer.texImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
        else GL12C.glTexImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, long pixelBufferOffset) {
        if (recordProxy(target, level, internalFormat, width, height, depth)) return;
        if (gles != null) GlesPixelTransfer.texImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixelBufferOffset);
        else GL12C.glTexImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixelBufferOffset);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, IntBuffer pixels) {
        if (recordProxy(target, level, internalFormat, width, height, depth)) return;
        if (gles != null) GlesPixelTransfer.texImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
        else GL12C.glTexImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, ByteBuffer pixels) {
        if (gles != null) GlesPixelTransfer.texSubImage2D(GL11C.GL_TEXTURE_2D, level, xoffset, 0, width, 1, format, type, pixels);
        else GL11C.glTexSubImage1D(target, level, xoffset, width, format, type, pixels);
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, long pboOffset) {
        if (gles != null) GlesPixelTransfer.texSubImage2D(GL11C.GL_TEXTURE_2D, level, xoffset, 0, width, 1, format, type, pboOffset);
        else GL11C.glTexSubImage1D(target, level, xoffset, width, format, type, pboOffset);
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, long pboOffset) {
        if (gles != null) GlesPixelTransfer.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pboOffset);
        else GL11C.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pboOffset);
    }

    @Override
    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type,
            ByteBuffer pixels) {
        if (gles != null) GlesPixelTransfer.texSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
        else GL12C.glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
    }

    @Override
    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, long pboOffset) {
        if (gles != null) GlesPixelTransfer.texSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pboOffset);
        else GL12C.glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pboOffset);
    }

    @Override
    public void copyTexImage1D(int target, int level, int internalFormat, int x, int y, int width, int border) {
        if (gles != null) GL11C.glCopyTexImage2D(GL11C.GL_TEXTURE_2D, level, internalFormat, x, y, width, 1, border);
        else GL11C.glCopyTexImage1D(target, level, internalFormat, x, y, width, border);
    }

    @Override
    public void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        GL11C.glCopyTexImage2D(target, level, internalFormat, x, y, width, height, border);
    }

    @Override
    public void copyTexSubImage1D(int target, int level, int xoffset, int x, int y, int width) {
        if (gles != null) GL11C.glCopyTexSubImage2D(GL11C.GL_TEXTURE_2D, level, xoffset, 0, x, y, width, 1);
        else GL11C.glCopyTexSubImage1D(target, level, xoffset, x, y, width);
    }

    @Override
    public void copyTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        GL12C.glCopyTexSubImage3D(target, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    @Override
    public void texParameteri(int target, int pname, int param) {
        if (gles != null && pname == GL14.GL_TEXTURE_LOD_BIAS) return;
        GL11C.glTexParameteri(textureTarget(target), pname, param);
    }

    @Override
    public void texParameterf(int target, int pname, float param) {
        if (gles != null && pname == GL14.GL_TEXTURE_LOD_BIAS) return;
        GL11C.glTexParameterf(textureTarget(target), pname, param);
    }

    @Override
    public void texParameteriv(int target, int pname, IntBuffer params) {
        if (gles != null && pname == GL14.GL_TEXTURE_LOD_BIAS) return;
        if (gles != null && pname == GL33C.GL_TEXTURE_SWIZZLE_RGBA) {
            for (int i = 0; i < 4; i++) {
                texParameteri(target, GL33C.GL_TEXTURE_SWIZZLE_R + i, params.get(params.position() + i));
            }
            return;
        }
        GL11C.glTexParameteriv(textureTarget(target), pname, params);
    }

    @Override
    public void texParameterfv(int target, int pname, FloatBuffer params) {
        if (gles != null && pname == GL14.GL_TEXTURE_LOD_BIAS) return;
        if (gles != null && pname == GL33C.GL_TEXTURE_SWIZZLE_RGBA) {
            for (int i = 0; i < 4; i++) {
                texParameterf(target, GL33C.GL_TEXTURE_SWIZZLE_R + i, params.get(params.position() + i));
            }
            return;
        }
        GL11C.glTexParameterfv(textureTarget(target), pname, params);
    }

    @Override
    public int getTexParameteri(int target, int pname) {
        if (gles != null && pname == GL14.GL_TEXTURE_LOD_BIAS) return 0;
        return GL11C.glGetTexParameteri(textureTarget(target), pname);
    }

    @Override
    public float getTexParameterf(int target, int pname) {
        if (gles != null && pname == GL14.GL_TEXTURE_LOD_BIAS) return 0;
        return GL11C.glGetTexParameterf(textureTarget(target), pname);
    }

    @Override
    public int getTexLevelParameteri(int target, int level, int pname) {
        if (gles != null && TextureInfoCache.isProxyTarget(target)) {
            return proxyTexture().levelParameter(target, level, pname);
        }
        return GL11C.glGetTexLevelParameteri(textureTarget(target), level, pname);
    }

    @Override
    public void generateMipmap(int target) {
        GL30C.glGenerateMipmap(textureTarget(target));
    }

    @Override
    public void pixelStorei(int pname, int param) {
        if (gles != null && switch (pname) {
            case GL11C.GL_PACK_SWAP_BYTES, GL11C.GL_PACK_LSB_FIRST, GL11C.GL_UNPACK_SWAP_BYTES,
                 GL11C.GL_UNPACK_LSB_FIRST, GL12C.GL_PACK_IMAGE_HEIGHT, GL12C.GL_PACK_SKIP_IMAGES -> true;
            default -> false;
        }) return;
        GL11C.glPixelStorei(pname, param);
    }

    @Override
    public void pixelStoref(int pname, float param) {
        if (gles != null) pixelStorei(pname, Math.round(param));
        else GL11C.glPixelStoref(pname, param);
    }

    @Override
    public void sampleCoverage(float value, boolean invert) {
        GL13C.glSampleCoverage(value, invert);
    }

    @Override
    public int genSamplers() {
        if (gles == null) return GL33C.glGenSamplers();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer sampler = stack.mallocInt(1);
            JNI.callPV(1, MemoryUtilities.memAddress(sampler), gles.genSamplers);
            return sampler.get(0);
        }
    }

    @Override
    public void deleteSamplers(int sampler) {
        if (gles == null) {
            GL33C.glDeleteSamplers(sampler);
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            JNI.callPV(1, MemoryUtilities.memAddress(stack.ints(sampler)), gles.deleteSamplers);
        }
    }

    @Override
    public void bindSampler(int unit, int sampler) {
        if (gles != null) JNI.callV(unit, sampler, gles.bindSampler);
        else GL33C.glBindSampler(unit, sampler);
    }

    @Override
    public void samplerParameteri(int sampler, int pname, int param) {
        if (gles != null) JNI.callV(sampler, pname, param, gles.samplerParameteri);
        else GL33C.glSamplerParameteri(sampler, pname, param);
    }

    @Override
    public void samplerParameterf(int sampler, int pname, float param) {
        if (gles != null) JNI.callV(sampler, pname, param, gles.samplerParameterf);
        else GL33C.glSamplerParameterf(sampler, pname, param);
    }

    @Override
    public int genFramebuffers() {
        return GL30C.glGenFramebuffers();
    }

    @Override
    public void deleteFramebuffers(int framebuffer) {
        GL30C.glDeleteFramebuffers(framebuffer);
    }

    @Override
    public void bindFramebuffer(int target, int framebuffer) {
        GL30C.glBindFramebuffer(target, framebuffer);
    }

    @Override
    public void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        GL30C.glFramebufferTexture2D(target, attachment, textarget, texture, level);
    }

    @Override
    public void framebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        if (gles != null) GL30C.glFramebufferTexture2D(target, attachment, GL11C.GL_TEXTURE_2D, texture, level);
        else GL30C.glFramebufferTexture1D(target, attachment, textarget, texture, level);
    }

    @Override
    public void framebufferTexture3D(int target, int attachment, int textarget, int texture, int level, int zoffset) {
        if (gles != null) GL30C.glFramebufferTextureLayer(target, attachment, texture, level, zoffset);
        else GL30C.glFramebufferTexture3D(target, attachment, textarget, texture, level, zoffset);
    }

    @Override
    public void framebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        GL30C.glFramebufferTextureLayer(target, attachment, texture, level, layer);
    }

    @Override
    public void framebufferTexture(int target, int attachment, int texture, int level) {
        GL32C.glFramebufferTexture(target, attachment, texture, level);
    }

    @Override
    public int genRenderbuffers() {
        return GL30C.glGenRenderbuffers();
    }

    @Override
    public void deleteRenderbuffers(int renderbuffer) {
        GL30C.glDeleteRenderbuffers(renderbuffer);
    }

    @Override
    public void bindRenderbuffer(int target, int renderbuffer) {
        GL30C.glBindRenderbuffer(target, renderbuffer);
    }

    @Override
    public void renderbufferStorage(int target, int internalformat, int width, int height) {
        GL30C.glRenderbufferStorage(target, internalformat, width, height);
    }

    @Override
    public void renderbufferStorageMultisample(int target, int samples, int internalformat, int width, int height) {
        GL30C.glRenderbufferStorageMultisample(target, samples, internalformat, width, height);
    }

    @Override
    public void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
        GL30C.glFramebufferRenderbuffer(target, attachment, renderbuffertarget, renderbuffer);
    }

    @Override
    public int checkFramebufferStatus(int target) {
        return GL30C.glCheckFramebufferStatus(target);
    }

    @Override
    public void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        GL30C.glBlitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    @Override
    public void drawBuffers(int buffer) {
        GL20C.glDrawBuffers(buffer);
    }

    @Override
    public void drawBuffers(IntBuffer bufs) {
        GL20C.glDrawBuffers(bufs);
    }

    @Override
    public void drawBuffers(int[] bufs) {
        GL20C.glDrawBuffers(bufs);
    }

    @Override
    public void readBuffer(int mode) {
        GL11C.glReadBuffer(mode);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        if (gles != null) GlesPixelTransfer.readPixels(x, y, width, height, format, type, pixels);
        else GL11C.glReadPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        if (gles != null) GlesPixelTransfer.readPixels(x, y, width, height, format, type, pixels);
        else GL11C.glReadPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        if (gles != null) GlesPixelTransfer.readPixels(x, y, width, height, format, type, pixels);
        else GL11C.glReadPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) {
        if (gles != null) GlesPixelTransfer.readPixels(x, y, width, height, format, type, pixelBufferOffset);
        else GL11C.glReadPixels(x, y, width, height, format, type, pixelBufferOffset);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        if (gles != null) GlesPixelTransfer.getTexImage(target, level, format, type, pixels);
        else GL11C.glGetTexImage(target, level, format, type, pixels);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, IntBuffer pixels) {
        if (gles != null) GlesPixelTransfer.getTexImage(target, level, format, type, pixels);
        else GL11C.glGetTexImage(target, level, format, type, pixels);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        if (gles != null) GlesPixelTransfer.getTexImage(target, level, format, type, pixelBufferOffset);
        else GL11C.glGetTexImage(target, level, format, type, pixelBufferOffset);
    }

    @Override
    public int getFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        return GL30C.glGetFramebufferAttachmentParameteri(target, attachment, pname);
    }

    @Override
    public int createShader(int type) {
        return GL20C.glCreateShader(type);
    }

    @Override
    public void deleteShader(int shader) {
        GL20C.glDeleteShader(shader);
        if (gles != null) gles.uniformDefaults.forgetIfDeleted(shader);
    }

    @Override
    public void shaderSource(int shader, CharSequence source) {
        if (gles == null) {
            uploadSource(shader, source);
            return;
        }
        final int stage = GL20C.glGetShaderi(shader, GL20C.GL_SHADER_TYPE);
        final var translated = SpirvShaderTranslator.toGLES(source.toString(), stage, "shader_" + shader);
        uploadSource(shader, translated.source());
        gles.uniformDefaults.sourced(shader, translated.uniformDefaults());
    }

    private void uploadSource(int shader, CharSequence source) {
        if (!amdShaderSourceWorkaround) {
            GL20C.glShaderSource(shader, source);
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final ByteBuffer encodedSource = MemoryUtilities.memUTF8(source, true);
            try {
                final PointerBuffer pointers = stack.mallocPointer(1);
                pointers.put(encodedSource);
                GL20C.nglShaderSource(shader, 1, pointers.address0(), 0L);
            } finally {
                MemoryUtilities.memFree(encodedSource);
            }
        }
    }

    @Override
    public void compileShader(int shader) {
        GL20C.glCompileShader(shader);
        if (gles != null) gles.uniformDefaults.compiled(shader);
    }

    @Override
    public int createProgram() {
        return GL20C.glCreateProgram();
    }

    @Override
    public void deleteProgram(int program) {
        GL20C.glDeleteProgram(program);
        if (gles != null) gles.uniformDefaults.programDeleted(program);
    }

    @Override
    public void attachShader(int program, int shader) {
        GL20C.glAttachShader(program, shader);
    }

    @Override
    public void detachShader(int program, int shader) {
        GL20C.glDetachShader(program, shader);
        if (gles != null) gles.uniformDefaults.forgetIfDeleted(shader);
    }

    @Override
    public void linkProgram(int program) {
        if (gles != null) gles.uniformDefaults.link(program);
        else GL20C.glLinkProgram(program);
    }

    @Override
    public boolean useCompilerThreads(int count) {
        if (RenderSystem.isGLES()) return false;
        GLCapabilities current = GL.getCapabilities();
        if (current.GL_KHR_parallel_shader_compile) {
            KHRParallelShaderCompile.glMaxShaderCompilerThreadsKHR(count);
        } else if (current.GL_ARB_parallel_shader_compile) {
            ARBParallelShaderCompile.glMaxShaderCompilerThreadsARB(count);
        } else {
            return false;
        }
        return true;
    }

    @Override
    public void useProgram(int program) {
        GL20C.glUseProgram(program);
        if (gles != null) gles.uniformDefaults.programBound();
    }

    @Override
    public String getShaderInfoLog(int shader, int maxLength) {
        return GL20C.glGetShaderInfoLog(shader, maxLength);
    }

    @Override
    public void getShaderInfoLog(int shader, IntBuffer length, ByteBuffer infoLog) {
        GL20C.glGetShaderInfoLog(shader, length, infoLog);
    }

    @Override
    public void getShaderInfoLog(int shader, int[] length, ByteBuffer infoLog) {
        GL20C.glGetShaderInfoLog(shader, length, infoLog);
    }

    @Override
    public String getProgramInfoLog(int program, int maxLength) {
        return GL20C.glGetProgramInfoLog(program, maxLength);
    }

    @Override
    public void getProgramInfoLog(int program, IntBuffer length, ByteBuffer infoLog) {
        GL20C.glGetProgramInfoLog(program, length, infoLog);
    }

    @Override
    public void getProgramInfoLog(int program, int[] length, ByteBuffer infoLog) {
        GL20C.glGetProgramInfoLog(program, length, infoLog);
    }

    @Override
    public int getShaderi(int shader, int pname) {
        return GL20C.glGetShaderi(shader, pname);
    }

    @Override
    public int getProgrami(int program, int pname) {
        return GL20C.glGetProgrami(program, pname);
    }

    @Override
    public void getProgramiv(int program, int pname, IntBuffer params) {
        GL20C.glGetProgramiv(program, pname, params);
    }

    @Override
    public String getActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer size = stack.mallocInt(1);
            final IntBuffer type = stack.mallocInt(1);
            final String name = GL20C.glGetActiveUniform(program, index, maxLength, size, type);
            sizeType.put(0, size.get(0));
            sizeType.put(1, type.get(0));
            return name;
        }
    }

    @Override
    public void getActiveUniform(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        GL20C.glGetActiveUniform(program, index, length, size, type, name);
    }

    @Override
    public void getActiveUniform(int program, int index, int[] length, int[] size, int[] type, ByteBuffer name) {
        GL20C.glGetActiveUniform(program, index, length, size, type, name);
    }

    @Override
    public void getActiveAttrib(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        final String nameStr = GL20C.glGetActiveAttrib(program, index, size, type);
        if (name != null && nameStr != null) {
            final byte[] bytes = nameStr.getBytes(StandardCharsets.UTF_8);
            final int n = Math.min(bytes.length, name.remaining());
            name.put(bytes, 0, n);
            if (length != null && length.remaining() > 0) length.put(0, n);
        }
    }

    @Override
    public void getActiveAttrib(int program, int index, int[] length, int[] size, int[] type, ByteBuffer name) {
        GL20C.glGetActiveAttrib(program, index, length, size, type, name);
    }

    @Override
    public String getActiveAttrib(int program, int index, int maxLength, IntBuffer sizeType) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final IntBuffer size = stack.callocInt(1);
            final IntBuffer type = stack.callocInt(1);
            final String name = GL20C.glGetActiveAttrib(program, index, size, type);
            if (sizeType != null && sizeType.remaining() >= 2) {
                sizeType.put(0, size.get(0));
                sizeType.put(1, type.get(0));
            }
            return name;
        }
    }

    @Override
    public void bindFragDataLocation(int program, int colorNumber, CharSequence name) {
        if (gles == null) GL30C.glBindFragDataLocation(program, colorNumber, name);
    }

    @Override
    public void bindAttribLocation(int program, int index, CharSequence name) {
        GL20C.glBindAttribLocation(program, index, name);
    }

    @Override
    public int getAttribLocation(int program, CharSequence name) {
        return GL20C.glGetAttribLocation(program, name);
    }

    @Override
    public int getAttribLocation(int program, ByteBuffer name) {
        return GL20C.glGetAttribLocation(program, StandardCharsets.UTF_8.decode(name.slice()).toString().trim());
    }

    @Override
    public int getUniformLocation(int program, CharSequence name) {
        return GL20C.glGetUniformLocation(program, name);
    }

    @Override
    public int getUniformLocation(int program, ByteBuffer name) {
        return GL20C.glGetUniformLocation(program, StandardCharsets.UTF_8.decode(name.slice()).toString().trim());
    }

    @Override
    public boolean isShader(int obj) {
        return GL20C.glIsShader(obj);
    }

    @Override
    public boolean isProgram(int obj) {
        return GL20C.glIsProgram(obj);
    }

    @Override
    public boolean supportsProgramBinary() {
        return !RenderSystem.isGLES() && (caps.OpenGL41 || caps.GL_ARB_get_program_binary)
            && GL11C.glGetInteger(GL41C.GL_NUM_PROGRAM_BINARY_FORMATS) > 0;
    }

    @Override
    public void programParameteri(int program, int pname, int value) {
        GL41C.glProgramParameteri(program, pname, value);
    }

    @Override
    public void getProgramBinary(int program, IntBuffer length, IntBuffer binaryFormat, ByteBuffer binary) {
        GL41C.glGetProgramBinary(program, length, binaryFormat, binary);
    }

    @Override
    public void programBinary(int program, int binaryFormat, ByteBuffer binary) {
        GL41C.glProgramBinary(program, binaryFormat, binary);
    }

    @Override
    public void validateProgram(int program) {
        GL20C.glValidateProgram(program);
    }

    @Override
    public void getAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        GL20C.glGetAttachedShaders(program, count, shaders);
    }

    @Override
    public void getAttachedShaders(int program, int[] count, int[] shaders) {
        GL20C.glGetAttachedShaders(program, count, shaders);
    }

    @Override
    public String getShaderSource(int shader, int maxLength) {
        return GL20C.glGetShaderSource(shader, maxLength);
    }

    @Override
    public void getShaderSource(int shader, IntBuffer length, ByteBuffer source) {
        GL20C.glGetShaderSource(shader, length, source);
    }

    @Override
    public void getShaderSource(int shader, int[] length, ByteBuffer source) {
        GL20C.glGetShaderSource(shader, length, source);
    }

    @Override
    public void uniform1i(int location, int v0) {
        GL20C.glUniform1i(location, v0);
    }

    @Override
    public void uniform1ui(int location, int v0) {
        GL30C.glUniform1ui(location, v0);
    }

    @Override
    public void uniform2ui(int location, int v0, int v1) {
        GL30C.glUniform2ui(location, v0, v1);
    }

    @Override
    public void uniform3ui(int location, int v0, int v1, int v2) {
        GL30C.glUniform3ui(location, v0, v1, v2);
    }

    @Override
    public void uniform4ui(int location, int v0, int v1, int v2, int v3) {
        GL30C.glUniform4ui(location, v0, v1, v2, v3);
    }

    @Override
    public void uniform1d(int location, double v0) {
        if (gles != null) GL20C.glUniform1f(location, (float) v0);
        else GL40C.glUniform1d(location, v0);
    }

    @Override
    public void uniform1f(int location, float v0) {
        GL20C.glUniform1f(location, v0);
    }

    @Override
    public void uniform1fv(int location, FloatBuffer values) {
        GL20C.glUniform1fv(location, values);
    }

    @Override
    public void uniform1fv(int location, float[] values) {
        GL20C.glUniform1fv(location, values);
    }

    @Override
    public void uniform2f(int location, float v0, float v1) {
        GL20C.glUniform2f(location, v0, v1);
    }

    @Override
    public void uniform2i(int location, int v0, int v1) {
        GL20C.glUniform2i(location, v0, v1);
    }

    @Override
    public void uniform3f(int location, float v0, float v1, float v2) {
        GL20C.glUniform3f(location, v0, v1, v2);
    }

    @Override
    public void uniform3i(int location, int v0, int v1, int v2) {
        GL20C.glUniform3i(location, v0, v1, v2);
    }

    @Override
    public void uniform4f(int location, float v0, float v1, float v2, float v3) {
        GL20C.glUniform4f(location, v0, v1, v2, v3);
    }

    @Override
    public void uniform4i(int location, int v0, int v1, int v2, int v3) {
        GL20C.glUniform4i(location, v0, v1, v2, v3);
    }

    @Override
    public void uniform2(int location, FloatBuffer value) {
        GL20C.glUniform2fv(location, value);
    }

    @Override
    public void uniform3(int location, FloatBuffer value) {
        GL20C.glUniform3fv(location, value);
    }

    @Override
    public void uniform4(int location, FloatBuffer value) {
        GL20C.glUniform4fv(location, value);
    }

    @Override
    public void uniform1iv(int location, IntBuffer value) {
        GL20C.glUniform1iv(location, value);
    }

    @Override
    public void uniform2iv(int location, IntBuffer value) {
        GL20C.glUniform2iv(location, value);
    }

    @Override
    public void uniform3iv(int location, IntBuffer value) {
        GL20C.glUniform3iv(location, value);
    }

    @Override
    public void uniform4iv(int location, IntBuffer value) {
        GL20C.glUniform4iv(location, value);
    }

    @Override
    public void uniform3fv(int location, float[] values) {
        GL20C.glUniform3fv(location, values);
    }

    @Override
    public void uniform4fv(int location, float[] values) {
        GL20C.glUniform4fv(location, values);
    }

    @Override
    public void uniformMatrix3(int location, boolean transpose, FloatBuffer value) {
        GL20C.glUniformMatrix3fv(location, transpose, value);
    }

    @Override
    public void uniformMatrix3(int location, boolean transpose, float[] matrices) {
        GL20C.glUniformMatrix3fv(location, transpose, matrices);
    }

    @Override
    public void uniformMatrix4(int location, boolean transpose, FloatBuffer value) {
        GL20C.glUniformMatrix4fv(location, transpose, value);
    }

    @Override
    public void uniformMatrix4(int location, boolean transpose, float[] matrices) {
        GL20C.glUniformMatrix4fv(location, transpose, matrices);
    }

    @Override
    public void uniformMatrix2(int location, boolean transpose, FloatBuffer matrices) {
        GL20C.glUniformMatrix2fv(location, transpose, matrices);
    }

    @Override
    public void getUniformfv(int program, int location, FloatBuffer params) {
        GL20C.glGetUniformfv(program, location, params);
    }

    @Override
    public void getUniformiv(int program, int location, IntBuffer params) {
        GL20C.glGetUniformiv(program, location, params);
    }

    @Override
    public void vertexAttrib2f(int index, float v0, float v1) {
        GL20C.glVertexAttrib2f(index, v0, v1);
    }

    @Override
    public void vertexAttrib3f(int index, float v0, float v1, float v2) {
        GL20C.glVertexAttrib3f(index, v0, v1, v2);
    }

    @Override
    public void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        GL20C.glVertexAttrib4f(index, v0, v1, v2, v3);
    }

    @Override
    public int genBuffers() {
        return GL15C.glGenBuffers();
    }

    @Override
    public void deleteBuffers(int buffer) {
        GL15C.glDeleteBuffers(buffer);
    }

    @Override
    public void deleteBuffers(IntBuffer buffers) {
        GL15C.glDeleteBuffers(buffers);
    }

    @Override
    public void bindBuffer(int target, int buffer) {
        GL15C.glBindBuffer(target, buffer);
    }

    @Override
    public void bindBufferBase(int target, int index, int buffer) {
        GL30C.glBindBufferBase(target, index, buffer);
    }

    @Override
    public void bindBufferRange(int target, int index, int buffer, long offset, long size) {
        GL30C.glBindBufferRange(target, index, buffer, offset, size);
    }

    @Override
    public int getUniformBlockIndex(int program, CharSequence name) {
        return GL31C.glGetUniformBlockIndex(program, name);
    }

    @Override
    public int getUniformBlockIndex(int program, ByteBuffer name) {
        return GL31C.glGetUniformBlockIndex(program, name);
    }

    @Override
    public void uniformBlockBinding(int program, int blockIndex, int binding) {
        GL31C.glUniformBlockBinding(program, blockIndex, binding);
    }

    @Override
    public int getIndexedBufferBinding(int target, int index) {
        final int pname = (target == GL43C.GL_SHADER_STORAGE_BUFFER) ? GL43C.GL_SHADER_STORAGE_BUFFER_BINDING : GL31C.GL_UNIFORM_BUFFER_BINDING;
        return GL31C.glGetIntegeri(pname, index);
    }

    @Override
    public void bufferData(int target, long size, int usage) {
        GL15C.glBufferData(target, size, usage);
    }

    @Override
    public void bufferData(int target, ByteBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, FloatBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, ShortBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, IntBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, DoubleBuffer data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, int[] data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferData(int target, float[] data, int usage) {
        GL15C.glBufferData(target, data, usage);
    }

    @Override
    public void bufferSubData(int target, long offset, ByteBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, ShortBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, IntBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, FloatBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public void bufferSubData(int target, long offset, DoubleBuffer data) {
        GL15C.glBufferSubData(target, offset, data);
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access) {
        if (gles != null) return GlesBuffers.map(target, access, GlesBuffers.size(target), null);
        return GL15C.glMapBuffer(target, access);
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        if (gles != null) return GlesBuffers.map(target, access, length, old_buffer);
        return GL15C.glMapBuffer(target, access, length, old_buffer);
    }

    @Override
    public boolean unmapBuffer(int target) {
        return GL15C.glUnmapBuffer(target);
    }

    @Override
    public void bufferStorage(int target, ByteBuffer data, int flags) {
        if (gles != null) GL15C.glBufferData(target, data, GlesBuffers.usage(flags));
        else GL44C.glBufferStorage(target, data, flags);
    }

    @Override
    public void bufferStorage(int target, long size, int flags) {
        if (gles != null) GL15C.glBufferData(target, size, GlesBuffers.usage(flags));
        else GL44C.glBufferStorage(target, size, flags);
    }

    @Override
    public void getBufferSubData(int target, long offset, ByteBuffer data) {
        if (gles != null) GlesBuffers.read(target, offset, data, Byte.BYTES);
        else GL15C.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, ShortBuffer data) {
        if (gles != null) GlesBuffers.read(target, offset, data, Short.BYTES);
        else GL15C.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, IntBuffer data) {
        if (gles != null) GlesBuffers.read(target, offset, data, Integer.BYTES);
        else GL15C.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, FloatBuffer data) {
        if (gles != null) GlesBuffers.read(target, offset, data, Float.BYTES);
        else GL15C.glGetBufferSubData(target, offset, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, DoubleBuffer data) {
        if (gles != null) GlesBuffers.read(target, offset, data, Double.BYTES);
        else GL15C.glGetBufferSubData(target, offset, data);
    }

    @Override
    public int getBufferParameteri(int target, int pname) {
        return GL15C.glGetBufferParameteri(target, pname);
    }

    @Override
    public long getBoundBufferSize(int target) {
        return GL32C.glGetBufferParameteri64(target, GL15C.GL_BUFFER_SIZE);
    }

    @Override
    public boolean isBuffer(int buffer) {
        return GL15C.glIsBuffer(buffer);
    }

    @Override
    public boolean isTexture(int texture) {
        return GL11C.glIsTexture(texture);
    }

    @Override
    public boolean isFramebuffer(int framebuffer) {
        return GL30C.glIsFramebuffer(framebuffer);
    }

    @Override
    public boolean isRenderbuffer(int renderbuffer) {
        return GL30C.glIsRenderbuffer(renderbuffer);
    }

    @Override
    public boolean isSampler(int sampler) {
        return gles != null ? JNI.callZ(sampler, gles.isSampler) : GL33C.glIsSampler(sampler);
    }

    @Override
    public boolean isQuery(int query) {
        return GL15C.glIsQuery(query);
    }

    @Override
    public ByteBuffer mapBufferRange(int target, long offset, long length, int access) {
        return GL30C.glMapBufferRange(target, offset, length, access);
    }

    @Override
    public void flushMappedBufferRange(int target, long offset, long length) {
        GL30C.glFlushMappedBufferRange(target, offset, length);
    }

    @Override
    public int genVertexArrays() {
        return GL30C.glGenVertexArrays();
    }

    @Override
    public Object contextIdentity(Object token) {
        return token instanceof DrawableGL drawable ? drawable.getContext() : token;
    }

    @Override
    public long getContextHandle() {
        return WindowBackends.get().currentContextHandle();
    }

    @Override
    public void deleteVertexArrays(int array) {
        GL30C.glDeleteVertexArrays(array);
    }

    @Override
    public void bindVertexArray(int array) {
        GL30C.glBindVertexArray(array);
    }

    @Override
    public boolean isVertexArray(int array) {
        return GL30C.glIsVertexArray(array);
    }

    @Override
    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long pointer) {
        GL20C.glVertexAttribPointer(index, size, type, normalized, stride, pointer);
    }

    @Override
    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, ByteBuffer pointer) {
        GL20C.glVertexAttribPointer(index, size, type, normalized, stride, MemoryUtilities.memAddress(pointer));
    }

    @Override
    public void vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {
        GL30C.glVertexAttribIPointer(index, size, type, stride, pointer);
    }

    @Override
    public void vertexAttribIPointer(int index, int size, int type, int stride, ByteBuffer pointer) {
        GL30C.glVertexAttribIPointer(index, size, type, stride, MemoryUtilities.memAddress(pointer));
    }

    @Override
    public void enableVertexAttribArray(int index) {
        GL20C.glEnableVertexAttribArray(index);
    }

    @Override
    public void disableVertexAttribArray(int index) {
        GL20C.glDisableVertexAttribArray(index);
    }

    @Override
    public void vertexAttribDivisor(int index, int divisor) {
        if (gles != null) JNI.callV(index, divisor, gles.vertexAttribDivisor);
        else GL33C.glVertexAttribDivisor(index, divisor);
    }

    @Override
    public void bindVertexBuffer(int bindingindex, int buffer, long offset, int stride) {
        if (gles != null) JNI.callPV(bindingindex, buffer, offset, stride, gles.bindVertexBuffer);
        else GL43C.glBindVertexBuffer(bindingindex, buffer, offset, stride);
    }

    @Override
    public void vertexAttribFormat(int attribindex, int size, int type, boolean normalized, int relativeoffset) {
        if (gles != null) JNI.callV(attribindex, size, type, normalized, relativeoffset, gles.vertexAttribFormat);
        else GL43C.glVertexAttribFormat(attribindex, size, type, normalized, relativeoffset);
    }

    @Override
    public void vertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) {
        if (gles != null) JNI.callV(attribindex, size, type, relativeoffset, gles.vertexAttribIFormat);
        else GL43C.glVertexAttribIFormat(attribindex, size, type, relativeoffset);
    }

    @Override
    public void vertexAttribBinding(int attribindex, int bindingindex) {
        if (gles != null) JNI.callV(attribindex, bindingindex, gles.vertexAttribBinding);
        else GL43C.glVertexAttribBinding(attribindex, bindingindex);
    }

    @Override
    public int createTextures(int target) {
        return GL45C.glCreateTextures(target);
    }

    @Override
    public void bindTextureUnit(int unit, int texture) {
        GL45C.glBindTextureUnit(unit, texture);
    }

    @Override
    public void textureParameteri(int texture, int target, int pname, int param) {
        GL45C.glTextureParameteri(texture, pname, param);
    }

    @Override
    public void textureParameterf(int texture, int target, int pname, float param) {
        GL45C.glTextureParameterf(texture, pname, param);
    }

    @Override
    public void textureParameteriv(int texture, int target, int pname, IntBuffer params) {
        GL45C.glTextureParameteriv(texture, pname, params);
    }

    @Override
    public void texStorage2D(int target, int levels, int internalFormat, int width, int height) {
        if (gles != null) JNI.callV(target, levels, internalFormat, width, height, gles.texStorage2D);
        else GL42C.glTexStorage2D(target, levels, internalFormat, width, height);
    }

    @Override
    public void textureStorage2D(int texture, int levels, int internalFormat, int width, int height) {
        GL45C.glTextureStorage2D(texture, levels, internalFormat, width, height);
    }

    @Override
    public void texStorage1D(int target, int levels, int internalFormat, int width) {
        if (gles != null) texStorage2D(GL11C.GL_TEXTURE_2D, levels, internalFormat, width, 1);
        else GL42C.glTexStorage1D(target, levels, internalFormat, width);
    }

    @Override
    public void texParameterIiv(int target, int pname, IntBuffer params) {
        GL30C.glTexParameterIiv(textureTarget(target), pname, params);
    }

    @Override
    public void texParameterIuiv(int target, int pname, IntBuffer params) {
        GL30C.glTexParameterIuiv(textureTarget(target), pname, params);
    }

    @Override
    public void getQueryObjecti(int id, int pname, IntBuffer params) {
        if (gles != null) GL15C.glGetQueryObjectuiv(id, pname, params);
        else GL15C.glGetQueryObjectiv(id, pname, params);
    }

    @Override
    public void getVertexAttribi(int index, int pname, IntBuffer params) {
        GL20C.glGetVertexAttribiv(index, pname, params);
    }

    @Override
    public void texStorage3D(int target, int levels, int internalFormat, int width, int height, int depth) {
        if (gles != null) JNI.callV(target, levels, internalFormat, width, height, depth, gles.texStorage3D);
        else GL42C.glTexStorage3D(target, levels, internalFormat, width, height, depth);
    }

    @Override
    public void compressedTexImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, ByteBuffer pixels) {
        GL13C.glCompressedTexImage3D(target, level, internalFormat, width, height, depth, border, pixels);
    }

    @Override
    public void compressedTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, ByteBuffer pixels) {
        GL13C.glCompressedTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, pixels);
    }

    @Override
    public void getCompressedTexImage(int target, int level, ByteBuffer pixels) {
        GL13C.glGetCompressedTexImage(target, level, pixels);
    }

    @Override
    public void compressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border, ByteBuffer pixels) {
        GL13C.glCompressedTexImage2D(target, level, internalFormat, width, height, border, pixels);
    }

    @Override
    public void compressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border, int imageSize, long data) {
        GL13C.glCompressedTexImage2D(target, level, internalFormat, width, height, border, imageSize, data);
    }

    @Override
    public void textureStorage1D(int texture, int levels, int internalFormat, int width) {
        GL45C.glTextureStorage1D(texture, levels, internalFormat, width);
    }

    @Override
    public void textureStorage3D(int texture, int levels, int internalFormat, int width, int height, int depth) {
        GL45C.glTextureStorage3D(texture, levels, internalFormat, width, height, depth);
    }

    @Override
    public void generateTextureMipmap(int texture) {
        GL45C.glGenerateTextureMipmap(texture);
    }

    @Override
    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        EXTDirectStateAccess.glTextureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, pixels);
    }

    @Override
    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        EXTDirectStateAccess.glTextureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, pixels);
    }

    @Override
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        GL45C.glTextureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        GL45C.glTextureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    @Override
    public int createFramebuffers() {
        return GL45C.glCreateFramebuffers();
    }

    @Override
    public void namedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        GL45C.glNamedFramebufferTexture(framebuffer, attachment, texture, level);
    }

    @Override
    public void namedFramebufferTextureLayer(int framebuffer, int attachment, int texture, int level, int layer) {
        GL45C.glNamedFramebufferTextureLayer(framebuffer, attachment, texture, level, layer);
    }

    @Override
    public void namedFramebufferRenderbuffer(int framebuffer, int attachment, int renderbuffertarget, int renderbuffer) {
        GL45C.glNamedFramebufferRenderbuffer(framebuffer, attachment, renderbuffertarget, renderbuffer);
    }

    @Override
    public void namedFramebufferReadBuffer(int framebuffer, int mode) {
        GL45C.glNamedFramebufferReadBuffer(framebuffer, mode);
    }

    @Override
    public void namedFramebufferDrawBuffer(int framebuffer, int mode) {
        GL45C.glNamedFramebufferDrawBuffer(framebuffer, mode);
    }

    @Override
    public void namedFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        GL45C.glNamedFramebufferDrawBuffers(framebuffer, bufs);
    }

    @Override
    public void framebufferReadBufferEXT(int framebuffer, int mode) {
        EXTDirectStateAccess.glFramebufferReadBufferEXT(framebuffer, mode);
    }

    @Override
    public void framebufferDrawBufferEXT(int framebuffer, int mode) {
        EXTDirectStateAccess.glFramebufferDrawBufferEXT(framebuffer, mode);
    }

    @Override
    public void framebufferDrawBuffersEXT(int framebuffer, IntBuffer bufs) {
        EXTDirectStateAccess.glFramebufferDrawBuffersEXT(framebuffer, bufs);
    }

    @Override
    public void blitNamedFramebuffer(int readFramebuffer, int drawFramebuffer, int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        GL45C.glBlitNamedFramebuffer(readFramebuffer, drawFramebuffer, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    @Override
    public int createBuffers() {
        return GL45C.glCreateBuffers();
    }

    @Override
    public void namedBufferData(int buffer, ByteBuffer data, int usage) {
        GL45C.glNamedBufferData(buffer, data, usage);
    }

    @Override
    public void namedBufferData(int buffer, FloatBuffer data, int usage) {
        GL45C.glNamedBufferData(buffer, data, usage);
    }

    @Override
    public void namedBufferData(int buffer, long size, int usage) {
        GL45C.glNamedBufferData(buffer, size, usage);
    }

    @Override
    public void namedBufferSubData(int buffer, long offset, ByteBuffer data) {
        GL45C.glNamedBufferSubData(buffer, offset, data);
    }

    @Override
    public void copyTextureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        GL45C.glCopyTextureSubImage2D(texture, level, xoffset, yoffset, x, y, width, height);
    }

    @Override
    public int getTextureParameteri(int texture, int target, int pname) {
        if (pname == GL45C.GL_TEXTURE_TARGET) return queryTextureTarget(texture, target, GL45C::glGetTextureParameteri);
        return GL45C.glGetTextureParameteri(texture, pname);
    }

    @Override
    public float getTextureParameterf(int texture, int target, int pname) {
        if (pname == GL45C.GL_TEXTURE_TARGET) return getTextureParameteri(texture, target, pname);
        return GL45C.glGetTextureParameterf(texture, pname);
    }

    @Override
    public int getTextureLevelParameteri(int texture, int level, int pname) {
        return GL45C.glGetTextureLevelParameteri(texture, level, pname);
    }

    @Override
    public void textureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        GL45C.glTextureSubImage3D(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
    }

    @Override
    public void compressedTextureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, ByteBuffer pixels) {
        GL45C.glCompressedTextureSubImage3D(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, pixels);
    }

    @Override
    public void copyTextureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        GL45C.glCopyTextureSubImage3D(texture, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    @Override
    public void clearTexSubImage(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer data) {
        GL45C.glClearTexSubImage(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, type, data);
    }

    @Override
    public void textureParameterfv(int texture, int target, int pname, FloatBuffer params) {
        GL45C.glTextureParameterfv(texture, pname, params);
    }

    @Override
    public void textureParameterIiv(int texture, int target, int pname, IntBuffer params) {
        GL45C.glTextureParameterIiv(texture, pname, params);
    }

    @Override
    public void textureParameterIuiv(int texture, int target, int pname, IntBuffer params) {
        GL45C.glTextureParameterIuiv(texture, pname, params);
    }

    @Override
    public void getTextureImage(int texture, int level, int format, int type, ByteBuffer pixels) {
        GL45C.glGetTextureImage(texture, level, format, type, pixels);
    }

    @Override
    public void getCompressedTextureImage(int texture, int level, ByteBuffer pixels) {
        GL45C.glGetCompressedTextureImage(texture, level, pixels);
    }

    @Override
    public long availableVideoMemoryBytes() {
        return availableVideoMemoryBytes(caps != null && caps.GL_ATI_meminfo, caps != null && caps.GL_NVX_gpu_memory_info);
    }

    @Override
    public int getInteger(int pname) {
        return GL11C.glGetInteger(queryName(pname));
    }

    @Override
    public void getInteger(int pname, IntBuffer params) {
        GL11C.glGetIntegerv(queryName(pname), params);
    }

    private int queryName(int pname) {
        if (gles == null) return pname;
        return switch (pname) {
            case GL11C.GL_DRAW_BUFFER -> GL20C.GL_DRAW_BUFFER0;
            case GL11C.GL_TEXTURE_BINDING_1D -> GL11C.GL_TEXTURE_BINDING_2D;
            default -> pname;
        };
    }

    @Override
    public int getIntegerIndexed(int pname, int index) {
        return GL30C.glGetIntegeri(pname, index);
    }

    @Override
    public float getFloat(int pname) {
        return GL11C.glGetFloat(pname);
    }

    @Override
    public void getFloat(int pname, FloatBuffer params) {
        GL11C.glGetFloatv(pname, params);
    }

    @Override
    public double getDouble(int pname) {
        return gles != null ? GL11C.glGetFloat(queryName(pname)) : GL11C.glGetDouble(pname);
    }

    @Override
    public void getDouble(int pname, DoubleBuffer params) {
        if (gles == null) {
            GL11C.glGetDoublev(pname, params);
            return;
        }
        int count = switch (pname) {
            case GL11C.GL_VIEWPORT, GL11C.GL_SCISSOR_BOX, GL11C.GL_COLOR_CLEAR_VALUE, GL11C.GL_COLOR_WRITEMASK,
                 GL14C.GL_BLEND_COLOR -> 4;
            case GL11C.GL_DEPTH_RANGE, GL11C.GL_MAX_VIEWPORT_DIMS, GL12C.GL_ALIASED_LINE_WIDTH_RANGE -> 2;
            case GL13C.GL_COMPRESSED_TEXTURE_FORMATS -> GL11C.glGetInteger(GL13C.GL_NUM_COMPRESSED_TEXTURE_FORMATS);
            case GL41C.GL_PROGRAM_BINARY_FORMATS -> GL11C.glGetInteger(GL41C.GL_NUM_PROGRAM_BINARY_FORMATS);
            case GL41C.GL_SHADER_BINARY_FORMATS -> GL11C.glGetInteger(GL41C.GL_NUM_SHADER_BINARY_FORMATS);
            default -> 1;
        };
        if (params.remaining() < count) throw new IllegalArgumentException("Insufficient result buffer for glGetDoublev");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer values = stack.mallocFloat(Math.max(4, count));
            GL11C.glGetFloatv(queryName(pname), values);
            for (int i = 0; i < count; i++) params.put(params.position() + i, values.get(i));
        }
    }

    @Override
    public boolean getBoolean(int pname) {
        return GL11C.glGetBoolean(pname);
    }

    @Override
    public void getBoolean(int pname, ByteBuffer params) {
        GL11C.glGetBooleanv(pname, params);
    }

    @Override
    public String getString(int pname) {
        return GL11C.glGetString(pname);
    }

    @Override
    public String getStringi(int name, int index) {
        return GL30C.glGetStringi(name, index);
    }

    @Override
    public int getError() {
        return GL11C.glGetError();
    }

    @Override
    public long fenceSync(int condition, int flags) {
        return GL32C.glFenceSync(condition, flags);
    }

    @Override
    public int clientWaitSync(long sync, int flags, long timeout) {
        return GL32C.glClientWaitSync(sync, flags, timeout);
    }

    @Override
    public void deleteSync(long sync) {
        GL32C.glDeleteSync(sync);
    }

    @Override
    public void waitSync(long sync, int flags, long timeout) {
        GL32C.glWaitSync(sync, flags, timeout);
    }

    @Override
    public int getSynci(long sync, int pname, IntBuffer length) {
        return GL32C.glGetSynci(sync, pname, length);
    }

    @Override
    public boolean supportsOcclusionQueries() {
        return true;
    }

    @Override
    public void genQueries(IntBuffer ids) {
        GL15C.glGenQueries(ids);
    }

    @Override
    public int genQueries() {
        return GL15C.glGenQueries();
    }

    @Override
    public void deleteQueries(int id) {
        GL15C.glDeleteQueries(id);
    }

    @Override
    public void beginQuery(int target, int id) {
        GL15C.glBeginQuery(target, id);
    }

    @Override
    public void endQuery(int target) {
        GL15C.glEndQuery(target);
    }

    @Override
    public void getQueryObjectui(int id, int pname, IntBuffer params) {
        GL15C.glGetQueryObjectuiv(id, pname, params);
    }

    @Override
    public int getQueryObjectui(int id, int pname) {
        return GL15C.glGetQueryObjectui(id, pname);
    }

    @Override
    public int getQueryObjecti(int id, int pname) {
        return gles != null ? GL15C.glGetQueryObjectui(id, pname) : GL15C.glGetQueryObjecti(id, pname);
    }

    @Override
    public void queryCounter(int id, int target) {
        GL33C.glQueryCounter(id, target);
    }

    @Override
    public Object timestampContext() { return GLStateManager.getBoundContextToken(); }

    @Override
    public long currentTimestamp() { return GL32C.glGetInteger64(GL33C.GL_TIMESTAMP); }

    @Override
    public int timestampCounterBits() {
        GLCapabilities current = GL.getCapabilities();
        return current.OpenGL33 || current.GL_ARB_timer_query
            ? GL15C.glGetQueryi(GL33C.GL_TIMESTAMP, GL15C.GL_QUERY_COUNTER_BITS) : 0;
    }

    @Override
    public long getQueryObjectui64(int id, int pname) {
        return GL33C.glGetQueryObjectui64(id, pname);
    }

    @Override
    public void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        if (gles != null) GlesBuffers.clear(target, internalFormat, offset, size, format, type, data);
        else GL43C.glClearBufferSubData(target, internalFormat, offset, size, format, type, data);
    }

    @Override
    public void clearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        if (gles != null) GlesBuffers.clear(target, internalformat, 0, GlesBuffers.size(target), format, type, data);
        else GL43C.glClearBufferData(target, internalformat, format, type, data);
    }

    @Override
    public void clearTexImage(int texture, int level, int format, int type) {
        if (gles != null) {
            if (gles.clearTexImage != 0) {
                JNI.callPV(texture, level, format, type, 0L, gles.clearTexImage);
            } else {
                GlesTextureClear.clear(texture, level);
            }
        } else if (caps.OpenGL44) {
            GL44C.glClearTexImage(texture, level, format, type, (ByteBuffer) null);
        } else {
            ARBClearTexture.glClearTexImage(texture, level, format, type, (ByteBuffer) null);
        }
    }

    @Override
    public void bindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        if (gles != null) {
            JNI.callV(unit, texture, level, layered, layer, access, texture == 0 ? GL11C.GL_RGBA8 : format, gles.bindImageTexture);
        } else if (usesExtImages()) {
            EXTShaderImageLoadStore.glBindImageTextureEXT(unit, texture, level, layered, layer, access, format);
        } else {
            GL42C.glBindImageTexture(unit, texture, level, layered, layer, access, format);
        }
    }

    @Override
    public void memoryBarrier(int barriers) {
        if (gles != null) {
            JNI.callV(barriers, gles.memoryBarrier);
        } else if (usesExtImages()) {
            EXTShaderImageLoadStore.glMemoryBarrierEXT(barriers);
        } else {
            GL42C.glMemoryBarrier(barriers);
        }
    }

    private static boolean usesExtImages() {
        GLCapabilities current = GL.getCapabilities();
        return !current.OpenGL42 && !current.GL_ARB_shader_image_load_store && current.GL_EXT_shader_image_load_store;
    }

    @Override
    public void copyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY, int srcZ,
                                  int dstName, int dstTarget, int dstLevel, int dstX, int dstY, int dstZ,
                                  int srcWidth, int srcHeight, int srcDepth) {
        if (gles != null) JNI.callV(srcName, textureTarget(srcTarget), srcLevel, srcX, srcY, srcZ,
            dstName, textureTarget(dstTarget), dstLevel, dstX, dstY, dstZ,
            srcWidth, srcHeight, srcDepth, gles.copyImageSubData);
        else GL43C.glCopyImageSubData(srcName, srcTarget, srcLevel, srcX, srcY, srcZ,
            dstName, dstTarget, dstLevel, dstX, dstY, dstZ,
            srcWidth, srcHeight, srcDepth);
    }

    @Override
    public boolean supportsDebugOutput() {
        return caps != null && caps.OpenGL43;
    }

    @Override
    public int setupDebugOutput(DebugMessageHandler handler) {
        debugCallback = GLDebugMessageCallback.create(
            (source, type, id, severity, length, message, userParam) -> {
                final String msg = GLDebugMessageCallback.getMessage(length, message);
                handler.handleMessage(source, type, id, severity, msg);
            });

        // Enable high severity only
        GL43C.glDebugMessageControl(GL11C.GL_DONT_CARE, GL11C.GL_DONT_CARE, GL43C.GL_DEBUG_SEVERITY_HIGH, (IntBuffer) null, true);
        GL43C.glDebugMessageControl(GL11C.GL_DONT_CARE, GL11C.GL_DONT_CARE, GL43C.GL_DEBUG_SEVERITY_MEDIUM, (IntBuffer) null, false);
        GL43C.glDebugMessageControl(GL11C.GL_DONT_CARE, GL11C.GL_DONT_CARE, GL43C.GL_DEBUG_SEVERITY_LOW, (IntBuffer) null, false);
        GL43C.glDebugMessageControl(GL11C.GL_DONT_CARE, GL11C.GL_DONT_CARE, GL43C.GL_DEBUG_SEVERITY_NOTIFICATION, (IntBuffer) null, false);

        GL43C.glDebugMessageCallback(debugCallback, 0L);
        GL11C.glEnable(GL43C.GL_DEBUG_OUTPUT_SYNCHRONOUS);

        final int contextFlags = GL11C.glGetInteger(GL30C.GL_CONTEXT_FLAGS);
        if ((contextFlags & GL43C.GL_CONTEXT_FLAG_DEBUG_BIT) == 0) {
            GL11C.glEnable(GL43C.GL_DEBUG_OUTPUT);
            debugOutputActive = true;
            return 2; // non-debug context
        }
        debugOutputActive = true;
        return 1;
    }

    @Override
    public int disableDebugOutput() {
        GL43C.glDebugMessageCallback(null, 0L);
        if (debugCallback != null) {
            debugCallback.free();
            debugCallback = null;
        }
        if (appDebugCallback != null) {
            appDebugCallback.free();
            appDebugCallback = null;
        }
        if (debugOutputActive) {
            GL11C.glDisable(GL43C.GL_DEBUG_OUTPUT);
            debugOutputActive = false;
        }
        return 1;
    }

    @Override
    public void debugMessageCallback(GLDebugMessageListener listener, long userParam) {
        // GL only holds one debug callback per context; a new listener replaces the previous one.
        if (appDebugCallback != null) {
            appDebugCallback.free();
            appDebugCallback = null;
        }
        if (listener != null) {
            appDebugCallback = GLDebugMessageCallback.create(listener::onMessage);
            GL43C.glDebugMessageCallback(appDebugCallback, userParam);
        } else {
            GL43C.glDebugMessageCallback(null, 0L);
        }
    }

    @Override
    public void objectLabel(int identifier, int name, CharSequence label) {
        GL43C.glObjectLabel(identifier, name, label);
    }

    @Override
    public String getObjectLabel(int identifier, int name) {
        return GL43C.glGetObjectLabel(identifier, name, 256);
    }

    @Override
    public void pushDebugGroup(int source, int id, CharSequence message) {
        GL43C.glPushDebugGroup(source, id, message);
    }

    @Override
    public void popDebugGroup() {
        GL43C.glPopDebugGroup();
    }

    @Override
    public void debugMessageInsert(int source, int type, int id, int severity, CharSequence message) {
        GL43C.glDebugMessageInsert(source, type, id, severity, message);
    }

    @Override
    public boolean supportsSeparateVertexFormat() {
        if (gles != null) return true;
        final GLCapabilities current = GL.getCapabilities();
        return current.OpenGL43 || current.GL_ARB_vertex_attrib_binding;
    }

    @Override
    public void blendEquationSeparatei(int buf, int modeRGB, int modeAlpha) {
        if (gles != null) JNI.callV(buf, modeRGB, modeAlpha, gles.blendEquationSeparatei);
        else GL40C.glBlendEquationSeparatei(buf, modeRGB, modeAlpha);
    }

    @Override
    public void colorMaski(int buf, boolean r, boolean g, boolean b, boolean a) {
        if (gles != null) JNI.callV(buf, r, g, b, a, gles.colorMaski);
        else GL30C.glColorMaski(buf, r, g, b, a);
    }

    @Override
    public void viewportIndexed(int index, float x, float y, float w, float h) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glViewportIndexedf is not available on GLES");
        GL41C.glViewportIndexedf(index, x, y, w, h);
    }

    @Override
    public void scissorIndexed(int index, int x, int y, int w, int h) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glScissorIndexed is not available on GLES");
        GL41C.glScissorIndexed(index, x, y, w, h);
    }

    @Override
    public void depthRangeIndexed(int index, double near, double far) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glDepthRangeIndexed is not available on GLES");
        GL41C.glDepthRangeIndexed(index, near, far);
    }

    @Override
    public void clipControl(int origin, int depth) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glClipControl is not available on GLES");
        GL45C.glClipControl(origin, depth);
    }

    @Override
    public void sampleMaski(int maskNumber, int mask) {
        if (gles != null) JNI.callV(maskNumber, mask, gles.sampleMaski);
        else GL32C.glSampleMaski(maskNumber, mask);
    }

    @Override
    public void minSampleShading(float value) {
        if (gles != null) JNI.callV(value, gles.minSampleShading);
        else GL40C.glMinSampleShading(value);
    }

    @Override
    public void patchParameteri(int pname, int value) {
        if (gles != null) JNI.callV(pname, value, gles.patchParameteri);
        else GL40C.glPatchParameteri(pname, value);
    }

    @Override
    public void patchParameterfv(int pname, FloatBuffer values) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glPatchParameterfv is not available on GLES");
        GL40C.glPatchParameterfv(pname, values);
    }

    @Override
    public void clampColor(int target, int clamp) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glClampColor is not available on GLES");
        GL30C.glClampColor(target, clamp);
    }

    @Override
    public void vertexAttribI4i(int index, int v0, int v1, int v2, int v3) {
        GL30C.glVertexAttribI4i(index, v0, v1, v2, v3);
    }

    @Override
    public void vertexAttribI4ui(int index, int v0, int v1, int v2, int v3) {
        GL30C.glVertexAttribI4ui(index, v0, v1, v2, v3);
    }

    @Override
    public float getFloatIndexed(int pname, int index) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glGetFloati_v is not available on GLES");
        return GL41C.glGetFloati(pname, index);
    }

    @Override
    public double getDoubleIndexed(int pname, int index) {
        if (RenderSystem.isGLES()) throw new UnsupportedOperationException("glGetDoublei_v is not available on GLES");
        return GL41C.glGetDoublei(pname, index);
    }

    @Override
    public void vertexBindingDivisor(int bindingindex, int divisor) {
        if (gles != null) JNI.callV(bindingindex, divisor, gles.vertexBindingDivisor);
        else GL43C.glVertexBindingDivisor(bindingindex, divisor);
    }

    @Override
    public void getVertexAttribfv(int index, int pname, FloatBuffer params) {
        GL20C.glGetVertexAttribfv(index, pname, params);
    }

    @Override
    public void getVertexAttribdv(int index, int pname, DoubleBuffer params) {
        GL20C.glGetVertexAttribdv(index, pname, params);
    }

    @Override
    public void getVertexAttribIiv(int index, int pname, IntBuffer params) {
        GL30C.glGetVertexAttribIiv(index, pname, params);
    }

    @Override
    public void getVertexAttribIuiv(int index, int pname, IntBuffer params) {
        GL30C.glGetVertexAttribIuiv(index, pname, params);
    }

    @Override
    public long getVertexAttribPointer(int index, int pname) {
        return GL20C.glGetVertexAttribPointer(index, pname);
    }

    @Override
    public boolean supportsDebugGroups() {
        return supportsDebugOutput();
    }

    @Override
    public void drawElementsInstancedBaseVertexBaseInstance(int mode, int count, int type, long indices, int primcount, int basevertex, int baseinstance) {
        if (gles == null && (caps.OpenGL42 || caps.GL_ARB_base_instance)) {
            submitOpenGLDraw(() -> ARBBaseInstance.glDrawElementsInstancedBaseVertexBaseInstance(mode, count, type, indices, primcount, basevertex, baseinstance));
        } else if (baseinstance == 0) {
            submitOpenGLDraw(() -> GL32C.glDrawElementsInstancedBaseVertex(mode, count, type, indices, primcount, basevertex));
        } else {
            throw new UnsupportedOperationException("A nonzero base instance needs GL 4.2 or ARB_base_instance");
        }
    }
}
