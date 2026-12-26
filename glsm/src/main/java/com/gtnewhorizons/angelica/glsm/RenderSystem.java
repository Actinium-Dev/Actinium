package com.gtnewhorizons.angelica.glsm;

import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL13;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.glsm.stacks.TextureBindingStack;
import com.gtnewhorizons.angelica.glsm.debug.capture.TextureAllocations;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareDiscoveryBridge;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareQuirk;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import com.gtnewhorizons.angelica.glsm.dsa.DSAARB;
import com.gtnewhorizons.angelica.glsm.dsa.DSAAccess;
import com.gtnewhorizons.angelica.glsm.dsa.DSACore;
import com.gtnewhorizons.angelica.glsm.dsa.DSAEXT;
import com.gtnewhorizons.angelica.glsm.dsa.DSAUnsupported;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandPhase;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.mitchej123.lwjgl.GLExtension;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3i;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * This class is responsible for abstracting calls to OpenGL and asserting that calls are run on the render thread.
 */
public class RenderSystem {
    /** Bind-based fallback until {@link #initRenderer()} detects a DSA flavour, so pre-init callers never see null. */
    private static DSAAccess dsaState = new DSAUnsupported();
    private static boolean supportsCompute;
    private static boolean supportsImageLoadStore;
    private static boolean supportsSSBO;
    private static boolean supportsBufferStorage;
    private static boolean supportsClearTexture;
    private static boolean supportsStencilTexturing;
    private static boolean supportsTextureStorage;
    private static boolean supportsFloat32LinearFiltering;
    private static boolean supportsTesselation;
    private static boolean supportsSamplerObjects;
    private static boolean supportsProgramBinary;
    private static int maxImageUnits;
    private static int maxSSBOBindings;
    private static int maxGlslVersion;
    private static boolean supportsGpuShader4;

    private static volatile boolean isGLES;
    private static volatile int glesVersion;
    private static volatile boolean versionDetected;
    private static volatile int headlessClipDistanceLimitForTesting;

    private static volatile boolean isLTW;

    private static volatile Boolean snormFormatsForTesting;
    private static volatile Boolean packedFloatRenderableForTesting;

    // Sampler object state tracking (null if unsupported)
    private static int[] samplers;

    private static final Pattern SEMVER_PATTERN = Pattern.compile("(\\d+)\\.(\\d{1,2}).*");

    private RenderSystem() {}

    private static boolean rendererInitialized;
    private static boolean coreProfile;

    public static boolean isCoreProfile() {
        return coreProfile;
    }

    static void setContextProfile(int profileMask) {
        coreProfile = (profileMask & GL32.GL_CONTEXT_CORE_PROFILE_BIT) != 0;
    }

    /** These flags have no driver state to query in a desktop core profile. */
    public static boolean isRasterCapabilityEmulated(int cap) {
        return coreProfile && switch (cap) {
            case GL11.GL_POINT_SMOOTH, GL11.GL_LINE_STIPPLE, GL11.GL_POLYGON_STIPPLE, GL11.GL_INDEX_LOGIC_OP -> true;
            default -> false;
        };
    }

    static boolean disableDsaForDriver(Vendor vendor, String osName) {
        return vendor == Vendor.INTEL && osName.regionMatches(true, 0, "Windows", 0, 7);
    }

    private static DSAAccess selectDsa() {
        if (isGLES) {
            GLStateManager.LOGGER.info("GLES context, using bind-based texture operations.");
            return new DSAUnsupported();
        }
        // Intel's Windows driver can stall on DSA operations (Angelica #1718).
        if (isOpenGL() && disableDsaForDriver(GLStateManager.getVENDOR(), System.getProperty("os.name", ""))) {
            GLStateManager.LOGGER.info("Detected Intel drivers on Windows, disabling DSA.");
            return new DSAUnsupported();
        }
        try {
            if (GLStateManager.capabilities.OpenGL45) {
                GLStateManager.LOGGER.info("OpenGL 4.5 detected, enabling DSA.");
                return Runtime.version().feature() > 8 && GLStateManager.capabilities.GL_EXT_direct_state_access
                        ? new DSAEXT() : new DSACore();
            }
        } catch (NoSuchFieldError missingCapability) {
            GLStateManager.LOGGER.debug("OpenGL 4.5 capability unavailable, checking ARB DSA.", missingCapability);
        }
        // lwjglx omits the ARB capability field.
        try {
            if (hasExtension("GL_ARB_direct_state_access")) {
                GLStateManager.LOGGER.info("ARB_direct_state_access detected, enabling DSA.");
                return new DSAARB();
            }
        } catch (NoSuchFieldError missingCapability) {
            GLStateManager.LOGGER.debug("ARB DSA probe unavailable.", missingCapability);
        }
        GLStateManager.LOGGER.info("No DSA support detected, falling back to legacy OpenGL.");
        return new DSAUnsupported();
    }

