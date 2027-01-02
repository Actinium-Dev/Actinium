package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.CompatShaderTransformer;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ShaderTransformPostProcessor;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.DebugMessageHandler;
import com.gtnewhorizons.angelica.glsm.backend.GLDebugMessageListener;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.backend.WindowOutput;
import com.gtnewhorizons.angelica.glsm.backend.convert.PrimitiveSupport;
import com.gtnewhorizons.angelica.gpu.GpuRenderBackend;
import com.gtnewhorizons.angelica.gpu.compat.Lwjgl3GLCapabilitiesShim;
import com.gtnewhorizons.angelica.vulkan.debug.DebugNames;
import com.gtnewhorizons.angelica.vulkan.device.DeviceCandidate;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.query.QueryManager;
import com.gtnewhorizons.angelica.vulkan.resource.BufferObject;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramExecutable;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanProgram;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.DrawableGL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryUtil;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;

public final class VulkanRenderBackend extends GpuRenderBackend {

    private static final long MAX_UINT = 0xFFFFFFFFL;

    private final VulkanSession session = VulkanSession.engaged();
    private final TextureCommands textureCommands = new TextureCommands(session);
    private final NameTable<Void> arrayNames = new NameTable<>();

    public VulkanRenderBackend() {
        if (session != null) session.frames.backend = this;
    }

    private static void changed(int group) {
        GLStateManager.ctx().generations[group]++;
    }

    private static void capabilityChanged(int cap) {
        switch (cap) {
            case GL30.GL_FRAMEBUFFER_SRGB -> changed(GLContextState.GEN_FRAMEBUFFER);
            case GL32.GL_DEPTH_CLAMP -> changed(GLContextState.GEN_DEPTH);
            case GL32.GL_TEXTURE_CUBE_MAP_SEAMLESS -> changed(GLContextState.GEN_TEXTURE);
            case GL11.GL_BLEND -> changed(GLContextState.GEN_BLEND);
            case GL11.GL_DEPTH_TEST -> changed(GLContextState.GEN_DEPTH);
            case GL11.GL_SCISSOR_TEST -> changed(GLContextState.GEN_VIEWPORT);
            case GL11.GL_STENCIL_TEST -> changed(GLContextState.GEN_STENCIL);
            case GL11.GL_COLOR_LOGIC_OP -> changed(GLContextState.GEN_LOGIC_OP);
            default -> changed(GLContextState.GEN_RASTER);
        }
    }

    private static void setCurrent(int index, int x, int y, int z, int w) {
        final GLContextState context = GLStateManager.ctx();
        final int[] values = context.genericCurrentIssued;
        final int base = index * 4;
        if (values[base] == x && values[base + 1] == y && values[base + 2] == z && values[base + 3] == w) return;
        values[base] = x;
        values[base + 1] = y;
        values[base + 2] = z;
        values[base + 3] = w;
        context.genericIssuedGeneration++;
    }

    private RecorderState op() {
        return session.operation();
    }

    private RecorderState contextOp() {
        return session.contextOperation();
    }

    @Override
    public boolean isAvailable() {
        return session != null && session.isEngaged();
    }

    @Override
    public int getPriority() {
        return 200;
    }

    @Override
    public String getName() {
        if (session == null) return "Vulkan (not engaged)";
        final DeviceCandidate device = session.caps.device();
        return "Vulkan (" + device.name() + ", " + device.driverName() + ")";
    }

    @Override
    public void init() {
        session.contexts.start();
        Lwjgl3GLCapabilitiesShim.installFunctionProvider();
        Lwjgl3GLCapabilitiesShim.installOnCurrentThread(VulkanCapabilityNames.all(session.caps));
        session.frames.start();
        GLSMHooks.postTransformProcessor = shaderPrewarmer;
        CompatShaderTransformer.setPostTransformListener((source, tree, headerLength, fragment) ->
            shaderPrewarmer.onTransformed(source, tree, headerLength, fragment ? ShaderType.FRAGMENT : ShaderType.VERTEX));
    }

    @Override
    public void shutdown() {
        if (GLSMHooks.postTransformProcessor == shaderPrewarmer) {
            GLSMHooks.postTransformProcessor = null;
            CompatShaderTransformer.setPostTransformListener(null);
        }
    }

    @Override
    public Object contextIdentity(Object token) {
        return token instanceof DrawableGL drawable ? drawable.getContext() : token;
    }

    @Override
    public long getContextHandle() { return 0L; }

    @Override
    public boolean hasContext() {
        return isAvailable();
    }

    @Override
    public boolean hasContextOnThread() {
        return isAvailable() && session.hasContext();
    }

    @Override
    public boolean isCurrent() {
        return isAvailable() && session.contexts.isCurrent();
    }

    @Override
    public boolean handleMakeCurrent(Object drawable) {
        if (!isAvailable()) return true;
        session.contexts.makeCurrent(drawable);
        Lwjgl3GLCapabilitiesShim.installOnCurrentThread(VulkanCapabilityNames.all(session.caps));
        final GLContextState c = GLStateManager.ctx();
        if (c != GLStateManager.primaryContext() && !c.vaos.isInitialized()) GLSMAttribStack.replayStateToBackend();
        return true;
    }

    @Override
    public boolean handleReleaseContext(Object drawable) {
        if (!isAvailable()) return true;
        session.contexts.release(drawable);
        if (!hasContextOnThread()) Lwjgl3GLCapabilitiesShim.clearOnCurrentThread();
        return true;
    }

    @Override
    public void onRenderThreadReleased(Thread thread) {
        if (thread == Thread.currentThread() && !GLStateManager.isMainThread()) handleReleaseContext(thread);
    }

    @Override
    public void onFrameBegin() {
        session.frames.begin();
    }

    @Override
    public void onFrameEnd() {
        session.frames.end();
    }

    @Override
    public void invalidateStateMirror() {
        // Legitimate no-op: draws read GLSM's state
    }

    @Override
    public long availableVideoMemoryBytes() {
        return session.caps.device().largestDeviceLocalHeap();
    }

    @Override
    public List<String> shaderPackMacros() {
        return List.of("IS_ANGELICA_VULKAN");
    }

    @Override
    public boolean requiresSamplerAliasDedup() {
        return false;
    }

    @Override
    public boolean isIndirectRequired() {
        return false;
    }

    @Override
    public boolean prefersIndirectDraws() {
        return session.caps.has(DeviceFeature.MULTI_DRAW_INDIRECT);
    }

    @Override
    public boolean prefersUnorderedBufferWrites() {
        return false;
    }

    @Override
    public boolean bufferTexturesAreStorageBuffers() {
        return false;
    }

    @Override
    public boolean framebufferCompletenessIsMeaningful() {
        return true;
    }

    @Override
    public boolean sharesFramebuffers() {
        return true;
    }

    @Override
    public boolean vertexIdIncludesBaseVertex() {
        return true;
    }

    @Override
    public boolean supportsGeometryShaders() {
        return session.caps.has(DeviceFeature.GEOMETRY_SHADER);
    }

    @Override
    public boolean supportsTessellationShaders() {
        return false;
    }

    @Override
    public boolean supportsGraphicsStageStorageWrites() {
        return true;
    }

    @Override
    public boolean supportsIntegerTextureSampling() {
        return true;
    }

    @Override
    public boolean supportsOcclusionQueries() {
        return true;
    }

    @Override
    public boolean supportsSeparateVertexFormat() {
        return true;
    }

    @Override
    public boolean supportsGpuDrivenCulling() {
        return true;
    }

    @Override
    public boolean supportsComputeImageAtomics() {
        return true;
    }

    @Override
    public boolean supportsComputeImageAtomics(int width, int height, int depth) {
        return true;
    }

    @Override
    public boolean isAnisotropicSupported() {
        return true;
    }

    @Override
    public boolean supportsDebugOutput() {
        return DebugNames.enabled();
    }

    @Override
    public boolean supportsDebugGroups() {
        return DebugNames.enabled();
    }

    @Override
    public int primitiveSupport() {
        return primitiveSupport(session.caps);
    }

    @Override
    public int fixedProvokingVertex() {
        return session.caps.has(DeviceFeature.PROVOKING_VERTEX_LAST) ? 0 : GL32.GL_FIRST_VERTEX_CONVENTION;
    }

    static int primitiveSupport(VkCaps caps) {
        return (caps.has(DeviceFeature.TRIANGLE_FANS) ? PrimitiveSupport.TRIANGLE_FAN : 0) | (caps.has(DeviceFeature.INDEX_TYPE_UINT8) ? PrimitiveSupport.UNSIGNED_BYTE_INDICES : 0);
    }

    @Override
    public void flush() {
        if (isAvailable()) session.recorders.flush(op().recorder, "glFlush");
    }

    @Override
    public void finish() {
        if (!isAvailable()) return;
        op();
        session.recorders.finish();
    }

    @Override
    public long fenceSync(int condition, int flags) {
        return session.syncs.fenceSync(condition, flags);
    }

    @Override
    public int clientWaitSync(long sync, int flags, long timeout) {
        return session.syncs.clientWaitSync(sync, flags, timeout);
    }

    @Override
    public void waitSync(long sync, int flags, long timeout) {
        session.syncs.waitSync(sync, flags, timeout);
    }

    @Override
    public int getSynci(long sync, int pname, IntBuffer length) {
        return session.syncs.getSynci(sync, pname, length);
    }

    @Override
    public void deleteSync(long sync) {
        if (isAvailable()) session.syncs.deleteSync(sync);
    }

    @Override
    public int getError() {
        return GL11.GL_NO_ERROR;
    }

    @Override
    public int getInteger(int pname) {
        return session.getters.getInteger(pname);
    }

    @Override
    public void getInteger(int pname, IntBuffer params) {
        session.getters.getInteger(pname, params);
    }

    @Override
    public int getShaderStorageBindingLimit() {
        return GLStateManager.INDEXED_BUFFER_SLOTS;
    }

    @Override
    public long getInteger64(int pname) {
        return session.getters.getInteger64(pname);
    }

    @Override
    public float getFloat(int pname) {
        return session.getters.getFloat(pname);
    }

    @Override
    public void getFloat(int pname, FloatBuffer params) {
        session.getters.getFloat(pname, params);
    }

    @Override
    public double getDouble(int pname) {
        return session.getters.getDouble(pname);
    }

    @Override
    public void getDouble(int pname, DoubleBuffer params) {
        session.getters.getDouble(pname, params);
    }

    @Override
    public boolean getBoolean(int pname) {
        return session.getters.getBoolean(pname);
    }

    @Override
    public void getBoolean(int pname, ByteBuffer params) {
        session.getters.getBoolean(pname, params);
    }

    @Override
    public String getString(int pname) {
        return session.getters.getString(pname);
    }

    @Override
    public String getStringi(int name, int index) {
        return session.getters.getStringi(name, index);
    }

    @Override
    public int getIntegerIndexed(int pname, int index) {
        return session.getters.getIndexed(pname, index);
    }

    @Override
    public float getFloatIndexed(int pname, int index) {
        return session.getters.getIndexed(pname, index);
    }

    @Override
    public double getDoubleIndexed(int pname, int index) {
        return session.getters.getIndexed(pname, index);
    }

    @Override
    public long getInteger64Indexed(int pname, int index) {
        return session.getters.getIndexed(pname, index);
    }

    @Override
    public int getIndexedBufferBinding(int target, int index) {
        GLStateManager.recordError(GL11.GL_INVALID_VALUE);
        return 0;
    }