    public static void initRenderer() {
        if (rendererInitialized) return;
        rendererInitialized = true;

        if (isGLES()) {
            GLStateManager.LOGGER.info("OpenGL ES {}.{} detected", glesVersion / 100, (glesVersion / 10) % 10);
        }

        dsaState = selectDsa();
        BackendManager.init();

        supportsCompute = supportsCompute();
        supportsTesselation = glesVersion >= 320 || GLStateManager.capabilities.GL_ARB_tessellation_shader || GLStateManager.capabilities.OpenGL40;

        supportsImageLoadStore = glesVersion >= 310 || GLStateManager.capabilities.OpenGL42
                || GLStateManager.capabilities.GL_ARB_shader_image_load_store
                || GLStateManager.capabilities.GL_EXT_shader_image_load_store;
        supportsSSBO = supportsIndexedBufferTarget(GL43.GL_SHADER_STORAGE_BUFFER);
        supportsBufferStorage = !isGLES && (GLStateManager.capabilities.OpenGL44 || GLStateManager.capabilities.GL_ARB_buffer_storage);
        supportsClearTexture = isGLES || GLStateManager.capabilities.OpenGL44 || GLStateManager.capabilities.GL_ARB_clear_texture;
        supportsStencilTexturing = glesVersion >= 310 || GLStateManager.capabilities.OpenGL43 || GLStateManager.capabilities.GL_ARB_stencil_texturing;
        supportsTextureStorage = isGLES ? glesVersion >= 300
            : GLStateManager.capabilities.OpenGL42 || GLStateManager.capabilities.GL_ARB_texture_storage;
        supportsFloat32LinearFiltering = !isGLES || hasExtension("GL_OES_texture_float_linear");
        hasClipCullDistance();

        maxImageUnits = supportsImageLoadStore ? RENDER_BACKEND.getInteger(GL42.GL_MAX_IMAGE_UNITS) : 0;
        maxSSBOBindings = supportsSSBO ? RENDER_BACKEND.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) : 0;