    @Override
    public int getFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        return session.framebuffers.attachmentParameter(target, attachment, pname);
    }

    @Override
    public Boolean handleIsCurrent(Object drawable) {
        return isAvailable() && session.contexts.isCurrent(drawable);
    }

    @Override
    public boolean handleSwapBuffers() {
        if (isAvailable()) session.frames.swap();
        return true;
    }

    @Override
    public void appendDebugLines(List<String> lines) {
        session.debugLines.append(lines);
    }

    @Override
    public void awaitPresent() {
        session.frames.awaitDisplayed();
    }

    @Override
    public void pumpDisplayMessages() {
        session.frames.pumpMessages();
    }

    @Override
    protected VSyncMode applyVSyncMode(VSyncMode preferred) {
        return session.frames.vsync(preferred);
    }

    @Override
    public boolean supportsVSyncMode(VSyncMode mode) {
        return session.frames.supports(mode);
    }

    @Override
    protected long queryRefreshPeriodNanos() {
        return session.frames.refreshPeriodNanos();
    }

    @Override
    public long extraWindowFlags() {
        return SDLVideo.SDL_WINDOW_VULKAN;
    }

    @Override
    public WindowOutput openExtraWindow(long sdlWindow) {
        return new VulkanWindowOutput(session, sdlWindow);
    }

    @Override
    public int setupDebugOutput(DebugMessageHandler handler) {
        return session.debug.setHandler(handler);
    }

    @Override
    public int disableDebugOutput() {
        return session.debug.removeHandler();
    }

    @Override
    public void objectLabel(int identifier, int name, CharSequence label) {
        session.debug.label(identifier, name, label);
    }

    @Override
    public String getObjectLabel(int identifier, int name) {
        return session.debug.label(identifier, name);
    }

    @Override
    public void pushDebugGroup(int source, int id, CharSequence message) {
        session.debug.push(message);
    }

    @Override
    public void popDebugGroup() {
        session.debug.pop();
    }

    @Override
    public void debugMessageInsert(int source, int type, int id, int severity, CharSequence message) {
        session.debug.insert(type, message);
    }

    @Override
    public void debugMessageControl(int source, int type, int severity, IntBuffer ids, boolean enabled) {
        throw new UnsupportedOperationException("glDebugMessageControl: debug messages cannot be chosen");
    }

    @Override
    public void debugMessageCallback(GLDebugMessageListener listener, long userParam) {
        session.debug.listen(listener, userParam);
    }

    @Override
    public void enable(int cap) { capabilityChanged(cap); }
    @Override
    public void enablei(int cap, int index) { capabilityChanged(cap); }
    @Override
    public void disable(int cap) { capabilityChanged(cap); }
    @Override
    public void disablei(int cap, int index) { capabilityChanged(cap); }
    @Override
    public void blendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) { changed(GLContextState.GEN_BLEND); }
    @Override
    public void blendEquationSeparatei(int buf, int modeRGB, int modeAlpha) { changed(GLContextState.GEN_BLEND); }
    @Override
    public void colorMaski(int buf, boolean r, boolean g, boolean b, boolean a) { changed(GLContextState.GEN_COLOR_MASK); }
    @Override
    public void blendFunc(int sfactor, int dfactor) { changed(GLContextState.GEN_BLEND); }
    @Override
    public void blendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) { changed(GLContextState.GEN_BLEND); }
    @Override
    public void blendEquation(int mode) { changed(GLContextState.GEN_BLEND); }
    @Override
    public void blendEquationSeparate(int modeRGB, int modeAlpha) { changed(GLContextState.GEN_BLEND); }
    @Override
    public void blendColor(float red, float green, float blue, float alpha) { changed(GLContextState.GEN_BLEND); }
    @Override
    public void depthFunc(int func) { changed(GLContextState.GEN_DEPTH); }
    @Override
    public void depthMask(boolean flag) { changed(GLContextState.GEN_DEPTH); }
    @Override
    public void colorMask(boolean red, boolean green, boolean blue, boolean alpha) { changed(GLContextState.GEN_COLOR_MASK); }
    @Override
    public void cullFace(int mode) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void frontFace(int mode) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void polygonMode(int face, int mode) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void polygonOffset(float factor, float units) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void polygonOffsetClamp(float factor, float units, float clamp) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void stencilFunc(int func, int ref, int mask) { changed(GLContextState.GEN_STENCIL); }
    @Override
    public void stencilOp(int sfail, int dpfail, int dppass) { changed(GLContextState.GEN_STENCIL); }
    @Override
    public void stencilMask(int mask) { changed(GLContextState.GEN_STENCIL); }
    @Override
    public void stencilFuncSeparate(int face, int func, int ref, int mask) { changed(GLContextState.GEN_STENCIL); }
    @Override
    public void stencilOpSeparate(int face, int sfail, int dpfail, int dppass) { changed(GLContextState.GEN_STENCIL); }
    @Override
    public void stencilMaskSeparate(int face, int mask) { changed(GLContextState.GEN_STENCIL); }
    @Override
    public void viewport(int x, int y, int width, int height) { changed(GLContextState.GEN_VIEWPORT); }
    @Override
    public void depthRange(double nearVal, double farVal) { changed(GLContextState.GEN_DEPTH); }
    @Override
    public void scissor(int x, int y, int width, int height) { changed(GLContextState.GEN_VIEWPORT); }
    @Override
    public void viewportIndexed(int index, float x, float y, float w, float h) { changed(GLContextState.GEN_VIEWPORT); }
    @Override
    public void scissorIndexed(int index, int x, int y, int w, int h) { changed(GLContextState.GEN_VIEWPORT); }
    @Override
    public void depthRangeIndexed(int index, double near, double far) { changed(GLContextState.GEN_DEPTH); }
    @Override
    public void clipControl(int origin, int depth) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void sampleMaski(int maskNumber, int mask) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void minSampleShading(float value) { changed(GLContextState.GEN_RASTER); }

    @Override
    public void patchParameteri(int pname, int value) {
        throw new UnsupportedOperationException("glPatchParameteri: the Vulkan backend has no tessellation");
    }

    @Override
    public void patchParameterfv(int pname, FloatBuffer values) {
        throw new UnsupportedOperationException("glPatchParameterfv: the Vulkan backend has no tessellation");
    }

    @Override
    public void clampColor(int target, int clamp) {}
    @Override
    public void clearColor(float red, float green, float blue, float alpha) {}
    @Override
    public void clearDepth(double depth) {}
    @Override
    public void clearStencil(int s) {}
    @Override
    public void lineWidth(float width) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void pointSize(float size) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void logicOp(int opcode) { changed(GLContextState.GEN_LOGIC_OP); }
    @Override
    public void hint(int target, int mode) {}
    @Override
    public void provokingVertex(int provokeMode) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void primitiveRestartIndex(int index) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void pointParameterf(int pname, float param) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void pointParameteri(int pname, int param) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void sampleCoverage(float value, boolean invert) { changed(GLContextState.GEN_RASTER); }
    @Override
    public void activeTexture(int texture) { changed(GLContextState.GEN_TEXTURE); }
    @Override
    public void vertexAttrib2f(int index, float v0, float v1) {
        setCurrent(index, Float.floatToRawIntBits(v0), Float.floatToRawIntBits(v1), 0, Float.floatToRawIntBits(1f));
    }
    @Override
    public void vertexAttrib3f(int index, float v0, float v1, float v2) {
        setCurrent(index, Float.floatToRawIntBits(v0), Float.floatToRawIntBits(v1), Float.floatToRawIntBits(v2), Float.floatToRawIntBits(1f));
    }
    @Override
    public void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        setCurrent(index, Float.floatToRawIntBits(v0), Float.floatToRawIntBits(v1), Float.floatToRawIntBits(v2), Float.floatToRawIntBits(v3));
    }
    @Override
    public void vertexAttribI4i(int index, int v0, int v1, int v2, int v3) {
        setCurrent(index, v0, v1, v2, v3);
    }
    @Override
    public void vertexAttribI4ui(int index, int v0, int v1, int v2, int v3) {
        setCurrent(index, v0, v1, v2, v3);
    }

    @Override
    public void getVertexAttribi(int index, int pname, IntBuffer params) {
        final int count = GLSMQueries.vertexAttribQuerySize(index, pname);
        final GLContextState context = GLStateManager.ctx();
        for (int i = 0; i < count; i++) params.put(params.position() + i, GLSMQueries.vertexAttribIntValue(context, index, pname, i, GLSMCurrentAttribs.KIND_FLOAT));
    }

    @Override
    public void getVertexAttribIiv(int index, int pname, IntBuffer params) {
        final int count = GLSMQueries.vertexAttribQuerySize(index, pname);
        final GLContextState context = GLStateManager.ctx();
        for (int i = 0; i < count; i++) params.put(params.position() + i, GLSMQueries.vertexAttribIntValue(context, index, pname, i, GLSMCurrentAttribs.KIND_INT));
    }

    @Override
    public void getVertexAttribIuiv(int index, int pname, IntBuffer params) {
        final int count = GLSMQueries.vertexAttribQuerySize(index, pname);
        final GLContextState context = GLStateManager.ctx();
        for (int i = 0; i < count; i++) params.put(params.position() + i, GLSMQueries.vertexAttribIntValue(context, index, pname, i, GLSMCurrentAttribs.KIND_UINT));
    }

    @Override
    public void getVertexAttribfv(int index, int pname, FloatBuffer params) {
        final int count = GLSMQueries.vertexAttribQuerySize(index, pname);
        final GLContextState context = GLStateManager.ctx();
        for (int i = 0; i < count; i++) params.put(params.position() + i, (float) GLSMQueries.vertexAttribValue(context, index, pname, i));
    }

    @Override
    public void getVertexAttribdv(int index, int pname, DoubleBuffer params) {
        final int count = GLSMQueries.vertexAttribQuerySize(index, pname);
        final GLContextState context = GLStateManager.ctx();
        for (int i = 0; i < count; i++) params.put(params.position() + i, GLSMQueries.vertexAttribValue(context, index, pname, i));
    }

    @Override
    public long getVertexAttribPointer(int index, int pname) {
        if (pname != GL20.GL_VERTEX_ATTRIB_ARRAY_POINTER) {
            GlErrors.record(GL11.GL_INVALID_ENUM);
            return 0;
        }
        if (GLSMQueries.vertexAttribQuerySize(index, GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED) == 0) return 0;
        return GLStateManager.ctx().vaos.attribPointer(index);
    }

    @Override
    public int genVertexArrays() {
        return arrayNames.gen();
    }

    @Override
    public void deleteVertexArrays(int array) {
        changed(GLContextState.GEN_VERTEX_INPUT);
        if (!isAvailable()) return;
        session.vertexArrays.deleted(GLStateManager.ctx(), array);
        arrayNames.delete(array);
    }

    @Override
    public void bindVertexArray(int array) {
        changed(GLContextState.GEN_VERTEX_INPUT);
        if (isAvailable()) session.vertexArrays.bound(GLStateManager.ctx(), array);
    }

    @Override
    public boolean isVertexArray(int array) {
        return array != 0 && GLStateManager.ctx().vaos.vaoMap.containsKey(array);
    }

    @Override
    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long pointer) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, ByteBuffer pointer) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void vertexAttribIPointer(int index, int size, int type, int stride, ByteBuffer pointer) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void vertexAttribIPointer(int index, int size, int type, int stride, long pointer) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void enableVertexAttribArray(int index) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void disableVertexAttribArray(int index) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void vertexAttribDivisor(int index, int divisor) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void bindVertexBuffer(int bindingindex, int buffer, long offset, int stride) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void vertexAttribFormat(int attribindex, int size, int type, boolean normalized, int relativeoffset) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void vertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void vertexAttribBinding(int attribindex, int bindingindex) { changed(GLContextState.GEN_VERTEX_INPUT); }
    @Override
    public void vertexBindingDivisor(int bindingindex, int divisor) { changed(GLContextState.GEN_VERTEX_INPUT); }

    @Override
    public int genBuffers() {
        return session.buffers.gen();
    }

    @Override
    public int createBuffers() {
        return session.buffers.create();
    }

    @Override
    public void deleteBuffers(int buffer) {
        changed(GLContextState.GEN_BUFFER);
        if (!isAvailable()) return;
        session.buffers.delete(buffer);
    }

    @Override
    public boolean isBuffer(int buffer) {
        return session.buffers.get(buffer) != null;
    }

    @Override
    public void bindBuffer(int target, int buffer) {
        changed(GLContextState.GEN_BUFFER);
        if (isAvailable()) session.buffers.bind(buffer);
    }

    @Override
    public void bindBufferBase(int target, int index, int buffer) {
        changed(GLContextState.GEN_BUFFER);
        if (isAvailable()) session.buffers.bind(buffer);
    }

    @Override
    public void bindBufferRange(int target, int index, int buffer, long offset, long size) {
        changed(GLContextState.GEN_BUFFER);
        if (isAvailable()) session.buffers.bind(buffer);
    }

    @Override
    public void bufferData(int target, long size, int usage) {
        session.buffers.data(target, size, 0L, usage);
    }

    @Override
    public void bufferData(int target, ByteBuffer data, int usage) {
        session.buffers.data(target, ClientLayout.bytes(data), MemoryUtil.memAddressSafe(data), usage);
    }

    @Override
    public void namedBufferData(int buffer, long size, int usage) {
        session.buffers.namedData(buffer, size, 0L, usage);
    }

    @Override
    public void namedBufferData(int buffer, ByteBuffer data, int usage) {
        session.buffers.namedData(buffer, ClientLayout.bytes(data), MemoryUtil.memAddressSafe(data), usage);
    }

    @Override
    public void bufferStorage(int target, ByteBuffer data, int flags) {
        session.buffers.storage(target, ClientLayout.bytes(data), MemoryUtil.memAddressSafe(data), flags);
    }

    @Override
    public void bufferStorage(int target, long size, int flags) {
        session.buffers.storage(target, size, 0L, flags);
    }

    @Override
    public void bufferSubData(int target, long offset, ByteBuffer data) {
        session.buffers.subData(target, offset, MemoryUtil.memAddressSafe(data), ClientLayout.bytes(data));
    }

    @Override
    public void namedBufferSubData(int buffer, long offset, ByteBuffer data) {
        session.buffers.namedSubData(buffer, offset, MemoryUtil.memAddressSafe(data), ClientLayout.bytes(data));
    }

    @Override
    public void copyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        session.buffers.copy(readTarget, writeTarget, readOffset, writeOffset, size);
    }

    @Override
    public void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        session.buffers.clear(target, internalFormat, offset, size, format, type, data);
    }

    @Override
    public void clearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        session.buffers.clearData(target, internalformat, format, type, data);
    }

    @Override
    public void getBufferSubData(int target, long offset, ByteBuffer data) {
        session.buffers.getSubData(target, offset, MemoryUtil.memAddress(data), ClientLayout.bytes(data));
    }

    @Override
    public long getBoundBufferSize(int target) {
        final BufferObject buffer = session.buffers.bound(target);
        return buffer == null ? 0L : buffer.size();
    }

    @Override
    public int getBufferParameteri(int target, int pname) {
        return session.buffers.mapping.parameter(target, pname);
    }

    @Override
    public boolean isBufferImmutable(int glId) {
        return session.buffers.mapping.isImmutable(glId);
    }

    @Override
    public boolean isBufferWrittenElsewhere(int target) {
        return session.buffers.isWrittenElsewhere(target);
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access) {
        return session.buffers.mapping.map(target, access, BufferMapping.WHOLE, null);
    }

    @Override
    public ByteBuffer mapBuffer(int target, int access, long length, ByteBuffer previous) {
        return session.buffers.mapping.map(target, access, length, previous);
    }

    @Override
    public ByteBuffer mapBufferRange(int target, long offset, long length, int access) {
        return session.buffers.mapping.mapRange(target, offset, length, access);
    }

    @Override
    public long mapBufferRangeAddress(int target, long offset, long length, int access) {
        return session.buffers.mapping.mapRangeAddress(target, offset, length, access);
    }

    @Override
    public void flushMappedBufferRange(int target, long offset, long length) {
        session.buffers.mapping.flushRange(target, offset, length);
    }

    @Override
    public boolean unmapBuffer(int target) {
        return !isAvailable() || session.buffers.mapping.unmap(target);
    }

    @Override
    public void onPersistentBufferWrite(int glId, long offset, long size) {
        // Legitimate no-op: persistent maps are coherent memory that the GPU reads itself
    }

    @Override
    public int genTextures() {
        return session.textures.gen();
    }

    @Override
    public int createTextures(int target) {
        return session.textures.create(target);
    }

    @Override
    public void deleteTextures(int texture) {
        changed(GLContextState.GEN_TEXTURE);
        if (!isAvailable()) return;
        session.textures.delete(texture);
    }

    @Override
    public boolean isTexture(int texture) {
        return session.textures.get(texture) != null;
    }

    @Override
    public void bindTexture(int target, int texture) {
        changed(GLContextState.GEN_TEXTURE);
        if (isAvailable()) session.textures.bind(target, texture);
    }

    @Override
    public void bindTextureUnit(int unit, int texture) {
        changed(GLContextState.GEN_TEXTURE);
        if (isAvailable()) session.textures.bindUnit(texture);
    }

    @Override
    public void bindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        changed(GLContextState.GEN_TEXTURE);
        if (isAvailable()) session.textures.bindImage(texture, format);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, long pixelBufferOffset) {
        session.textures.image(1, target, level, internalFormat, width, 1, 1, border, format, type, pixelBufferOffset, Textures.FROM_BUFFER);
    }

    @Override
    public void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, ByteBuffer pixels) {
        session.textures.image(1, target, level, internalFormat, width, 1, 1, border, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        session.textures.image(2, target, level, internalFormat, width, height, 1, border, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
    }

    @Override
    public void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixelBufferOffset) {
        session.textures.image(2, target, level, internalFormat, width, height, 1, border, format, type, pixelBufferOffset, Textures.FROM_BUFFER);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, long pixelBufferOffset) {
        session.textures.image(3, target, level, internalFormat, width, height, depth, border, format, type, pixelBufferOffset, Textures.FROM_BUFFER);
    }

    @Override
    public void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        session.textures.image(3, target, level, internalFormat, width, height, depth, border, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, long pboOffset) {
        session.textures.subImage(1, target, level, xoffset, 0, 0, width, 1, 1, format, type, pboOffset, Textures.FROM_BUFFER);
    }

    @Override
    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, ByteBuffer pixels) {
        session.textures.subImage(1, target, level, xoffset, 0, 0, width, 1, 1, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        session.textures.subImage(2, target, level, xoffset, yoffset, 0, width, height, 1, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
    }

    @Override
    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, long pboOffset) {
        session.textures.subImage(2, target, level, xoffset, yoffset, 0, width, height, 1, format, type, pboOffset, Textures.FROM_BUFFER);
    }

    @Override
    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, long pboOffset) {
        session.textures.subImage(3, target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pboOffset, Textures.FROM_BUFFER);
    }

    @Override
    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        session.textures.subImage(3, target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
    }

    @Override
    public void texStorage2D(int target, int levels, int internalFormat, int width, int height) {
        session.textures.storage2D(target, levels, internalFormat, width, height);
    }

    @Override
    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        session.textures.namedImage2D(texture, target, level, internalformat, width, height, border, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
        session.releaseWithoutContext();
    }

    @Override
    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        session.textures.namedSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, MemoryUtil.memAddressSafe(pixels), ClientLayout.bytes(pixels));
        session.releaseWithoutContext();
    }

    @Override
    public void pixelStorei(int pname, int param) {
        if (isAvailable()) session.textures.pixelStore(pname, param);
    }

    @Override
    public void texParameteri(int target, int pname, int param) {
        session.textureParams.texParameteri(target, pname, param);
    }

    @Override
    public void texParameterf(int target, int pname, float param) {
        session.textureParams.texParameterf(target, pname, param);
    }

    @Override
    public void texParameteriv(int target, int pname, IntBuffer params) {
        session.textureParams.texParameteriv(target, pname, params);
    }

    @Override
    public void texParameterfv(int target, int pname, FloatBuffer params) {
        session.textureParams.texParameterfv(target, pname, params);
    }

    @Override
    public int getTexParameteri(int target, int pname) {
        return session.textureParams.getTexParameteri(target, pname);
    }

    @Override
    public float getTexParameterf(int target, int pname) {
        return session.textureParams.getTexParameterf(target, pname);
    }

    @Override
    public int getTexLevelParameteri(int target, int level, int pname) {
        return session.textureParams.getTexLevelParameteri(target, level, pname);
    }

    @Override
    public void textureParameteri(int texture, int target, int pname, int param) {
        session.textureParams.textureParameteri(texture, pname, param);
    }

    @Override
    public void textureParameterf(int texture, int target, int pname, float param) {
        session.textureParams.textureParameterf(texture, pname, param);
    }

    @Override
    public void textureParameteriv(int texture, int target, int pname, IntBuffer params) {
        session.textureParams.textureParameteriv(texture, pname, params);
    }

    @Override
    public int getTextureParameteri(int texture, int target, int pname) {
        return session.textureParams.getTextureParameteri(texture, pname);
    }

    @Override
    public float getTextureParameterf(int texture, int target, int pname) {
        return session.textureParams.getTextureParameterf(texture, pname);
    }

    @Override
    public int getTextureLevelParameteri(int texture, int level, int pname) {
        return session.textureParams.getTextureLevelParameteri(texture, level, pname);
    }

    @Override
    public int genSamplers() {
        return session.samplers.genSamplers();
    }

    @Override
    public void deleteSamplers(int sampler) {
        changed(GLContextState.GEN_TEXTURE);
        if (!isAvailable()) return;
        session.samplers.deleteSamplers(sampler);
    }

    @Override
    public boolean isSampler(int sampler) {
        return session.samplers.isSampler(sampler);
    }

    @Override
    public void bindSampler(int unit, int sampler) {
        changed(GLContextState.GEN_TEXTURE);
        if (isAvailable()) session.samplers.bindSampler(unit, sampler);
    }

    @Override
    public void samplerParameteri(int sampler, int pname, int param) {
        session.samplers.samplerParameteri(sampler, pname, param);
    }

    @Override
    public void samplerParameterf(int sampler, int pname, float param) {
        session.samplers.samplerParameterf(sampler, pname, param);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        contextOp().textureReadback.getTexImage(target, level, format, type, pixels);
    }

    @Override
    public void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        contextOp().textureReadback.getTexImage(target, level, format, type, pixelBufferOffset);
    }

    @Override
    public void copyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY, int srcZ, int dstName, int dstTarget, int dstLevel, int dstX, int dstY, int dstZ, int srcWidth, int srcHeight, int srcDepth) {
        op().textureCopies.copyImageSubData(srcName, srcTarget, srcLevel, srcX, srcY, srcZ, dstName, dstTarget, dstLevel, dstX, dstY, dstZ, srcWidth, srcHeight, srcDepth);
        session.releaseWithoutContext();
    }

    @Override
    public void compressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border, ByteBuffer pixels) {
        textureCommands.compressedTexImage2D(target, level, internalFormat, width, height, border, pixels);
    }

    @Override
    public void compressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border, int imageSize, long data) {
        textureCommands.compressedTexImage2D(target, level, internalFormat, width, height, border, imageSize, data);
    }

    @Override
    public void compressedTexImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, ByteBuffer pixels) {
        textureCommands.compressedTexImage3D(target, level, internalFormat, width, height, depth, border, pixels);
    }

    @Override
    public void compressedTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, ByteBuffer pixels) {
        textureCommands.compressedTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, pixels);
    }

    @Override
    public void getCompressedTexImage(int target, int level, ByteBuffer pixels) {
        textureCommands.getCompressedTexImage(target, level, pixels);
    }

    @Override
    public void texStorage1D(int target, int levels, int internalFormat, int width) {
        textureCommands.texStorage1D(target, levels, internalFormat, width);
    }

    @Override
    public void texStorage3D(int target, int levels, int internalFormat, int width, int height, int depth) {
        textureCommands.texStorage3D(target, levels, internalFormat, width, height, depth);
    }

    @Override
    public void textureStorage1D(int texture, int levels, int internalFormat, int width) {
        textureCommands.textureStorage1D(texture, levels, internalFormat, width);
    }

    @Override
    public void textureStorage2D(int texture, int levels, int internalFormat, int width, int height) {
        textureCommands.textureStorage2D(texture, levels, internalFormat, width, height);
    }

    @Override
    public void textureStorage3D(int texture, int levels, int internalFormat, int width, int height, int depth) {
        textureCommands.textureStorage3D(texture, levels, internalFormat, width, height, depth);
    }

    @Override
    public void textureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        textureCommands.textureSubImage3D(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
    }

    @Override
    public void compressedTextureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, ByteBuffer pixels) {
        textureCommands.compressedTextureSubImage3D(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, pixels);
    }

    @Override
    public void copyTextureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        textureCommands.copyTextureSubImage3D(texture, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    @Override
    public void clearTexSubImage(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer data) {
        textureCommands.clearTexSubImage(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, type, data);
    }

    @Override
    public void textureParameterfv(int texture, int target, int pname, FloatBuffer params) {
        textureCommands.textureParameterfv(texture, target, pname, params);
    }

    @Override
    public void texParameterIiv(int target, int pname, IntBuffer params) {
        textureCommands.texParameterIiv(target, pname, params);
    }

    @Override
    public void texParameterIuiv(int target, int pname, IntBuffer params) {
        textureCommands.texParameterIuiv(target, pname, params);
    }

    @Override
    public void textureParameterIiv(int texture, int target, int pname, IntBuffer params) {
        textureCommands.textureParameterIiv(texture, target, pname, params);
    }

    @Override
    public void textureParameterIuiv(int texture, int target, int pname, IntBuffer params) {
        textureCommands.textureParameterIuiv(texture, target, pname, params);
    }

    @Override
    public void getTextureImage(int texture, int level, int format, int type, ByteBuffer pixels) {
        textureCommands.getTextureImage(texture, level, format, type, pixels);
    }

    @Override
    public void getCompressedTextureImage(int texture, int level, ByteBuffer pixels) {
        textureCommands.getCompressedTextureImage(texture, level, pixels);
    }

    @Override
    public void clearTexImage(int texture, int level, int format, int type) {
        op().textureCopies.clearTexImage(texture, level, format, type, null);
        session.releaseWithoutContext();
    }

    @Override
    public void texBuffer(int target, int internalFormat, int buffer) {
        session.texelBuffers.texBuffer(target, internalFormat, buffer);
    }

    public void texBufferRange(int target, int internalformat, int buffer, long offset, long size) {
        session.texelBuffers.texBufferRange(target, internalformat, buffer, offset, size);
    }

    @Override
    public int genFramebuffers() {
        return session.framebuffers.gen();
    }

    @Override
    public int createFramebuffers() {
        return session.framebuffers.gen();
    }

    @Override
    public void deleteFramebuffers(int framebuffer) {
        changed(GLContextState.GEN_FRAMEBUFFER);
        if (!isAvailable()) return;
        session.framebuffers.delete(framebuffer);
    }

    @Override
    public boolean isFramebuffer(int framebuffer) {
        return session.framebuffers.isFramebuffer(framebuffer);
    }

    @Override
    public void bindFramebuffer(int target, int framebuffer) {
        changed(GLContextState.GEN_FRAMEBUFFER);
        if (isAvailable()) session.framebuffers.bind(target, framebuffer);
    }

    @Override
    public void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        session.framebuffers.texture(2, target, attachment, textarget, texture, level, 0);
    }

    @Override
    public void framebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        session.framebuffers.texture(1, target, attachment, textarget, texture, level, 0);
    }

    @Override
    public void framebufferTexture3D(int target, int attachment, int textarget, int texture, int level, int zoffset) {
        session.framebuffers.texture(3, target, attachment, textarget, texture, level, zoffset);
    }

    @Override
    public void framebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        session.framebuffers.textureLayer(target, attachment, texture, level, layer);
    }

    @Override
    public void framebufferTexture(int target, int attachment, int texture, int level) {
        session.framebuffers.wholeTexture(target, attachment, texture, level);
    }

    @Override
    public void namedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        session.framebuffers.namedWholeTexture(framebuffer, attachment, texture, level);
    }

    @Override
    public int genRenderbuffers() {
        return session.framebuffers.genRenderbuffer();
    }

    @Override
    public void deleteRenderbuffers(int renderbuffer) {
        if (!isAvailable()) return;
        session.framebuffers.deleteRenderbuffer(renderbuffer);
    }

    @Override
    public boolean isRenderbuffer(int renderbuffer) {
        return session.framebuffers.renderbuffer(renderbuffer) != null;
    }

    @Override
    public void bindRenderbuffer(int target, int renderbuffer) {
        if (isAvailable()) session.framebuffers.bindRenderbuffer(renderbuffer);
    }

    @Override
    public void renderbufferStorage(int target, int internalformat, int width, int height) {
        session.framebuffers.renderbufferStorage(target, 0, internalformat, width, height);
    }

    @Override
    public void renderbufferStorageMultisample(int target, int samples, int internalformat, int width, int height) {
        session.framebuffers.renderbufferStorage(target, samples, internalformat, width, height);
    }

    @Override
    public void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
        session.framebuffers.framebufferRenderbuffer(target, attachment, renderbuffertarget, renderbuffer);
    }

    @Override
    public int checkFramebufferStatus(int target) {
        return session.framebuffers.status(target);
    }

    @Override
    public void drawBuffer(int mode) {
        changed(GLContextState.GEN_FRAMEBUFFER);
        session.framebuffers.drawBuffersChanged();
    }

    @Override
    public void drawBuffers(int buffer) {
        changed(GLContextState.GEN_FRAMEBUFFER);
        session.framebuffers.drawBuffersChanged();
    }

    @Override
    public void drawBuffers(IntBuffer bufs) {
        changed(GLContextState.GEN_FRAMEBUFFER);
        session.framebuffers.drawBuffersChanged();
    }

    @Override
    public void readBuffer(int mode) {
        changed(GLContextState.GEN_FRAMEBUFFER);
        session.framebuffers.readBufferChanged();
    }

    @Override
    public void namedFramebufferReadBuffer(int framebuffer, int mode) {
        changed(GLContextState.GEN_FRAMEBUFFER);
        session.framebuffers.namedBuffers(framebuffer);
    }

    @Override
    public void namedFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        changed(GLContextState.GEN_FRAMEBUFFER);
        session.framebuffers.namedBuffers(framebuffer);
    }

    @Override
    public boolean tryShowTexture(int texture) {
        return session.framebuffers.show(texture);
    }

    @Override
    public void clear(int mask) {
        contextOp().clears.clear(mask);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        contextOp().readPixels.readPixels(x, y, width, height, format, type, pixels);
    }

    @Override
    public void readPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) {
        contextOp().readPixels.readPixels(x, y, width, height, format, type, pixelBufferOffset);
    }

    @Override
    public void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        contextOp().blits.blitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    @Override
    public void blitNamedFramebuffer(int readFramebuffer, int drawFramebuffer, int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        contextOp().blits.blitNamedFramebuffer(readFramebuffer, drawFramebuffer, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    @Override
    public void copyTexImage1D(int target, int level, int internalFormat, int x, int y, int width, int border) {
        contextOp().copyTex.copyTexImage1D(target, level, internalFormat, x, y, width, border);
    }

    @Override
    public void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        contextOp().copyTex.copyTexImage2D(target, level, internalFormat, x, y, width, height, border);
    }

    @Override
    public void copyTexSubImage1D(int target, int level, int xoffset, int x, int y, int width) {
        contextOp().copyTex.copyTexSubImage1D(target, level, xoffset, x, y, width);
    }

    @Override
    public void copyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        contextOp().copyTex.copyTexSubImage2D(target, level, xoffset, yoffset, x, y, width, height);
    }

    @Override
    public void copyTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        contextOp().copyTex.copyTexSubImage3D(target, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    @Override
    public void copyTextureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        contextOp().copyTex.copyTextureSubImage2D(texture, target, level, xoffset, yoffset, x, y, width, height);
    }

    @Override
    public void generateMipmap(int target) {
        contextOp().mipmaps.generateMipmap(target);
    }

    @Override
    public void generateTextureMipmap(int texture) {
        op().mipmaps.generateTextureMipmap(texture);
        session.releaseWithoutContext();
    }

    @Override
    public int createShader(int type) {
        return programs().createShader(type);
    }

    @Override
    public void deleteShader(int shader) {
        if (isAvailable()) programs().deleteShader(shader);
    }

    @Override
    public boolean isShader(int obj) {
        return programs().isShader(obj);
    }

    @Override
    public void shaderSource(int shader, CharSequence source) {
        programs().shaderSource(shader, source);
    }

    @Override
    public void compileShader(int shader) {
        programs().compileShader(shader);
    }

    @Override
    public int getShaderi(int shader, int pname) {
        return programs().getShaderi(shader, pname);
    }

    @Override
    public String getShaderInfoLog(int shader, int maxLength) {
        return programs().getShaderInfoLog(shader, maxLength);
    }

    @Override
    public void getShaderInfoLog(int shader, IntBuffer length, ByteBuffer infoLog) {
        programs().getShaderInfoLog(shader, length, infoLog);
    }

    @Override
    public String getShaderSource(int shader, int maxLength) {
        return programs().getShaderSource(shader, maxLength);
    }

    @Override
    public void getShaderSource(int shader, IntBuffer length, ByteBuffer source) {
        programs().getShaderSource(shader, length, source);
    }

    @Override
    public int createProgram() {
        return programs().createProgram();
    }

    @Override
    public void deleteProgram(int program) {
        changed(GLContextState.GEN_SHADER);
        if (isAvailable()) programs().deleteProgram(program);
    }

    @Override
    public boolean isProgram(int obj) {
        return programs().isProgram(obj);
    }

    @Override
    public void attachShader(int program, int shader) {
        programs().attachShader(program, shader);
    }

    @Override
    public void detachShader(int program, int shader) {
        programs().detachShader(program, shader);
    }

    @Override
    public void getAttachedShaders(int program, IntBuffer count, IntBuffer shaders) {
        programs().getAttachedShaders(program, count, shaders);
    }

    @Override
    public void linkProgram(int program) {
        changed(GLContextState.GEN_SHADER);
        programs().linkProgram(program);
    }

    @Override
    public void useProgram(int program) {
        changed(GLContextState.GEN_SHADER);
        if (isAvailable()) programs().useProgram(session.knownRecorder(), GLStateManager.ctx(), program);
    }

    @Override
    public void validateProgram(int program) {
        programs().validateProgram(program);
    }

    @Override
    public int getProgrami(int program, int pname) {
        return programs().getProgrami(program, pname);
    }

    @Override
    public void getProgramiv(int program, int pname, IntBuffer params) {
        programs().getProgramiv(program, pname, params);
    }

    @Override
    public String getProgramInfoLog(int program, int maxLength) {
        return programs().getProgramInfoLog(program, maxLength);
    }

    @Override
    public void getProgramInfoLog(int program, IntBuffer length, ByteBuffer infoLog) {
        programs().getProgramInfoLog(program, length, infoLog);
    }

    @Override
    public String getActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        return programs().getActiveUniform(program, index, maxLength, sizeType);
    }

    @Override
    public void getActiveUniform(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        programs().getActiveUniform(program, index, length, size, type, name);
    }

    @Override
    public void getActiveAttrib(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        programs().getActiveAttrib(program, index, length, size, type, name);
    }

    @Override
    public String getActiveAttrib(int program, int index, int maxLength, IntBuffer sizeType) {
        return programs().getActiveAttrib(program, index, maxLength, sizeType);
    }

    @Override
    public void bindAttribLocation(int program, int index, CharSequence name) {
        programs().bindAttribLocation(program, index, name);
    }

    @Override
    public void bindFragDataLocation(int program, int colorNumber, CharSequence name) {
        programs().bindFragDataLocation(program, colorNumber, name);
    }

    @Override
    public int getAttribLocation(int program, CharSequence name) {
        return programs().getAttribLocation(program, name);
    }

    @Override
    public int getAttribLocation(int program, ByteBuffer name) {
        return programs().getAttribLocation(program, text(name));
    }

    @Override
    public int getUniformLocation(int program, CharSequence name) {
        return programs().getUniformLocation(program, name);
    }

    @Override
    public int getUniformLocation(int program, ByteBuffer name) {
        return programs().getUniformLocation(program, text(name));
    }

    @Override
    public int getUniformBlockIndex(int program, CharSequence name) {
        return programs().getUniformBlockIndex(program, name);
    }

    @Override
    public void uniformBlockBinding(int program, int blockIndex, int binding) {
        programs().uniformBlockBinding(program, blockIndex, binding);
    }

    @Override
    public boolean programHasFlatFragmentInputs(int program) {
        return programs().programHasFlatFragmentInputs(program);
    }

    private final ShaderTransformPostProcessor shaderPrewarmer = new ShaderTransformPostProcessor() {
        @Override
        public void onTransformed(String source, ShaderType stage) {
            onTransformed(source, null, 0, stage);
        }

        @Override
        public void onTransformed(String source, GLSLParser.Translation_unitContext tree, int headerLength, ShaderType stage) {
            if (isAvailable()) programs().prewarmShader(source, tree, headerLength, stage.id);
        }

        @Override
        public void clearCache() {
            if (isAvailable()) programs().clearShaderPrewarmCache();
        }
    };

    @Override
    public void onShaderPackReloaded(String pack) {
        programs().packReloaded(pack);
    }

    @Override
    public void uniform1ui(int location, int v0) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.unsigned(location, 1, v0, 0, 0, 0));
    }

    @Override
    public void uniform2ui(int location, int v0, int v1) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.unsigned(location, 2, v0, v1, 0, 0));
    }

    @Override
    public void uniform3ui(int location, int v0, int v1, int v2) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.unsigned(location, 3, v0, v1, v2, 0));
    }

    @Override
    public void uniform4ui(int location, int v0, int v1, int v2, int v3) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.unsigned(location, 4, v0, v1, v2, v3));
    }

    @Override
    public void uniform1d(int location, double value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniform1d(location, value));
    }

    @Override
    public void uniform1i(int location, int v0) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniform1i(location, v0, programs().unitLimit(e, location)));
    }

    @Override
    public void uniform1f(int location, float v0) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniform1f(location, v0));
    }

    @Override
    public void uniform1fv(int location, FloatBuffer values) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformfv(location, 1, values));
    }

    @Override
    public void uniform3fv(int location, float[] values) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformfv(location, 3, values));
    }

    @Override
    public void uniform4fv(int location, float[] values) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformfv(location, 4, values));
    }

    @Override
    public void uniform2f(int location, float v0, float v1) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniform2f(location, v0, v1));
    }

    @Override
    public void uniform2i(int location, int v0, int v1) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniform2i(location, v0, v1));
    }

    @Override
    public void uniform3f(int location, float v0, float v1, float v2) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniform3f(location, v0, v1, v2));
    }

    @Override
    public void uniform3i(int location, int v0, int v1, int v2) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniform3i(location, v0, v1, v2));
    }

    @Override
    public void uniform4f(int location, float v0, float v1, float v2, float v3) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniform4f(location, v0, v1, v2, v3));
    }

    @Override
    public void uniform4i(int location, int v0, int v1, int v2, int v3) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniform4i(location, v0, v1, v2, v3));
    }

    @Override
    public void uniform2(int location, FloatBuffer value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformfv(location, 2, value));
    }

    @Override
    public void uniform3(int location, FloatBuffer value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformfv(location, 3, value));
    }

    @Override
    public void uniform4(int location, FloatBuffer value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformfv(location, 4, value));
    }

    @Override
    public void uniform1iv(int location, IntBuffer value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformiv(location, 1, value, programs().unitLimit(e, location)));
    }

    @Override
    public void uniform2iv(int location, IntBuffer value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformiv(location, 2, value, programs().unitLimit(e, location)));
    }

    @Override
    public void uniform3iv(int location, IntBuffer value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformiv(location, 3, value, programs().unitLimit(e, location)));
    }

    @Override
    public void uniform4iv(int location, IntBuffer value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformiv(location, 4, value, programs().unitLimit(e, location)));
    }

    @Override
    public void uniformMatrix2(int location, boolean transpose, FloatBuffer matrices) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformMatrixfv(location, 2, transpose, matrices));
    }

    @Override
    public void uniformMatrix3(int location, boolean transpose, FloatBuffer value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformMatrixfv(location, 3, transpose, value));
    }

    @Override
    public void uniformMatrix4(int location, boolean transpose, FloatBuffer value) {
        final ProgramExecutable e = bound();
        if (e != null) GlErrors.record(e.uniforms.uniformMatrixfv(location, 4, transpose, value));
    }

    @Override
    public void getUniformfv(int program, int location, FloatBuffer params) {
        final VulkanProgram p = programs().linkedOrError(program);
        if (p != null) GlErrors.record(p.executable.uniforms.getfv(location, params));
    }

    @Override
    public void getUniformiv(int program, int location, IntBuffer params) {
        final VulkanProgram p = programs().linkedOrError(program);
        if (p != null) GlErrors.record(p.executable.uniforms.getiv(location, params));
    }

    private Programs programs() {
        return session.programs;
    }

    private @Nullable ProgramExecutable bound() {
        final RecorderState r = session.knownRecorder();
        final VulkanProgram p = r == null ? null : r.currentProgram;
        if (p != null && p.linked) return p.executable;
        GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
        return null;
    }

    private static String text(ByteBuffer name) {
        final int length = name.remaining();
        return MemoryUtil.memUTF8(name, length > 0 && name.get(name.limit() - 1) == 0 ? length - 1 : length);
    }

    @Override
    public void prepareDraw(int mode) {
        op().drawCall.prepare(GLStateManager.ctx(), mode);
    }

    @Override
    public void drawArrays(int mode, int first, int count) {
        session.draws.arrays(mode, first, count, 1);
    }

    @Override
    public void drawArraysInstanced(int mode, int first, int count, int primcount) {
        session.draws.arrays(mode, first, count, primcount);
    }

    @Override
    public void multiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        session.draws.multiArrays(mode, firsts, counts);
    }

    @Override
    public void drawElements(int mode, int count, int type, long indices) {
        session.draws.elements(mode, count, type, indices, 1, 0, 0);
    }

    @Override
    public void drawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        session.draws.elements(mode, count, type, indices, primcount, 0, 0);
    }

    @Override
    public void drawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        session.draws.elements(mode, count, type, indices, 1, baseVertex, 0);
    }

    @Override
    public void drawElementsInstancedBaseVertexBaseInstance(int mode, int count, int type, long indices, int primcount, int basevertex, int baseinstance) {
        session.draws.elements(mode, count, type, indices, primcount, basevertex, baseinstance);
    }

    @Override
    public void multiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        session.draws.multiElements(mode, pCount, type, pIndices, drawcount, pBaseVertex);
    }

    @Override
    public void multiDrawArraysIndirect(int mode, long indirect, int drawcount, int stride) {
        session.draws.indirect(mode, false, 0, indirect, drawcount, stride);
    }

    @Override
    public void multiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        session.draws.indirect(mode, true, type, indirect, drawcount, stride);
    }

    @Override
    public void drawRangeElements(int mode, int start, int end, int count, int type, long indices) {
        if (rejectsRange(start, end)) return;
        super.drawRangeElements(mode, start, end, count, type, indices);
    }

    @Override
    public void drawRangeElementsBaseVertex(int mode, int start, int end, int count, int type, long indices, int baseVertex) {
        if (rejectsRange(start, end)) return;
        super.drawRangeElementsBaseVertex(mode, start, end, count, type, indices, baseVertex);
    }

    private static boolean rejectsRange(int start, int end) {
        if (Integer.compareUnsigned(end, start) >= 0) return false;
        GLStateManager.recordError(GL11.GL_INVALID_VALUE);
        return true;
    }

    @Override
    public void dispatchCompute(int numGroupsX, int numGroupsY, int numGroupsZ) {
        session.dispatches.dispatchCompute(numGroupsX, numGroupsY, numGroupsZ);
    }

    @Override
    public void dispatchComputeIndirect(long offset) {
        session.dispatches.dispatchComputeIndirect(offset);
    }

    @Override
    public void memoryBarrier(int barriers) {
        session.dispatches.memoryBarrier(barriers);
    }

    @Override
    public int genQueries() {
        return session.queries.gen();
    }

    @Override
    public void deleteQueries(int id) {
        if (!isAvailable()) return;
        session.queries.delete(id);
    }

    @Override
    public boolean isQuery(int query) {
        return session.queries.isQuery(query);
    }

    @Override
    public void beginQuery(int target, int id) {
        session.queries.begin(target, id);
    }

    @Override
    public void endQuery(int target) {
        session.queries.end(target);
    }

    @Override
    public void queryCounter(int id, int target) {
        session.queries.counter(id, target);
    }

    @Override
    public void getQueryObjectui(int id, int pname, IntBuffer params) {
        final long value = session.queries.get(id, pname);
        if (value != QueryManager.NOTHING) params.put(params.position(), (int) Math.min(value, MAX_UINT));
    }

    @Override
    public int getQueryObjectui(int id, int pname) {
        return (int) getQueryObjectui64(id, pname);
    }

    @Override
    public void getQueryObjecti(int id, int pname, IntBuffer params) {
        params.put(params.position(), getQueryObjecti(id, pname));
    }

    @Override
    public int getQueryObjecti(int id, int pname) {
        return (int) Math.min(getQueryObjectui64(id, pname), Integer.MAX_VALUE);
    }

    @Override
    public long getQueryObjectui64(int id, int pname) {
        final long value = session.queries.get(id, pname);
        return value == QueryManager.NOTHING ? 0L : value;
    }

    @Override
    public long currentTimestamp() {
        return session.queries.gpuTimestamp();
    }
}