        supportsSamplerObjects = glesVersion >= 300 || GLStateManager.capabilities.OpenGL33 || GLStateManager.capabilities.GL_ARB_sampler_objects;
        if (supportsSamplerObjects) {
            samplers = new int[RENDER_BACKEND.getInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS)];
        }

        supportsProgramBinary = RENDER_BACKEND.supportsProgramBinary();

        maxGlslVersion = Integer.parseInt(parseGlVersionString(RENDER_BACKEND.getString(GL20.GL_SHADING_LANGUAGE_VERSION)));
        supportsGpuShader4 = GLStateManager.capabilities.GL_EXT_gpu_shader4;

        GLStateManager.LOGGER.info("Max GLSL version: {}, GPU Shader4: {}", maxGlslVersion, supportsGpuShader4);
        GLStateManager.LOGGER.info("Image Load/Store: {}, Max Image Units: {}", supportsImageLoadStore, maxImageUnits);
        GLStateManager.LOGGER.info("SSBO: {}, Max SSBO Bindings: {}", supportsSSBO, maxSSBOBindings);
        GLStateManager.LOGGER.info("Buffer Storage: {}, Clear Texture: {}, Sampler Objects: {}", supportsBufferStorage, supportsClearTexture, supportsSamplerObjects);
        GLStateManager.LOGGER.info("Program Binary: {}", supportsProgramBinary);

        if (isGLES) {
            GLStateManager.LOGGER.info("GL ES context detected, enabling shader transformer.");
            ShaderManager.getInstance().enable();
        } else if (GLStateManager.capabilities.OpenGL32) {
            setContextProfile(RENDER_BACKEND.getInteger(GL32.GL_CONTEXT_PROFILE_MASK));
            if (coreProfile) {
                GLStateManager.LOGGER.info("GL 3.3 core profile detected, enabling FFP shader emulation.");
                ShaderManager.getInstance().enable();
            }
        }

        if (!ShaderManager.getInstance().isEnabled()) {
            GLStateManager.LOGGER.info("Enabling FFP shader emulation for streaming tessellator rendering.");
            ShaderManager.getInstance().enable();
        }
    }

    public static void generateMipmaps(int texture, int mipmapTarget) {
        GLStateManager.rejectExitCapture();
        GLStateManager.recordGpuCommand(GpuCommandType.GENERATE_MIPMAP, GpuCommandPhase.BEGIN, texture, mipmapTarget);
        dsaState.generateMipmaps(texture, mipmapTarget);
        GLStateManager.recordGpuCommand(GpuCommandType.GENERATE_MIPMAP, GpuCommandPhase.END, texture, mipmapTarget);
        GLStateManager.gpuCheckpoint(GpuCommandType.GENERATE_MIPMAP);
    }

    public static void bindAttributeLocation(int program, int index, CharSequence name) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.bindAttribLocation(program, index, name);
    }

    public static void texImage2D(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, @Nullable ByteBuffer pixels) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        internalformat = GLStateManager.changeFormatIfDeprecated(internalformat, type);
        type = GLStateManager.remapPixelTypeForGLES(format, type);
        GLSMTextures.glBindTexture(target, texture);
        GLStateManager.suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texImage2D(target, level, internalformat, width, height, border, format, type, pixels);
            TextureAllocations.boundImage("tex_image_2d", target, level, internalformat, width, height, 1);
        } finally {
            GLStateManager.restorePixelUnpackBuffer();
        }
        if (target == GL11.GL_TEXTURE_2D && level == 0) {
            TextureInfoCache.INSTANCE.onTexImage2D(target, level, internalformat, width, height, border, format, type, pixels);
        }
    }

    public static void uniformMatrix4fv(int location, boolean transpose, FloatBuffer matrix) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniformMatrix4(location, transpose, matrix);
    }

    public static void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        DeferredTextureBinding.consume();
        GLSMTextures.glCopyTexImage2D(target, level, internalFormat, x, y, width, height, border);
    }

    public static void uniform1f(int location, float v0) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform1f(location, v0);
    }

    public static void uniform1i(int location, int v0) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform1i(location, v0);
    }

    public static void uniform2f(int location, float v0, float v1) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform2f(location, v0, v1);
    }

    public static void uniform2i(int location, int v0, int v1) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform2i(location, v0, v1);
    }

    public static void uniform3f(int location, float v0, float v1, float v2) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform3f(location, v0, v1, v2);
    }

    public static void uniform3i(int location, int v0, int v1, int v2) {RENDER_BACKEND.uniform3i(location, v0, v1, v2);}

    public static void uniform4f(int location, float v0, float v1, float v2, float v3) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform4f(location, v0, v1, v2, v3);
    }

    public static void uniform4i(int location, int v0, int v1, int v2, int v3) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.uniform4i(location, v0, v1, v2, v3);
    }

    public static int getAttribLocation(int programId, String name) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getAttribLocation(programId, name);
    }

    public static int getUniformLocation(int programId, String name) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getUniformLocation(programId, name);
    }

    public static void texParameteriv(int texture, int target, int pname, IntBuffer params) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        dsaState.texParameteriv(texture, target, pname, params);
    }

    public static void copyTexSubImage2D(int destTexture, int target, int i, int i1, int i2, int i3, int i4, int width, int height) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        GLStateManager.recordGpuCommand(GpuCommandType.COPY_TEX_SUB_IMAGE_2D, GpuCommandPhase.BEGIN, destTexture, packDimensions(width, height));
        dsaState.copyTexSubImage2D(destTexture, target, i, i1, i2, i3, i4, width, height);
        GLStateManager.recordGpuCommand(GpuCommandType.COPY_TEX_SUB_IMAGE_2D, GpuCommandPhase.END, destTexture, packDimensions(width, height));
        GLStateManager.gpuCheckpoint(GpuCommandType.COPY_TEX_SUB_IMAGE_2D);
    }

    public static void texParameteri(int texture, int target, int pname, int param) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        dsaState.texParameteri(texture, target, pname, param);
    }

    public static void texParameterf(int texture, int target, int pname, float param) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        dsaState.texParameterf(texture, target, pname, param);
    }

    public static void textureImage2D(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        GLStateManager.rejectExitCapture();
        dsaState.textureImage2D(texture, target, level, internalformat, width, height, border, format, type, pixels);
        TextureAllocations.image("texture_image_2d", texture, target, level, internalformat, width, height, 1);
    }

    public static void textureImage2D(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        GLStateManager.rejectExitCapture();
        dsaState.textureImage2D(texture, target, level, internalformat, width, height, border, format, type, pixels);
        TextureAllocations.image("texture_image_2d", texture, target, level, internalformat, width, height, 1);
    }

    public static void textureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        GLStateManager.rejectExitCapture();
        dsaState.textureSubImage2D(texture, target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    public static void textureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        GLStateManager.rejectExitCapture();
        dsaState.textureSubImage2D(texture, target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    public static void texImage1D(int texture, int target, int level, int internalformat, int width, int border, int format, int type, ByteBuffer pixels) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        internalformat = GLStateManager.changeFormatIfDeprecated(internalformat, type);
        type = GLStateManager.remapPixelTypeForGLES(format, type);
        GLStateManager.glBindTexture(target, texture);
        GLStateManager.suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texImage1D(target, level, internalformat, width, border, format, type, pixels);
            TextureAllocations.boundImage("tex_image_1d", target, level, internalformat, width, 1, 1);
            if (level == 0) TextureInfoCache.INSTANCE.onTextureStorage(texture, target, internalformat, width, 1);
        } finally {
            GLStateManager.restorePixelUnpackBuffer();
        }
    }

    public static void texImage3D(int texture, int target, int level, int internalformat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        internalformat = GLStateManager.changeFormatIfDeprecated(internalformat, type);
        type = GLStateManager.remapPixelTypeForGLES(format, type);
        GLStateManager.recordGpuCommand(GpuCommandType.TEX_IMAGE_3D, GpuCommandPhase.BEGIN, texture, packDimensions(width, height));
        GLStateManager.glBindTexture(target, texture);
        GLStateManager.suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texImage3D(target, level, internalformat, width, height, depth, border, format, type, pixels);
            TextureAllocations.boundImage("tex_image_3d", target, level, internalformat, width, height, depth);
            if (level == 0) TextureInfoCache.INSTANCE.onTextureStorage(texture, target, internalformat, width, height);
        } finally {
            GLStateManager.restorePixelUnpackBuffer();
        }
        GLStateManager.recordGpuCommand(GpuCommandType.TEX_IMAGE_3D, GpuCommandPhase.END, texture, packDimensions(width, height));
        GLStateManager.gpuCheckpoint(GpuCommandType.TEX_IMAGE_3D);
    }

    public static String getProgramInfoLog(int program) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getProgramInfoLog(program, RENDER_BACKEND.getProgrami(program, GL20.GL_INFO_LOG_LENGTH));
    }

    public static String getShaderInfoLog(int shader) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getShaderInfoLog(shader, RENDER_BACKEND.getShaderi(shader, GL20.GL_INFO_LOG_LENGTH));
    }

    public static void drawBuffers(int framebuffer, IntBuffer buffers) {
        GLStateManager.rejectExitCapture();
        dsaState.drawBuffers(framebuffer, buffers);
    }

    public static void readBuffer(int framebuffer, int buffer) {
        GLStateManager.rejectExitCapture();
        dsaState.readBuffer(framebuffer, buffer);
    }

    public static String getActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        GLStateManager.rejectExitCapture();
        return RENDER_BACKEND.getActiveUniform(program, index, maxLength, sizeType);
    }

    public static void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.readPixels(x, y, width, height, format, type, pixels);
    }

    public static void bufferData(int target, FloatBuffer data, int usage) {
        RENDER_BACKEND.bufferData(target, data, usage);
        CaptureResources.bufferData(target, (long) data.remaining() * Float.BYTES, usage);
    }

    public static int bufferStorage(int target, FloatBuffer data, int usage) {
        GLStateManager.rejectExitCapture();
        return CaptureResources.createdBuffer(dsaState.bufferStorage(target, data, usage),
            (long) data.remaining() * Float.BYTES, usage);
    }

    public static void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.vertexAttrib4f(index, v0, v1, v2, v3);
        GLSMCurrentAttribs.cacheEntityAttrib(index, v0, v1, v2, v3);
    }

    public static void detachShader(int program, int shader) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.detachShader(program, shader);
    }

    public static void framebufferTexture2D(int fb, int fbtarget, int attachment, int target, int texture, int levels) {
        GLStateManager.rejectExitCapture();
        dsaState.framebufferTexture2D(fb, fbtarget, attachment, target, texture, levels);
    }

    public static int getTexParameteri(int texture, int target, int pname) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        return dsaState.getTexParameteri(texture, target, pname);
    }

    public static int getTexLevelParameteri(int texture, int level, int pname) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        return dsaState.getTexLevelParameteri(texture, level, pname);
    }

    public static void bindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        GLSMTextures.glBindImageTexture(unit, texture, level, layered, layer, access, format);
    }

    public static int getMaxImageUnits() {
        return maxImageUnits;
    }

    public static boolean supportsImageLoadStore() {
        return supportsImageLoadStore;
    }

    public static boolean isOpenGL() { return RENDER_BACKEND.isOpenGL(); }
    public static boolean requiresSpirvShaders() { return RENDER_BACKEND.requiresSpirvShaders(); }
    public static boolean requiresSamplerAliasDedup() { return RENDER_BACKEND.requiresSamplerAliasDedup(); }
    public static boolean requiresLocalZeroInit() { return RENDER_BACKEND.requiresLocalZeroInit(); }
    public static boolean requiresClipDistanceMask() { return RENDER_BACKEND.requiresClipDistanceMask(); }
    public static boolean supportsGraphicsStageStorageWrites() { return RENDER_BACKEND.supportsGraphicsStageStorageWrites(); }
    public static boolean supportsIntegerTextureSampling() { return RENDER_BACKEND.supportsIntegerTextureSampling(); }
    public static List<String> shaderPackMacros() { return RENDER_BACKEND.shaderPackMacros(); }
    public static boolean hidesMacOsFromShaderPacks() { return RENDER_BACKEND.hidesMacOsFromShaderPacks(); }
    public static boolean prefersUnorderedBufferWrites() { return RENDER_BACKEND.prefersUnorderedBufferWrites(); }
    public static boolean supportsOcclusionQueries() { return RENDER_BACKEND.supportsOcclusionQueries(); }

    public static boolean isClipDistanceEmulated() {
        return !hasClipCullDistance();
    }

    public static boolean hasClipCullDistance() {
        if (!RENDER_BACKEND.hasContextOnThread()) {
            return headlessClipDistanceLimitForTesting >= GLStateManager.MAX_CLIP_PLANES;
        }
        final GLContextState context = GLStateManager.ctx();
        int limit = context.nativeClipDistanceLimit;
        if (limit < 0) {
            final String version = RENDER_BACKEND.getString(GL11.GL_VERSION);
            if (version == null) return false;
            final boolean gles = version.startsWith("OpenGL ES ");
            final boolean mobileGlues = version.contains("MobileGlues") || hasExtension("GL_MG_mobileglues");
            final boolean available = resolveClipCullDistanceSupport(hasExtension("GL_EXT_clip_cull_distance"), gles, mobileGlues);
            limit = available ? RENDER_BACKEND.getInteger(GL30.GL_MAX_CLIP_DISTANCES) : 0;
            context.nativeClipDistanceLimit = limit;
            if (limit < GLStateManager.MAX_CLIP_PLANES) {
                GLStateManager.LOGGER.info("Emulating clip distances (native clip distances: {}, required: {})", limit, GLStateManager.MAX_CLIP_PLANES);
            }
        }
        return limit >= GLStateManager.MAX_CLIP_PLANES;
    }

    /**
     * GLSL ES and MobileGlues require GL_EXT_clip_cull_distance even when reporting a desktop version.
     */
    static boolean resolveClipCullDistanceSupport(boolean frontendHasExtension, boolean isGLES, boolean isMobileGlues) {
        return frontendHasExtension || (!isGLES && !isMobileGlues);
    }

    public static boolean hasExtension(String name) {
        final int count = GLSMQueries.glGetInteger(GL30.GL_NUM_EXTENSIONS);
        for (int i = 0; i < count; i++) {
            if (name.equals(GLSMQueries.glGetStringi(GL11.GL_EXTENSIONS, i))) return true;
        }
        return false;
    }

    public static boolean isGLES() {
        if (!versionDetected) detectVersion();
        return isGLES;
    }

    public static boolean supportsFloat32LinearFiltering() {
        return !isGLES() || supportsFloat32LinearFiltering;
    }

    public static boolean isLTW() {
        if (Boolean.getBoolean("angelica.disableLtwWorkaround")) return false;
        if (!versionDetected) detectVersion();
        return HardwareDiscoveryBridge.isQuirkEnabled(HardwareQuirk.LTW_BGRA_TEXIMAGE_WORKAROUND, isLTW);
    }

    private static synchronized void detectVersion() {
        // A shader worker may run before the first context. LWJGL aborts on a missing glGetString pointer.
        if (versionDetected || !RENDER_BACKEND.hasContextOnThread()) return;
        final String version = RENDER_BACKEND.getString(GL11.GL_VERSION);
        if (version == null) return;
        if (version.startsWith("OpenGL ES ")) {
            glesVersion = Integer.parseInt(parseGlVersionString(version));
            isGLES = true;
        }
        isLTW = LTWWorkaround.isLtwVersionString(version);
        versionDetected = true;
    }

    public static boolean supportsSSBO() {
        return supportsSSBO;
    }

    static boolean supportsIndexedBufferTarget(int target) {
        if (target != GL43.GL_SHADER_STORAGE_BUFFER && target != GL42.GL_ATOMIC_COUNTER_BUFFER) return true;
        if (isGLES()) return glesVersion >= 310;
        // Indexed bindings can be queried before renderer initialization.
        final ContextCapabilities caps = GLStateManager.capabilities;
        if (target == GL43.GL_SHADER_STORAGE_BUFFER) {
            return caps != null
                ? caps.OpenGL43 || caps.GL_ARB_shader_storage_buffer_object
                : LWJGL.isOpenGLVersionSupported(4, 3) || LWJGL.isExtensionSupported(GLExtension.ARB_shader_storage_buffer_object);
        }
        return caps != null
            ? caps.OpenGL42 || caps.GL_ARB_shader_atomic_counters
            : LWJGL.isOpenGLVersionSupported(4, 2) || LWJGL.isExtensionSupported(GLExtension.ARB_shader_atomic_counters);
    }

    public static boolean supportsBufferStorage() {
        return supportsBufferStorage;
    }

    public static boolean supportsClearTexture() {
        return supportsClearTexture;
    }

    /** Whether {@code GL_DEPTH_STENCIL_TEXTURE_MODE} exists, so a rescued stencil texture keeps its default mode. */
    public static boolean supportsStencilTexturing() {
        return supportsStencilTexturing;
    }

    /** Whether immutable storage is in use, in which case a released texture keeps its immutable levels. */
    public static boolean supportsTextureStorage() {
        return supportsTextureStorage;
    }

    public static int getMaxSSBOBindings() {
        return maxSSBOBindings;
    }

    public static void getProgramiv(int program, int value, IntBuffer storage) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.getProgramiv(program, value, storage);
    }

    public static void dispatchCompute(int workX, int workY, int workZ) {
        GLStateManager.rejectExitCapture();
        GLStateManager.recordGpuCommand(GpuCommandType.DISPATCH_COMPUTE, workX, workY << 16 | workZ & 0xFFFF);
        RENDER_BACKEND.dispatchCompute(workX, workY, workZ);
    }

    public static void dispatchCompute(Vector3i workGroups) {
        dispatchCompute(workGroups.x, workGroups.y, workGroups.z);
    }

    public static void dispatchComputeIndirect(long offset) {
        GLStateManager.rejectExitCapture();
        GLStateManager.recordGpuCommand(GpuCommandType.DISPATCH_COMPUTE_INDIRECT, (int) (offset >>> 32), (int) offset);
        RENDER_BACKEND.dispatchComputeIndirect(offset);
    }

    public static void bindBuffer(int target, int buffer) {
        GLSMBuffers.glBindBuffer(target, buffer);
    }

    /** Fragment image stores need barriers even when the context lacks compute shaders. */
    public static void imageMemoryBarrier(int barriers) {
        GLStateManager.rejectExitCapture();
        if (supportsImageLoadStore) {
            RENDER_BACKEND.memoryBarrier(barriers);
        }
    }

    public static void memoryBarrier(int barriers) {
        GLStateManager.rejectExitCapture();
        if (supportsCompute) {
            RENDER_BACKEND.memoryBarrier(barriers);
        }
    }

    public static boolean supportsBufferBlending() {
        return glesVersion >= 320 || GLStateManager.capabilities.GL_ARB_draw_buffers_blend || GLStateManager.capabilities.OpenGL40;
    }

    public static void disableBufferBlend(int buffer) {
        GLSMEnable.glDisablei(GL11.GL_BLEND, buffer);
    }

    public static void enableBufferBlend(int buffer) {
        GLSMEnable.glEnablei(GL11.GL_BLEND, buffer);
    }

    public static void blendFuncSeparatei(int buffer, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        GLSMBlend.glBlendFuncSeparatei(buffer, srcRGB, dstRGB, srcAlpha, dstAlpha);
    }

    public static void bindTextureToUnit(int unit, int texture) {
        bindTextureToUnit(GL11.GL_TEXTURE_2D, unit, texture);
    }

    public static void bindTextureToUnit(int target, int unit, int texture) {
        DeferredTextureBinding.consume();
        final GLContextState glCtx = GLStateManager.ctx();
        if (unit < 0 || unit >= GLStateManager.MAX_ACTIVE_TEXTURE_UNITS) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        final int slot = TextureTargets.index(target);
        if (slot < 0) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        if (unit == 0) GLStateManager.recordExitTextureBind(target, 0);
        final boolean caching = GLStateManager.isCachingEnabled();
        final TextureBindingStack bindings = caching ? glCtx.textures.getTextureUnitBindings(unit) : null;
        if (caching && !GLStateManager.BYPASS_CACHE && bindings.getBindingAt(slot) == texture
            && !bindings.needsReplay(slot) && !GLSMTextureLifetime.isDeferredDelete(texture)
            && !(target == GL11.GL_TEXTURE_2D && texture == 0 && GLSMTextures.needs2DBindingQuery(bindings))) return;
        if (unit != 0) GLStateManager.beforeUncapturedStateChange();
        if (texture > 0 && dsaState instanceof DSAARB && GLSMTextureLifetime.knownTargetOf(texture) == target
            && !GLSMTextureLifetime.isDeferredDelete(texture)) {
            RENDER_BACKEND.bindTextureUnit(unit, texture);
            if (caching) {
                glCtx.invalidateModelDrawInputs();
                bindings.beforeModify();
                bindings.setBinding(texture, target);
                bindings.markApplied(slot);
                if (unit > glCtx.maxBoundTextureUnit) glCtx.maxBoundTextureUnit = unit;
            }
            GLSMTextures.notifyTextureBindSync(target, unit, texture);
        } else {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GLSMTextures.glBindTexture(target, texture);
        }
    }

    static boolean supportsNativeTextureUnitBinding() {
        return dsaState instanceof DSAARB || !RENDER_BACKEND.isOpenGL();
    }

    static int textureBindingTargets() {
        final var caps = GLStateManager.capabilities;
        int targets = (1 << TextureTargets.TARGET_COUNT) - 1;
        if (isGLES) {
            targets &= ~(1 << TextureTargets.index(GL11.GL_TEXTURE_1D) | 1 << TextureTargets.index(GL30.GL_TEXTURE_1D_ARRAY)
                | 1 << TextureTargets.index(GL31.GL_TEXTURE_RECTANGLE));
            if (glesVersion < 320) targets &= ~(1 << TextureTargets.index(GL31.GL_TEXTURE_BUFFER)
                | 1 << TextureTargets.index(GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY) | 1 << TextureTargets.index(GL40.GL_TEXTURE_CUBE_MAP_ARRAY));
            if (glesVersion < 310) targets &= ~(1 << TextureTargets.index(GL32.GL_TEXTURE_2D_MULTISAMPLE));
        } else if (caps != null && RENDER_BACKEND.isOpenGL()) {
            if (!caps.OpenGL30 && !caps.GL_EXT_texture_array) targets &= ~(1 << TextureTargets.index(GL30.GL_TEXTURE_1D_ARRAY)
                | 1 << TextureTargets.index(GL30.GL_TEXTURE_2D_ARRAY));
            if (!caps.OpenGL31 && !caps.GL_ARB_texture_buffer_object) targets &= ~(1 << TextureTargets.index(GL31.GL_TEXTURE_BUFFER));
            if (!caps.OpenGL31 && !caps.GL_ARB_texture_rectangle) targets &= ~(1 << TextureTargets.index(GL31.GL_TEXTURE_RECTANGLE));
            if (!caps.OpenGL32 && !caps.GL_ARB_texture_multisample) targets &= ~(1 << TextureTargets.index(GL32.GL_TEXTURE_2D_MULTISAMPLE)
                | 1 << TextureTargets.index(GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY));
            if (!caps.OpenGL40 && !caps.GL_ARB_texture_cube_map_array) targets &= ~(1 << TextureTargets.index(GL40.GL_TEXTURE_CUBE_MAP_ARRAY));
        }
        return targets;
    }

    public static final FloatBuffer PROJECTION_MATRIX_BUFFER = BufferUtils.createFloatBuffer(16);

    public static void setupProjectionMatrix(Matrix4f matrix) {
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glPushMatrix();
        matrix.get(0, PROJECTION_MATRIX_BUFFER);
        GLSMMatrices.glLoadMatrix(PROJECTION_MATRIX_BUFFER);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
    }

    public static void restoreProjectionMatrix() {
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glPopMatrix();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
    }

    public static void blitFramebuffer(int source, int dest, int offsetX, int offsetY, int width, int height, int offsetX2, int offsetY2, int width2,
            int height2, int bufferChoice, int filter) {
        GLStateManager.recordGpuCommand(GpuCommandType.BLIT_FRAMEBUFFER, GpuCommandPhase.BEGIN, source, dest);
        dsaState.blitFramebuffer(source, dest, offsetX, offsetY, width, height, offsetX2, offsetY2, width2, height2, bufferChoice, filter);
        GLStateManager.recordGpuCommand(GpuCommandType.BLIT_FRAMEBUFFER, GpuCommandPhase.END, source, dest);
        GLStateManager.gpuCheckpoint(GpuCommandType.BLIT_FRAMEBUFFER);
    }

    public static int createFramebuffer() {
        GLStateManager.rejectExitCapture();
        return dsaState.createFramebuffer();
    }

    public static int createTexture(int target) {
        GLStateManager.rejectExitCapture();
        final int texture = dsaState.createTexture(target);
        GLSMTextureLifetime.recordTarget(texture, target);
        return texture;
    }

    public static boolean supportsCompute() {
        if (glesVersion >= 310) return true;
        final ContextCapabilities capabilities = GLStateManager.capabilities;
        if (capabilities != null) {
            return capabilities.OpenGL43 || capabilities.GL_ARB_compute_shader;
        }
        return LWJGL.isOpenGLVersionSupported(4, 3) || LWJGL.isExtensionSupported(GLExtension.ARB_compute_shader);
    }

    public static int createBuffers() {
        return RENDER_BACKEND.genBuffers();
    }

    public static void bindBufferBase(int target, int index, int buffer) {
        GLStateManager.glBindBufferBase(target, index, buffer);
    }

    public static int getIndexedBufferBinding(int target, int index) {
        return GLStateManager.getIndexedBufferBinding(target, index);
    }

    public static void bufferStorage(int target, long size, int flags) {
        GLStateManager.rejectExitCapture();
        RENDER_BACKEND.bufferStorage(target, size, flags);
        CaptureResources.bufferStorage(target, size, flags);
    }

    public static void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, int[] data) {
        final ByteBuffer buf = BufferUtils.createByteBuffer(data.length * 4);
        buf.asIntBuffer().put(data);
        RENDER_BACKEND.clearBufferSubData(target, internalFormat, offset, size, format, type, buf);
    }

    public static void deleteBuffers(int buffer) {
        GLStateManager.glDeleteBuffers(buffer);
    }

    public static long getVRAM() {
        return RENDER_BACKEND.availableVideoMemoryBytes();
    }

    public static void clearTexImage(int texture, int target, int level, int format, int type) {
        DeferredTextureBinding.consume();
        GLStateManager.rejectExitCapture();
        GLStateManager.recordGpuCommand(GpuCommandType.CLEAR_TEX_IMAGE, GpuCommandPhase.BEGIN, texture, level);
        RENDER_BACKEND.clearTexImage(texture, level, format, type);
        GLStateManager.recordGpuCommand(GpuCommandType.CLEAR_TEX_IMAGE, GpuCommandPhase.END, texture, level);
        GLStateManager.gpuCheckpoint(GpuCommandType.CLEAR_TEX_IMAGE);
    }

    public static void textureStorage1D(int texture, int target, int levels, int internalFormat, int width) {
        if (isGLES()) internalFormat = GLESFormatRemap.remapInternalFormat(internalFormat);
        dsaState.textureStorage1D(texture, target, levels, internalFormat, width);
        TextureInfoCache.INSTANCE.onTextureStorage(texture, target, internalFormat, width, 1);
        TextureAllocations.storage("texture_storage_1d", texture, target, levels, internalFormat, width, 1, 1);
    }

    public static void textureStorage2D(int texture, int target, int levels, int internalFormat, int width, int height) {
        if (isGLES()) internalFormat = GLESFormatRemap.remapInternalFormat(internalFormat);
        GLStateManager.recordGpuCommand(GpuCommandType.TEX_STORAGE_2D, GpuCommandPhase.BEGIN, texture, packDimensions(width, height));
        dsaState.textureStorage2D(texture, target, levels, internalFormat, width, height);
        TextureInfoCache.INSTANCE.onTextureStorage(texture, target, internalFormat, width, height);
        TextureAllocations.storage("texture_storage_2d", texture, target, levels, internalFormat, width, height, 1);
        GLStateManager.recordGpuCommand(GpuCommandType.TEX_STORAGE_2D, GpuCommandPhase.END, texture, packDimensions(width, height));
        GLStateManager.gpuCheckpoint(GpuCommandType.TEX_STORAGE_2D);
    }

    public static void textureStorage3D(int texture, int target, int levels, int internalFormat, int width, int height, int depth) {
        if (isGLES()) internalFormat = GLESFormatRemap.remapInternalFormat(internalFormat);
        GLStateManager.recordGpuCommand(GpuCommandType.TEX_STORAGE_3D, GpuCommandPhase.BEGIN, texture, packDimensions(width, height));
        dsaState.textureStorage3D(texture, target, levels, internalFormat, width, height, depth);
        TextureInfoCache.INSTANCE.onTextureStorage(texture, target, internalFormat, width, height);
        TextureAllocations.storage("texture_storage_3d", texture, target, levels, internalFormat, width, height, depth);
        GLStateManager.recordGpuCommand(GpuCommandType.TEX_STORAGE_3D, GpuCommandPhase.END, texture, packDimensions(width, height));
        GLStateManager.gpuCheckpoint(GpuCommandType.TEX_STORAGE_3D);
    }

    private static int packDimensions(int width, int height) {
        return (width & 0xFFFF) << 16 | height & 0xFFFF;
    }

    /** On ES, shaderc accepts desktop GLSL before SPIRV-Cross emits the driver's ESSL dialect. */
    public static int getMaxShaderSourceVersion() {
        return isGLES ? 460 : maxGlslVersion;
    }

    public static int getMaxGlslVersion() {
        return maxGlslVersion;
    }

    /**
     * Supplies a deterministic GLSL capability for headless shader transformation tests.
     * This method only changes the cached version value and does not initialize OpenGL.
     */
    public static void initializeGlslCapabilityForTesting(int maximumGlslVersion) {
        if (maximumGlslVersion < 0) {
            throw new IllegalArgumentException("maximumGlslVersion must not be negative");
        }
        maxGlslVersion = maximumGlslVersion;
    }

    /** Supplies a deterministic clip-distance capability for headless shader transformation tests. */
    public static void initializeClipCullDistanceSupportForTesting(boolean supported) {
        initializeClipDistanceLimitForTesting(supported ? GLStateManager.MAX_CLIP_PLANES : 0);
    }

    /** Overrides the current context's native clip-distance limit for integration tests. */
    public static void initializeClipDistanceLimitForTesting(int limit) {
        if (limit < 0) throw new IllegalArgumentException("Clip distance limit must not be negative");
        if (RENDER_BACKEND.hasContextOnThread()) {
            GLStateManager.ctx().nativeClipDistanceLimit = limit;
        } else {
            headlessClipDistanceLimitForTesting = limit;
        }
    }

    /** Restores capability detection for the current context. */
    public static void resetClipDistanceLimitForTesting() {
        if (RENDER_BACKEND.hasContextOnThread()) {
            GLStateManager.ctx().nativeClipDistanceLimit = -1;
        } else {
            headlessClipDistanceLimitForTesting = 0;
        }
    }

    /**
     * Supplies the immutable-storage capability the deferred texture release path reads. Driver-integration tests set it
     * from the live context so the release path takes the same branch production does.
     */
    public static void initializeTextureStorageSupportForTesting(boolean supported) {
        supportsTextureStorage = supported;
    }

    /** Exercises fragment image barriers in the native GL fixture without the LWJGL 2 capabilities facade. */
    public static void initializeImageLoadStoreSupportForTesting(boolean supported) {
        supportsImageLoadStore = supported;
    }

    /** Supplies the live native context's buffer-storage capability to driver integration tests. */
    public static void setBufferStorageSupportForTesting(boolean supported) {
        supportsBufferStorage = supported;
    }

    public static boolean supportsGpuShader4() {
        return supportsGpuShader4;
    }

    public static boolean supportsSnormFormats() {
        if (isGLES()) return false;
        final Boolean forTesting = snormFormatsForTesting;
        return forTesting != null ? forTesting : GLStateManager.capabilities.OpenGL31;
    }

    public static boolean supportsPackedFloatRenderable() {
        final Boolean forTesting = packedFloatRenderableForTesting;
        return forTesting != null ? forTesting : GLStateManager.capabilities.OpenGL30 && maxGlslVersion >= 130;
    }

    /**
     * Supplies the two capability answers that the render-target format fallback reads. The SDL integration harness runs
     * without the LWJGL2 capability facade behind {@link GLStateManager#capabilities}, so driver-integration tests pass
     * the live context's answers instead.
     */
    public static void initializeFormatFallbackSupportForTesting(boolean snormFormats, boolean packedFloatRenderable) {
        snormFormatsForTesting = snormFormats;
        packedFloatRenderableForTesting = packedFloatRenderable;
    }

    public static boolean supportsTesselation() {
        return supportsTesselation;
    }

    public static boolean supportsSamplerObjects() {
        return supportsSamplerObjects;
    }

    public static boolean supportsProgramBinary() {
        return supportsProgramBinary;
    }

    public static int genSampler() {
        if (!supportsSamplerObjects) return 0;
        return GLSMTextures.glGenSamplers();
    }

    static int newSampler() {
        final int sampler = RENDER_BACKEND.genSamplers();
        if (samplers != null && sampler != 0) {
            for (int unit = 0; unit < samplers.length; unit++) {
                if (samplers[unit] == sampler) GLSMTextures.glBindSampler(unit, 0);
            }
        }
        return sampler;
    }

    public static void destroySampler(int sampler) {
        if (!supportsSamplerObjects || sampler == 0) return;
        GLSMTextures.glDeleteSamplers(sampler);
    }

    static void forgetSampler(int sampler) {
        if (samplers == null || sampler == 0) return;
        for (int unit = 0; unit < samplers.length; unit++) {
            if (samplers[unit] == sampler) samplers[unit] = 0;
        }
    }

    public static void samplerParameteri(int sampler, int pname, int param) {
        if (!supportsSamplerObjects || sampler == 0) return;
        RENDER_BACKEND.samplerParameteri(sampler, pname, param);
    }

    public static void bindSamplerToUnit(int unit, int sampler) {
        if (!supportsSamplerObjects) return;
        if (samplers[unit] == sampler) return;
        bindSamplerNow(unit, sampler);
    }

    /**
     * Binds a sampler on the driver and records it in the shared mirror. Every sampler entry point
     * funnels through here, so the mirror stays correct whichever path took it.
     */
    static void bindSamplerNow(int unit, int sampler) {
        RENDER_BACKEND.bindSampler(unit, sampler);
        if (samplers != null && unit >= 0 && unit < samplers.length) {
            samplers[unit] = sampler;
        }
    }

    public static void unbindAllSamplers() {
        // The mirror only exists when sampler objects were supported at init, so it is the reliable
        // gate here; the capability flag can be reset by a later context init.
        if (samplers == null || !hasBoundSamplers()) return;
        GLStateManager.beforeUncapturedStateChange();
        for (int i = 0; i < samplers.length; i++) {
            if (samplers[i] != 0) {
                bindSamplerNow(i, 0);
            }
        }
    }

    private static boolean hasBoundSamplers() {
        for (int sampler : samplers) {
            if (sampler != 0) return true;
        }
        return false;
    }

    /** GL reports 3.2 and GLSL reports 3.20. Both denote version 320, regardless of the driver build. */
    public static String parseGlVersionString(String info) {
        Objects.requireNonNull(info);
        String stripped = info;
        if (stripped.startsWith("OpenGL ES GLSL ES ")) {
            stripped = stripped.substring("OpenGL ES GLSL ES ".length());
        } else if (stripped.startsWith("OpenGL ES ")) {
            stripped = stripped.substring("OpenGL ES ".length());
        }
        final Matcher matcher = SEMVER_PATTERN.matcher(stripped);
        if (!matcher.matches()) {
            throw new IllegalStateException("Could not parse GL version from \"" + info + "\"");
        }
        final String minor = matcher.group(2);
        return matcher.group(1) + (minor.length() == 1 ? minor + "0" : minor);
    }

    /** Lowest core profile version Actinium can run on, packed as {@code major * 10 + minor}. */
    public static final int MIN_CORE_VERSION = 33;

    /**
     * Returns the highest version still worth probing after the driver answered {@code actual} to a
     * {@code requested} core profile. The scan runs downwards, so a driver that reports less than it was
     * asked for is never asked for more than it admits to again. Values below {@link #MIN_CORE_VERSION}
     * cannot satisfy the 3.3 requirement, so a rejected request above the floor stops at the floor
     * instead of stepping through versions that are guaranteed to fail. {@code actual} is {@code -1} when
     * the driver's version string was unparsable, which carries no information and only steps down once.
     */
    public static int probeCapAfterRejection(int requested, int actual) {
        if (actual >= MIN_CORE_VERSION && actual < requested) return actual;
        if (actual >= 0 && actual < MIN_CORE_VERSION && requested > MIN_CORE_VERSION) return MIN_CORE_VERSION;
        return requested - 1;
    }
}
