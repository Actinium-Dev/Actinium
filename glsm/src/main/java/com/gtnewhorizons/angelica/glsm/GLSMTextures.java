package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.debug.capture.TextureAllocations;
import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureChanges;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import com.gtnewhorizons.angelica.glsm.GLStateManager.GLESTexImageRemap;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandPhase;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;
import com.gtnewhorizons.angelica.glsm.recording.CommandRecorder;
import com.gtnewhorizons.angelica.glsm.recording.commands.TexImage2DCmd;
import com.gtnewhorizons.angelica.glsm.recording.commands.TexSubImage2DCmd;
import com.gtnewhorizons.angelica.glsm.stacks.IntegerStateStack;
import com.gtnewhorizons.angelica.glsm.stacks.TextureBindingStack;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import com.gtnewhorizons.angelica.glsm.states.TextureUnitArray;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import com.gtnewhorizons.angelica.glsm.texture.TextureStaging;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.EXTTextureMirrorClamp;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.lang.ref.Reference;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.BYPASS_CACHE;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_ACTIVE_TEXTURE_UNITS;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_TEXTURE_COORDS;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.changeFormatIfDeprecated;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.deferDeleteTexture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.flushDeferredTextureDeletes;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.getBoundTextureForGpuDiagnostics;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.getBoundTextureInfo;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.getTexParameterOrDefault;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.gpuCheckpoint;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.handleRemovedTexParam;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isRecordingDisplayList;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.lockBindCallback;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.maybeGenerateMipmap;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.onDeleteTexture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.packDimensions;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.postTextureUnitState;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordExitTextureBind;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordGpuCommand;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.remapPixelTypeForGLES;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.requireContext;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.restorePixelPackBuffer;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.restorePixelUnpackBuffer;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.shouldBypassCache;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.shouldUseDSA;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.suspendPixelPackBuffer;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.suspendPixelUnpackBuffer;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

public final class GLSMTextures {

    private static final boolean HAS_REACHABILITY_FENCE = Runtime.version().feature() >= 9;
    private static volatile Buffer java8UploadFence;

    private GLSMTextures() {}

    /** A queued stream may still sample a texture that has since been unbound. */
    private static void beforeTextureAccess() {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
    }

    private static void beforeTextureTransfer() {
        beforeTextureAccess();
        // A copy or upload can change a framebuffer's color without binding the framebuffer for drawing.
        final GLContextState state = ctx();
        state.colorTransferGeneration++;
        state.drawTargetWatch = null;
    }

    public static void glActiveTexture(int texture) {
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.ACTIVE_UNIT);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordActiveTexture(texture);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final int newTexture = texture - GL13.GL_TEXTURE0;
        if (!isValidTextureUnit(newTexture, texture, "glActiveTexture")) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean caching = isCachingEnabled();
        if (BYPASS_CACHE || !caching || glCtx.activeTextureUnit.getValue() != newTexture) {
            int previous = glCtx.activeTextureUnit.getValue();
            if (!caching || glCtx.activeTextureUnit.getValue() != newTexture) glCtx.invalidateModelDrawInputs();
            if (caching) mod(glCtx.activeTextureUnit).setValue(newTexture);
            RENDER_BACKEND.activeTexture(texture);
            CaptureChanges.integer("active_texture_unit", previous, newTexture);
        }
    }

    public static void glClientActiveTexture(int texture) {
        final int unit = texture - GL13.GL_TEXTURE0;
        if (unit < 0 || unit >= MAX_TEXTURE_COORDS) {
            GLStateManager.LOGGER.warn("glClientActiveTexture({}) is outside the {} supported texture coordinate units; ignoring", texture, MAX_TEXTURE_COORDS);
            return;
        }
        final GLContextState glCtx = ctx();
        glCtx.exitCapture.write(ExitStateCapture.CLIENT_ACTIVE_UNIT);
        glCtx.clientActiveTextureUnit = unit;
    }

    public static void glBindTexture(int target, int texture) {
        DeferredTextureBinding.consume();
        if (TextureTargets.isProxyTarget(target)) return;
        final GLContextState glCtx = ctx();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordBindTexture(target, texture);
            if (mode == RecordMode.COMPILE) return;
        }
        final int slot = TextureTargets.index(target);
        if (slot < 0) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final boolean caching = isCachingEnabled();
        final int activeUnit = caching ? glCtx.activeTextureUnit.getValue() : getActiveTextureUnitForServerState();
        recordExitTextureBind(glCtx, target, activeUnit);
        final TextureBindingStack bindings = caching ? glCtx.textures.getTextureUnitBindings(activeUnit) : null;
        final boolean replay = caching && (bindings.needsReplay(slot)
            || target == GL11.GL_TEXTURE_2D && texture == 0 && needs2DBindingQuery(bindings));
        if (caching && !BYPASS_CACHE && !replay && bindings.getBindingAt(slot) == texture
            && !GLSMTextureLifetime.isDeferredDelete(texture)) {
            if (bindings.lastSlot() != slot) mod(bindings).setBinding(texture, target);
            notifyTextureBindSync(target, activeUnit, texture);
            return;
        }

        final long claim = GLSMTextureLifetime.claimForBind(texture, target);
        if (claim == GLSMTextureLifetime.BIND_REJECTED) {
            GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
            return;
        }
        if (texture > 0) TextureInfoCache.INSTANCE.getInfo(texture).setTarget(target);

        final int previous = caching ? bindings.getBindingAt(slot) : -1;
        final boolean changed = previous != texture || replay;
        if (changed || BYPASS_CACHE || claim != GLSMTextureLifetime.DEFERRED_ABSENT) {
            if (caching && (activeUnit != 0 || target != GL11.GL_TEXTURE_2D)) beforeUncapturedStateChange();
            glCtx.invalidateModelDrawInputs();
            recordGpuCommand(GpuCommandType.TEXTURE_BIND, target, texture);
            RENDER_BACKEND.bindTexture(target, texture);
            CaptureChanges.texture(activeUnit, target, previous, texture);
        }
        if (caching) {
            if (changed || bindings.lastSlot() != slot) mod(bindings).setBinding(texture, target);
            bindings.markApplied(slot);
            if (texture != 0 && activeUnit > glCtx.maxBoundTextureUnit) glCtx.maxBoundTextureUnit = activeUnit;
            if (changed && !lockBindCallback && target == GL11.GL_TEXTURE_2D && activeUnit == 0) {
                lockBindCallback = true;
                try {
                    if (GLSMHooks.TEXTURE_BIND.hasListeners()) {
                        GLSMHooks.textureBindEvent.textureId = texture;
                        GLSMHooks.TEXTURE_BIND.post(GLSMHooks.textureBindEvent);
                    }
                    RenderSystem.bindTextureToUnit(0, texture);
                } finally {
                    lockBindCallback = false;
                }
            }
        }
        notifyTextureBindSync(target, activeUnit, texture);
        GLSMTextureLifetime.finishRescue(target, texture, claim);
    }

    /** Reports a 2D bind to the pipeline host; other targets stay outside the fixed-function texture model. */
    static void notifyTextureBindSync(int target, int unit, int texture) {
        if (target == GL11.GL_TEXTURE_2D) GLSMHooks.notifyTextureBindSync(unit, texture);
    }

    private static ByteBuffer pixelBytes(Buffer pixels) {
        if (pixels == null) return null;
        if (!pixels.isDirect()) throw new IllegalArgumentException("Texture uploads require a direct buffer");
        return switch (pixels) {
            case ShortBuffer shorts -> MemoryUtilities.memByteBuffer(shorts);
            case IntBuffer ints -> MemoryUtilities.memByteBuffer(ints);
            case FloatBuffer floats -> MemoryUtilities.memByteBuffer(floats);
            case DoubleBuffer doubles -> MemoryUtilities.memByteBuffer(doubles);
            default -> throw new IllegalArgumentException("Unsupported pixel buffer " + pixels.getClass().getName());
        };
    }

    // The byte view only holds a native address. Java 8 needs a volatile use of the owner after upload.
    private static void keepPixelsAlive(Buffer pixels) {
        if (HAS_REACHABILITY_FENCE) {
            Reference.reachabilityFence(pixels);
        } else {
            java8UploadFence = pixels;
            java8UploadFence = null;
        }
    }

    private static void beginPixelBufferUpload(String operation) {
        beforeTextureTransfer();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException(operation + " with buffer offset in display lists not yet supported");
        }
    }

    public static void glTexImage2D(int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        beforeTextureTransfer();
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordComplexCommand(TexImage2DCmd.fromIntBuffer(target, level, internalformat, width, height, border, format, type, pixels, ctx().pixelUnpackState));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        TextureInfoCache.INSTANCE.onTexImage2D(target, level, internalformat, width, height, border, format, type, pixels);
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        suspendPixelUnpackBuffer();
        try {
            if (shouldUseDSA(target)) {
                RenderSystem.textureImage2D(getBoundTextureForServerState(), target, level, internalformat, width, height, border, format, type, pixels);
            } else {
                RENDER_BACKEND.texImage2D(target, level, internalformat, width, height, border, format, type, pixels);
                TextureAllocations.boundImage("tex_image_2d", target, level, internalformat, width, height, 1);
            }
        } finally {
            restorePixelUnpackBuffer();
        }
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_IMAGE_2D);
        if (mode == RecordMode.NONE && RenderSystem.isLTW()) LTWWorkaround.onTexImage2D(target, level, format, pixels != null);
        maybeGenerateMipmap(target, level);

    }

    public static void glTexImage2D(int target, int level, int internalformat, int width, int height, int border, int format, int type, FloatBuffer pixels) {
        beforeTextureTransfer();
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordComplexCommand(TexImage2DCmd.fromFloatBuffer(target, level, internalformat, width, height, border, format, type, pixels, ctx().pixelUnpackState));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        TextureInfoCache.INSTANCE.onTexImage2D(target, level, internalformat, width, height, border, format, type, pixels);
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texImage2D(target, level, internalformat, width, height, border, format, type, pixels);
            TextureAllocations.boundImage("tex_image_2d", target, level, internalformat, width, height, 1);
        } finally {
            restorePixelUnpackBuffer();
        }
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_IMAGE_2D);
        if (mode == RecordMode.NONE && RenderSystem.isLTW()) LTWWorkaround.onTexImage2D(target, level, format, pixels != null);
        maybeGenerateMipmap(target, level);

    }

    public static void glTexImage2D(int target, int level, int internalformat, int width, int height, int border, int format, int type, DoubleBuffer pixels) {
        beforeTextureTransfer();
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordComplexCommand(TexImage2DCmd.fromDoubleBuffer(target, level, internalformat, width, height, border, format, type, pixels, ctx().pixelUnpackState));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        TextureInfoCache.INSTANCE.onTexImage2D(target, level, internalformat, width, height, border, format, type, pixels);
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texImage2D(target, level, internalformat, width, height, border, format, type, pixels);
            TextureAllocations.boundImage("tex_image_2d", target, level, internalformat, width, height, 1);
        } finally {
            restorePixelUnpackBuffer();
        }
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_IMAGE_2D);
        if (mode == RecordMode.NONE && RenderSystem.isLTW()) LTWWorkaround.onTexImage2D(target, level, format, pixels != null);
        maybeGenerateMipmap(target, level);

    }

    public static void glTexImage2D(int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        beforeTextureTransfer();
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordComplexCommand(TexImage2DCmd.fromByteBuffer(target, level, internalformat, width, height, border, format, type, pixels, ctx().pixelUnpackState));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        TextureInfoCache.INSTANCE.onTexImage2D(target, level, internalformat, width, height, border, format, type, pixels != null ? pixels.asIntBuffer() : null);
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        suspendPixelUnpackBuffer();
        try {
            if (shouldUseDSA(target)) {
                RenderSystem.textureImage2D(getBoundTextureForServerState(), target, level, internalformat, width, height, border, format, type, pixels);
            } else {
                RENDER_BACKEND.texImage2D(target, level, internalformat, width, height, border, format, type, pixels);
                TextureAllocations.boundImage("tex_image_2d", target, level, internalformat, width, height, 1);
            }
        } finally {
            restorePixelUnpackBuffer();
        }
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_IMAGE_2D);
        if (mode == RecordMode.NONE && RenderSystem.isLTW()) LTWWorkaround.onTexImage2D(target, level, format, pixels != null);
        maybeGenerateMipmap(target, level);

    }

    public static void glTexImage2D(int target, int level, int internalformat, int width, int height, int border, int format, int type, ShortBuffer pixels) {
        glTexImage2D(target, level, internalformat, width, height, border, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexImage2D(int target, int level, int internalformat, int width, int height, int border, int format, int type, long pixels_buffer_offset) {
        beginPixelBufferUpload("glTexImage2D");
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        TextureInfoCache.INSTANCE.onTexImage2D(target, level, internalformat, width, height, border, format, type, pixels_buffer_offset);
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        RENDER_BACKEND.texImage2D(target, level, internalformat, width, height, border, format, type, pixels_buffer_offset);
        TextureAllocations.boundImage("tex_image_2d", target, level, internalformat, width, height, 1);
        recordGpuCommand(GpuCommandType.TEX_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_IMAGE_2D);
        maybeGenerateMipmap(target, level);

    }

    public static void glDeleteTextures(int id) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        deferDeleteTexture(id);
        onDeleteTexture(id);
        CaptureResources.deleted("texture", id);
    }

    public static void glDeleteTextures(IntBuffer ids) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        for (int i = 0; i < ids.remaining(); i++) {
            final int id = ids.get(ids.position() + i);
            deferDeleteTexture(id);
            onDeleteTexture(id);
            CaptureResources.deleted("texture", id);
        }
    }

    public static void glDeleteTextures(int[] ids) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        for (int id : ids) {
            glDeleteTextures(id);
        }
    }

    /** Clears every texture unit and image unit binding that still names {@code id}. */
    static void clearTextureBindings(GLContextState glCtx, int id) {
        for (int i = 0; i <= glCtx.maxBoundTextureUnit; i++) {
            final TextureBindingStack bindings = glCtx.textures.getTextureUnitBindings(i);
            final int targets = bindings.slotsHolding(id);
            if (targets != 0) {
                glCtx.invalidateModelDrawInputs();
                bindings.beforeModify(glCtx);
                bindings.clear(targets);
                bindings.markDirtyTargets(targets);
            }
            bindings.forgetSavedName(id);
        }
        for (int i = 0; i <= glCtx.maxBoundImageUnit; i++) {
            final ImageUnitBinding image = glCtx.imageUnits.get(i);
            if (image != null && image.getTexture() == id) {
                image.reset();
            }
        }
    }

    public static int glGenTextures() {
        rejectExitCapture();
        flushDeferredTextureDeletes();
        return generatedTexture(RENDER_BACKEND.genTextures());
    }

    public static void glGenTextures(IntBuffer textures) {
        rejectExitCapture();
        flushDeferredTextureDeletes();
        RENDER_BACKEND.genTextures(textures);
        for (int i = textures.position(); i < textures.limit(); i++) generatedTexture(textures.get(i));
    }

    public static void glGenTextures(int[] textures) {
        rejectExitCapture();
        requireContext("glGenTextures");
        flushDeferredTextureDeletes();
        for (int i = 0; i < textures.length; i++) textures[i] = generatedTexture(RENDER_BACKEND.genTextures());
    }

    private static int generatedTexture(int texture) {
        GLSMTextureLifetime.markGenerated(texture);
        return CaptureResources.created("texture", texture);
    }

    public static boolean isVectorParameter(int pname) {
        return pname == GL33.GL_TEXTURE_SWIZZLE_RGBA || pname == GL11.GL_TEXTURE_BORDER_COLOR;
    }

    public static boolean acceptTexParameters(int target, int pname, IntBuffer params) {
        final boolean rgba = pname == GL33.GL_TEXTURE_SWIZZLE_RGBA;
        requireRemaining(params, isVectorParameter(pname) ? 4 : 1);
        final int end = params.position() + (rgba ? 4 : 1);
        for (int i = params.position(); i < end; i++) {
            if (!acceptTexParameter(target, rgba ? GL33.GL_TEXTURE_SWIZZLE_R : pname, params.get(i))) return false;
        }
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        return true;
    }

    static boolean acceptTexParameters(int target, int pname, FloatBuffer params) {
        final boolean rgba = pname == GL33.GL_TEXTURE_SWIZZLE_RGBA;
        requireRemaining(params, isVectorParameter(pname) ? 4 : 1);
        final int end = params.position() + (rgba ? 4 : 1);
        for (int i = params.position(); i < end; i++) {
            if (!acceptTexParameter(target, rgba ? GL33.GL_TEXTURE_SWIZZLE_R : pname, (int) params.get(i))) return false;
        }
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        return true;
    }

    private static boolean beforeTexParameter(int target, int pname, int param) {
        if (!acceptTexParameter(target, pname, param)) return false;
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        return true;
    }

    private static boolean acceptTexParameter(int target, int pname, int param) {
        if (((pname == GL12.GL_TEXTURE_BASE_LEVEL || pname == GL12.GL_TEXTURE_MAX_LEVEL) && param < 0)
                || (pname == EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT && param < 1)) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return false;
        }
        if (isValidTexParameter(target, pname, param)) return true;
        GLStateManager.recordError(GL11.GL_INVALID_ENUM);
        return false;
    }

    private static boolean isValidTexParameter(int target, int pname, int param) {
        final boolean multisample = target == GL32.GL_TEXTURE_2D_MULTISAMPLE || target == GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY;
        final boolean rectangle = target == GL31.GL_TEXTURE_RECTANGLE;
        return switch (pname) {
            case GL11.GL_TEXTURE_MIN_FILTER -> !multisample && switch (param) {
                case GL11.GL_NEAREST, GL11.GL_LINEAR -> true;
                case GL11.GL_NEAREST_MIPMAP_NEAREST, GL11.GL_LINEAR_MIPMAP_NEAREST, GL11.GL_NEAREST_MIPMAP_LINEAR, GL11.GL_LINEAR_MIPMAP_LINEAR -> !rectangle;
                default -> false;
            };
            case GL11.GL_TEXTURE_MAG_FILTER -> !multisample && (param == GL11.GL_NEAREST || param == GL11.GL_LINEAR);
            case GL11.GL_TEXTURE_WRAP_S, GL11.GL_TEXTURE_WRAP_T, GL12.GL_TEXTURE_WRAP_R -> !multisample && switch (param) {
                case GL12.GL_CLAMP_TO_EDGE, GL13.GL_CLAMP_TO_BORDER -> true;
                case GL11.GL_REPEAT, GL14.GL_MIRRORED_REPEAT -> !rectangle;
                case GL44.GL_MIRROR_CLAMP_TO_EDGE -> !rectangle && (LWJGL.isOpenGLVersionSupported(4, 4)
                    || RenderSystem.hasExtension("GL_ARB_texture_mirror_clamp_to_edge") || supportsMirrorClamp());
                case EXTTextureMirrorClamp.GL_MIRROR_CLAMP_EXT -> !rectangle && supportsMirrorClamp();
                case EXTTextureMirrorClamp.GL_MIRROR_CLAMP_TO_BORDER_EXT -> !rectangle && RenderSystem.hasExtension("GL_EXT_texture_mirror_clamp");
                default -> false;
            };
            case GL14.GL_TEXTURE_COMPARE_MODE -> !multisample && (param == GL11.GL_NONE || param == GL30.GL_COMPARE_REF_TO_TEXTURE);
            case GL14.GL_TEXTURE_COMPARE_FUNC -> !multisample && GLSMDepthStencilAlpha.isCompareFunc(param);
            case GL33.GL_TEXTURE_SWIZZLE_R, GL33.GL_TEXTURE_SWIZZLE_G, GL33.GL_TEXTURE_SWIZZLE_B, GL33.GL_TEXTURE_SWIZZLE_A ->
                param == GL11.GL_RED || param == GL11.GL_GREEN || param == GL11.GL_BLUE || param == GL11.GL_ALPHA || param == GL11.GL_ZERO || param == GL11.GL_ONE;
            case GL33.GL_TEXTURE_SWIZZLE_RGBA -> false;
            case GL43.GL_DEPTH_STENCIL_TEXTURE_MODE -> param == GL11.GL_DEPTH_COMPONENT || param == GL11.GL_STENCIL_INDEX;
            default -> true;
        };
    }

    private static boolean supportsMirrorClamp() {
        return RenderSystem.hasExtension("GL_EXT_texture_mirror_clamp") || RenderSystem.hasExtension("GL_ATI_texture_mirror_once");
    }

    public static void glTexParameter(int target, int pname, IntBuffer params) {
        if (!isVectorParameter(pname)) {
            glTexParameteri(target, pname, params.get(params.position()));
            return;
        }
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (acceptTexParameters(target, pname, params)) RENDER_BACKEND.texParameteriv(target, pname, params);
    }

    public static void glTexParameter(int target, int pname, FloatBuffer params) {
        if (!isVectorParameter(pname)) {
            glTexParameterf(target, pname, params.get(params.position()));
            return;
        }
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (acceptTexParameters(target, pname, params)) RENDER_BACKEND.texParameterfv(target, pname, params);
    }

    public static void glTexParameteri(int target, int pname, int param) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (handleRemovedTexParam(target, pname, param)) return;
        param = remapTexClamp(pname, param);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordTexParameteri(target, pname, param);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (getActiveTextureUnit() != 0) beforeUncapturedStateChange();
        if (target != GL11.GL_TEXTURE_2D) {
            if (!beforeTexParameter(target, pname, param)) return;
            RENDER_BACKEND.texParameteri(target, pname, param);
            return;
        }
        if (!updateTexParameteriCache(getBoundTextureInfo(), pname, param)) return;

        RENDER_BACKEND.texParameteri(target, pname, param);
    }

    public static void glTexParameterf(int target, int pname, float param) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (handleRemovedTexParam(target, pname, param > 0 ? (int) (param + 0.5f) : (int) (param - 0.5f))) return;
        param = remapTexClamp(pname, param);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordTexParameterf(target, pname, param);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if (getActiveTextureUnit() != 0) beforeUncapturedStateChange();
        if (target != GL11.GL_TEXTURE_2D) {
            if (!beforeTexParameter(target, pname, (int) param)) return;
            RENDER_BACKEND.texParameterf(target, pname, param);
            return;
        }
        if (!updateTexParameterfCache(target, getBoundTextureForServerState(), pname, param)) return;

        RENDER_BACKEND.texParameterf(target, pname, param);
    }

    public static int glGetTexParameteri(int target, int pname) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (target != GL11.GL_TEXTURE_2D || shouldBypassCache()) {
            return RENDER_BACKEND.getTexParameteri(target, pname);
        }
        return getTexParameterOrDefault(getBoundTextureForServerState(), pname, () -> RENDER_BACKEND.getTexParameteri(target, pname));
    }

    public static int glGetTexLevelParameteri(int target, int level, int pname) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        if (level != 0 || target != GL11.GL_TEXTURE_2D || shouldBypassCache()) {
            return RENDER_BACKEND.getTexLevelParameteri(target, level, pname);
        }
        final TextureInfo info = TextureInfoCache.INSTANCE.getInfo(getBoundTextureForServerState());
        if (info == null) {
            if (isRecordingDisplayList()) {
                throw new IllegalStateException(String.format(
                    "glGetTexLevelParameteri called during display list recording with no cached TextureInfo for texture %d. " +
                    "Cannot query OpenGL state during compilation!", getBoundTextureForServerState()));
            }
            return RENDER_BACKEND.getTexLevelParameteri(target, level, pname);
        }
        return switch (pname) {
            case GL11.GL_TEXTURE_WIDTH -> info.getWidth();
            case GL11.GL_TEXTURE_HEIGHT -> info.getHeight();
            case GL11.GL_TEXTURE_INTERNAL_FORMAT -> info.getInternalFormat();
            default -> {
                if (isRecordingDisplayList()) {
                    throw new IllegalStateException(String.format(
                        "glGetTexLevelParameteri called during display list recording with uncached pname 0x%s for texture %d. " +
                        "Cannot query OpenGL state during compilation!", Integer.toHexString(pname), getBoundTextureForServerState()));
                }
                yield RENDER_BACKEND.getTexLevelParameteri(target, level, pname);
            }
        };
    }

    public static void glGetTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        beforeTextureAccess();
        suspendPixelPackBuffer();
        try {
            RENDER_BACKEND.getTexImage(target, level, format, type, pixels);
        } finally {
            restorePixelPackBuffer();
        }
    }

    public static void glGetTexImage(int target, int level, int format, int type, IntBuffer pixels) {
        beforeTextureAccess();
        suspendPixelPackBuffer();
        try {
            RENDER_BACKEND.getTexImage(target, level, format, type, pixels);
        } finally {
            restorePixelPackBuffer();
        }
    }

    public static void glBindTextureUnit(int unit, int texture) {
        DeferredTextureBinding.consume();
        if (isValidTextureUnit(unit, GL13.GL_TEXTURE0 + unit, "glBindTextureUnit")) bindTextureUnitByName(unit, texture);
        else GLStateManager.recordError(GL11.GL_INVALID_VALUE);
    }

    private static void bindTextureUnitByName(int unit, int texture) {
        final int knownTarget = GLSMTextureLifetime.knownTargetOf(texture);
        if (texture != 0 && (GLSMTextureLifetime.isDeferredDelete(texture) || knownTarget == 0 && !RENDER_BACKEND.isTexture(texture))) {
            GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
            return;
        }
        final boolean caching = isCachingEnabled();
        final int targets;
        if (texture != 0) {
            targets = 0;
        } else if (caching && !BYPASS_CACHE) {
            final TextureBindingStack bindings = ctx().textures.getTextureUnitBindings(unit);
            targets = bindings.occupiedSlots() | bindings.dirtyTargets()
                | (needs2DBindingQuery(bindings) ? 1 << TextureTargets.TEXTURE_2D : 0);
            if (targets == 0) return;
        } else {
            targets = RenderSystem.textureBindingTargets();
        }
        final CommandRecorder paused = DisplayListManager.pauseRecording();
        final int saved = getActiveTextureUnitForServerState();
        try {
            glActiveTexture(GL13.GL_TEXTURE0 + unit);
            if (texture != 0) {
                if (knownTarget == 0 && RenderSystem.supportsNativeTextureUnitBinding()) {
                    bindExternalTextureName(unit, texture, caching);
                } else {
                    glBindTexture(knownTarget != 0 ? knownTarget : GL11.GL_TEXTURE_2D, texture);
                }
                return;
            }
            if (caching) {
                for (int slots = targets; slots != 0; slots &= slots - 1) {
                    glBindTexture(TextureTargets.target(Integer.numberOfTrailingZeros(slots)), 0);
                }
            } else {
                for (int slots = targets; slots != 0; slots &= slots - 1) {
                    RENDER_BACKEND.bindTexture(TextureTargets.target(Integer.numberOfTrailingZeros(slots)), 0);
                }
                notifyTextureBindSync(GL11.GL_TEXTURE_2D, unit, 0);
            }
        } finally {
            glActiveTexture(GL13.GL_TEXTURE0 + saved);
            if (paused != null) DisplayListManager.resumeRecording(paused);
        }
    }

    private static void bindExternalTextureName(int unit, int texture, boolean caching) {
        beforeUncapturedStateChange();
        recordGpuCommand(GpuCommandType.TEXTURE_BIND, 0, texture);
        RENDER_BACKEND.bindTextureUnit(unit, texture);
        for (int slots = RenderSystem.textureBindingTargets(); slots != 0; slots &= slots - 1) {
            final int slot = Integer.numberOfTrailingZeros(slots);
            final int target = TextureTargets.target(slot);
            if (RENDER_BACKEND.getInteger(TextureTargets.bindingQuery(target)) != texture) continue;
            GLSMTextureLifetime.recordTarget(texture, target);
            if (texture > 0) TextureInfoCache.INSTANCE.getInfo(texture).setTarget(target);
            final GLContextState glCtx = ctx();
            glCtx.invalidateModelDrawInputs();
            if (caching) {
                final TextureBindingStack bindings = glCtx.textures.getTextureUnitBindings(unit);
                final int previous = bindings.getBindingAt(slot);
                mod(bindings).setBinding(texture, target);
                bindings.markApplied(slot);
                trackMaxBoundTextureUnit(unit);
                CaptureChanges.texture(unit, target, previous, texture);
            }
            notifyTextureBindSync(target, unit, texture);
            return;
        }
    }

    public static void glTexSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        beforeTextureTransfer();
        type = remapPixelTypeForGLES(format, type);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordComplexCommand(TexSubImage2DCmd.fromByteBuffer(target, level, xoffset, yoffset, width, height, format, type, pixels, ctx().pixelUnpackState));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        suspendPixelUnpackBuffer();
        try {
            if (shouldUseDSA(target)) {
                RenderSystem.textureSubImage2D(getBoundTextureForServerState(), target, level, xoffset, yoffset, width, height, format, type, pixels);
            } else {
                RENDER_BACKEND.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
            }
        } finally {
            restorePixelUnpackBuffer();
        }
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_SUB_IMAGE_2D);
        TextureInfoCache.INSTANCE.onTexSubImage2D(target, level);
        maybeGenerateMipmap(target, level);

    }

    public static void glTexSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ShortBuffer pixels) {
        glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, FloatBuffer pixels) {
        glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, DoubleBuffer pixels) {
        glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        beforeTextureTransfer();
        type = remapPixelTypeForGLES(format, type);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordComplexCommand(TexSubImage2DCmd.fromIntBuffer(target, level, xoffset, yoffset, width, height, format, type, pixels, ctx().pixelUnpackState));
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        suspendPixelUnpackBuffer();
        try {
            if (shouldUseDSA(target)) {
                RenderSystem.textureSubImage2D(getBoundTextureForServerState(), target, level, xoffset, yoffset, width, height, format, type, pixels);
            } else {
                RENDER_BACKEND.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
            }
        } finally {
            restorePixelUnpackBuffer();
        }
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_SUB_IMAGE_2D);
        TextureInfoCache.INSTANCE.onTexSubImage2D(target, level);
        maybeGenerateMipmap(target, level);

    }

    public static void glTexSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, long pixels_buffer_offset) {
        beginPixelBufferUpload("glTexSubImage2D");
        type = remapPixelTypeForGLES(format, type);
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        RENDER_BACKEND.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels_buffer_offset);
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_SUB_IMAGE_2D);
        TextureInfoCache.INSTANCE.onTexSubImage2D(target, level);
        maybeGenerateMipmap(target, level);

    }

    /**
     * Hands out a native block for one packed BGRA upload of {@code width} x {@code height} pixels into the texture
     * bound to the active unit. Returns {@code null} when the tracked unpack state is not the default, because a padded
     * or offset upload cannot be described by this rectangle alone; the caller then uploads through
     * {@link #glTexSubImage2D}. Throws while a display list is recorded, since the block is released after the commit
     * and could not be replayed later.
     */
    public static TextureStaging beginTextureStaging(int level, int x, int y, int width, int height) {
        DeferredTextureBinding.consume();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("beginTextureStaging in display lists not supported");
        }
        if (!ctx().pixelUnpackState.isDefault()) return null;
        return RENDER_BACKEND.beginTextureStaging(level, x, y, width, height);
    }

    /**
     * Uploads the staged pixels and releases the block. The unpack buffer binding is suspended for the duration of the
     * upload so a producer's packed upload never lands in a bound pixel-unpack buffer.
     *
     * @return whether the backend issued the upload
     */
    public static boolean commitTextureStaging(TextureStaging staging) {
        beforeTextureTransfer();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("commitTextureStaging in display lists not supported");
        }
        suspendPixelUnpackBuffer();
        final boolean committed;
        try {
            committed = RENDER_BACKEND.commitTextureStaging(staging);
        } finally {
            restorePixelUnpackBuffer();
        }
        if (committed) {
            TextureInfoCache.INSTANCE.onTexSubImage2D(GL11.GL_TEXTURE_2D, staging.level());
            maybeGenerateMipmap(GL11.GL_TEXTURE_2D, staging.level());
        }
        return committed;
    }

    /** Drops a staged block whose pixels are no longer wanted. */
    public static void abandonTextureStaging(TextureStaging staging) {
        RENDER_BACKEND.abandonTextureStaging(staging);
    }

    /** Frees every block the backend keeps for reuse. */
    public static void trimTextureStaging() {
        RENDER_BACKEND.trimTextureStaging();
    }

    public static void glCopyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        beforeTextureTransfer();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glCopyTexImage2D in display lists not yet implemented - if you see this, please report!");
        }
        recordGpuCommand(GpuCommandType.COPY_TEX_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        RENDER_BACKEND.copyTexImage2D(target, level, internalFormat, x, y, width, height, border);
        TextureAllocations.boundImage("copy_tex_image_2d", target, level, internalFormat, width, height, 1);
        recordGpuCommand(GpuCommandType.COPY_TEX_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.COPY_TEX_IMAGE_2D);
    }

    public static void glCopyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        beforeTextureTransfer();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glCopyTexSubImage2D in display lists not yet implemented - if you see this, please report!");
        }
        recordGpuCommand(GpuCommandType.COPY_TEX_SUB_IMAGE_2D, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        RENDER_BACKEND.copyTexSubImage2D(target, level, xoffset, yoffset, x, y, width, height);
        recordGpuCommand(GpuCommandType.COPY_TEX_SUB_IMAGE_2D, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.COPY_TEX_SUB_IMAGE_2D);
    }

    public static void glPixelStorei(int pname, int param) {
        rejectExitCapture();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glPixelStorei in display lists not yet implemented - if you see this, please report!");
        }
        if (isCachingEnabled()) {
            if (PixelStoreState.isPack(pname)) {
                ctx().pixelPackState = ctx().pixelPackState.with(pname, param);
            } else {
                ctx().pixelUnpackState = ctx().pixelUnpackState.with(pname, param);
            }
        }
        RENDER_BACKEND.pixelStorei(pname, param);
    }

    public static void glCopyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY, int srcZ,
                                           int dstName, int dstTarget, int dstLevel, int dstX, int dstY, int dstZ,
                                           int srcWidth, int srcHeight, int srcDepth) {
        beforeTextureTransfer();
        recordGpuCommand(GpuCommandType.COPY_IMAGE_SUB_DATA, GpuCommandPhase.BEGIN, srcName, dstName);
        RENDER_BACKEND.copyImageSubData(srcName, srcTarget, srcLevel, srcX, srcY, srcZ,
            dstName, dstTarget, dstLevel, dstX, dstY, dstZ, srcWidth, srcHeight, srcDepth);
        recordGpuCommand(GpuCommandType.COPY_IMAGE_SUB_DATA, GpuCommandPhase.END, srcName, dstName);
        gpuCheckpoint(GpuCommandType.COPY_IMAGE_SUB_DATA);
    }

    /**
     * Reads a texture into the bound pixel-pack buffer at a byte offset. Unlike the client-buffer
     * overloads, this must preserve the PBO binding so that offset zero is not a null CPU pointer.
     */
    public static void glGetTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        beforeTextureAccess();
        RENDER_BACKEND.getTexImage(target, level, format, type, pixelBufferOffset);
    }

    public static int getMaxBoundTextureUnit() {
            return ctx().maxBoundTextureUnit;
        }

    public static void trackMaxBoundTextureUnit(int unit) {
            final GLContextState glCtx = ctx();
            if (unit > glCtx.maxBoundTextureUnit) glCtx.maxBoundTextureUnit = unit;
        }

    public static int getActiveTextureUnitForServerState() {
            if (isCachingEnabled()) {
                return getActiveTextureUnit();
            }
            return RENDER_BACKEND.getInteger(GL13.GL_ACTIVE_TEXTURE) - GL13.GL_TEXTURE0;
        }

    // Nova versions redirect the backend query in different overloads.
    public static int getBoundTextureForServerState() {
        if (isCachingEnabled()) {
            final GLContextState glCtx = ctx();
            final TextureBindingStack bindings = glCtx.textures.getTextureUnitBindings(glCtx.activeTextureUnit.getValue());
            if (!needs2DBindingQuery(bindings)) return bindings.getBinding2D();
        }
        return RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D);
    }

    public static int getBoundTextureForServerState(GLContextState glCtx) {
        if (isCachingEnabled()) {
            final TextureBindingStack bindings = glCtx.textures.getTextureUnitBindings(glCtx.activeTextureUnit.getValue());
            if (!needs2DBindingQuery(bindings)) return bindings.getBinding2D();
        }
        return RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D);
    }

    public static int getBoundTextureForServerState(int unit) {
        if (!isCachingEnabled()) return -1;
        final GLContextState glCtx = ctx();
        final TextureBindingStack bindings = glCtx.textures.getTextureUnitBindings(unit);
        if (!needs2DBindingQuery(bindings)) return bindings.getBinding2D();
        final int saved = glCtx.activeTextureUnit.getValue();
        if (unit == saved) return getBoundTextureForServerState();
        RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + unit);
        try {
            return RENDER_BACKEND.getInteger(GL11.GL_TEXTURE_BINDING_2D);
        } finally {
            RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + saved);
        }
    }

    /** A mod may bind 2D directly before switching targets through GLSM. */
    static boolean needs2DBindingQuery(TextureBindingStack bindings) {
        final int slot = TextureTargets.TEXTURE_2D;
        return bindings.getBinding2D() == 0 && bindings.lastSlot() != slot && !bindings.needsReplay(slot)
            && RENDER_BACKEND.isOpenGL();
    }

    public static int getBoundTextureForTarget(int target) {
        final int bindingTarget = TextureTargets.bindingTarget(target);
        if (bindingTarget == GL11.GL_TEXTURE_2D) return getBoundTextureForServerState();
        final int slot = TextureTargets.index(bindingTarget);
        if (slot < 0) return 0;
        if (!isCachingEnabled()) return RENDER_BACKEND.getInteger(TextureTargets.bindingQuery(bindingTarget));
        final GLContextState glCtx = ctx();
        return glCtx.textures.getTextureUnitBindings(glCtx.activeTextureUnit.getValue()).getBindingAt(slot);
    }

    public static void glActiveTextureARB(int texture) {
        glActiveTexture(texture);
    }

    public static int getClientActiveTextureUnit() {
            return ctx().clientActiveTextureUnit;
        }

    public static GLESTexImageRemap remapTexImageForGLES(int internalformat, int format, int type) {
            return new GLESTexImageRemap(GLESFormatRemap.apply(internalformat, format, type, RenderSystem.isGLES()));
        }

    public static int glCreateTextures(int target) {
            requireContext("glCreateTextures");
            final int texture = RENDER_BACKEND.createTextures(target);
            CaptureResources.created("texture", texture);
            TextureInfoCache.INSTANCE.getInfo(texture).setTarget(target);
            GLSMTextureLifetime.recordTarget(texture, target);
            return texture;
        }

    public static void enableTexture() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordEnable(GL11.GL_TEXTURE_2D);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            final int textureUnit = getActiveTextureUnit();
            postTextureUnitState(textureUnit, true);
            ctx().textures.getTextureUnitStates(textureUnit).enable();
        }

    public static void disableTexture() {
            final RecordMode mode = DisplayListManager.getRecordMode();
            if (mode != RecordMode.NONE) {
                DisplayListManager.recordDisable(GL11.GL_TEXTURE_2D);
                if (mode == RecordMode.COMPILE) {
                    return;
                }
            }
            final int textureUnit = getActiveTextureUnit();
            postTextureUnitState(textureUnit, false);
            ctx().textures.getTextureUnitStates(textureUnit).disable();
        }

    public static void setFilter(boolean bilinear, boolean mipmap) {
            final int i, j;
            if (bilinear) {
                i = mipmap ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_LINEAR;
                j = GL11.GL_LINEAR;
            } else {
                i = mipmap ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST;
                j = GL11.GL_NEAREST;
            }
            glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, i);
            glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, j);
        }

    public static int getActiveTextureUnit() {
            return ctx().activeTextureUnit.getValue();
        }

    public static boolean updateTexParameteriCache(int target, int texture, int pname, int param) {
        rejectExitCapture();
        if (target != GL11.GL_TEXTURE_2D) {
            return beforeTexParameter(target, pname, param);
        }
        return updateTexParameteriCache(TextureInfoCache.INSTANCE.getInfo(texture), pname, param);
    }

    static boolean updateTexParameteriCache(TextureInfo info, int pname, int param) {
        if (pname == EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT || pname == GL14.GL_TEXTURE_LOD_BIAS) {
            return updateTexParameterfCache(info, pname, param);
        }
        if (!acceptTexParameter(GL11.GL_TEXTURE_2D, pname, param)) return false;
        if (info != null && isCachingEnabled() && switch (pname) {
            case GL11.GL_TEXTURE_MIN_FILTER -> info.getMinFilter() == param;
            case GL11.GL_TEXTURE_MAG_FILTER -> info.getMagFilter() == param;
            case GL11.GL_TEXTURE_WRAP_S -> info.getWrapS() == param;
            case GL11.GL_TEXTURE_WRAP_T -> info.getWrapT() == param;
            case GL12.GL_TEXTURE_BASE_LEVEL -> info.getBaseLevel() == param;
            case GL12.GL_TEXTURE_MAX_LEVEL -> info.getMaxLevel() == param;
            case GL12.GL_TEXTURE_MIN_LOD -> info.getMinLod() == param;
            case GL12.GL_TEXTURE_MAX_LOD -> info.getMaxLod() == param;
            default -> false;
        }) return false;
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        if (info == null) return true;
        switch (pname) {
            case GL11.GL_TEXTURE_MIN_FILTER -> info.setMinFilter(param);
            case GL11.GL_TEXTURE_MAG_FILTER -> info.setMagFilter(param);
            case GL11.GL_TEXTURE_WRAP_S -> info.setWrapS(param);
            case GL11.GL_TEXTURE_WRAP_T -> info.setWrapT(param);
            case GL12.GL_TEXTURE_BASE_LEVEL -> info.setBaseLevel(param);
            case GL12.GL_TEXTURE_MAX_LEVEL -> info.setMaxLevel(param);
            case GL12.GL_TEXTURE_MIN_LOD -> info.setMinLod(param);
            case GL12.GL_TEXTURE_MAX_LOD -> info.setMaxLod(param);
        }
        invalidateTextureParameters(info);
        return true;
    }

    public static boolean updateTexParameterfCache(int target, int texture, int pname, float param) {
        rejectExitCapture();
        if (target != GL11.GL_TEXTURE_2D) {
            return beforeTexParameter(target, pname, (int) param);
        }
        return updateTexParameterfCache(TextureInfoCache.INSTANCE.getInfo(texture), pname, param);
    }

    static boolean updateTexParameterfCache(TextureInfo info, int pname, float param) {
        if (pname == GL11.GL_TEXTURE_MIN_FILTER || pname == GL11.GL_TEXTURE_MAG_FILTER
                || pname == GL11.GL_TEXTURE_WRAP_S || pname == GL11.GL_TEXTURE_WRAP_T) {
            return updateTexParameteriCache(info, pname, (int) param);
        }
        if (pname == GL12.GL_TEXTURE_BASE_LEVEL || pname == GL12.GL_TEXTURE_MAX_LEVEL) {
            return updateTexParameteriCache(info, pname, LegacyQueries.lround(param));
        }
        if (!acceptTexParameter(GL11.GL_TEXTURE_2D, pname, (int) param)) return false;
        if (info != null && isCachingEnabled() && switch (pname) {
            case GL12.GL_TEXTURE_MIN_LOD -> info.getMinLod() == param;
            case GL12.GL_TEXTURE_MAX_LOD -> info.getMaxLod() == param;
            case EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT -> info.getMaxAnisotropy() == param;
            case GL14.GL_TEXTURE_LOD_BIAS -> info.getLodBias() == param;
            default -> false;
        }) return false;
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        if (info == null) return true;
        switch (pname) {
            case GL12.GL_TEXTURE_MIN_LOD -> info.setMinLod(param);
            case GL12.GL_TEXTURE_MAX_LOD -> info.setMaxLod(param);
            case EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT -> info.setMaxAnisotropy(param);
            case GL14.GL_TEXTURE_LOD_BIAS -> info.setLodBias(param);
        }
        invalidateTextureParameters(info);
        return true;
    }

    /** Sampling changes affect cached model materials only when they name the unit-zero texture. */
    private static void invalidateTextureParameters(TextureInfo info) {
        final GLContextState glCtx = ctx();
        if (glCtx.modelDrawInputsInvalidator != null && glCtx.textures.getTextureUnitBindings(0).getBinding2D() == info.getId()) {
            glCtx.invalidateModelDrawInputs();
        }
    }

    public static float glGetTexParameterf(int target, int pname) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
            if (target != GL11.GL_TEXTURE_2D || shouldBypassCache()) {
                return RENDER_BACKEND.getTexParameterf(target, pname);
            }
            final int boundTexture = getBoundTextureForServerState();
            final TextureInfo info = TextureInfoCache.INSTANCE.getInfo(boundTexture);
            if(info == null) {
                if (isRecordingDisplayList()) {
                    throw new IllegalStateException(String.format(
                        "glGetTexParameterf called during display list recording with no cached TextureInfo for texture %d. " +
                        "Cannot query OpenGL state during compilation!", boundTexture));
                }
                return RENDER_BACKEND.getTexParameterf(target, pname);
            }

            return switch (pname) {
                case GL12.GL_TEXTURE_BASE_LEVEL -> info.getBaseLevel();
                case GL12.GL_TEXTURE_MAX_LEVEL -> info.getMaxLevel();
                case GL12.GL_TEXTURE_MIN_LOD -> info.getMinLod();
                case GL12.GL_TEXTURE_MAX_LOD -> info.getMaxLod();
                case EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT -> info.getMaxAnisotropy();
                case GL14.GL_TEXTURE_LOD_BIAS -> info.getLodBias();
                default -> {
                    if (isRecordingDisplayList()) {
                        throw new IllegalStateException(String.format(
                            "glGetTexParameterf called during display list recording with uncached pname 0x%s for texture %d. " +
                            "Cannot query OpenGL state during compilation!", Integer.toHexString(pname), boundTexture));
                    }
                    yield RENDER_BACKEND.getTexParameterf(target, pname);
                }
            };
        }

    public static void glTexStorage2D(int target, int levels, int internalFormat, int width, int height) {
        beforeTextureTransfer();
        if (RenderSystem.isGLES()) internalFormat = GLESFormatRemap.remapInternalFormat(internalFormat);
        int texture = getBoundTextureForGpuDiagnostics();
        recordGpuCommand(GpuCommandType.TEX_STORAGE_2D, GpuCommandPhase.BEGIN, texture, packDimensions(width, height));
        RENDER_BACKEND.texStorage2D(target, levels, internalFormat, width, height);
        TextureInfoCache.INSTANCE.onBoundStorage(target, internalFormat, width, height);
        TextureAllocations.boundStorage("tex_storage_2d", target, levels, internalFormat, width, height, 1);
        recordGpuCommand(GpuCommandType.TEX_STORAGE_2D, GpuCommandPhase.END, texture, packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_STORAGE_2D);
    }

    public static void glClearTexImage(int texture, int level, int format, int type, ByteBuffer data) {
        beforeTextureTransfer();
        recordGpuCommand(GpuCommandType.CLEAR_TEX_IMAGE, GpuCommandPhase.BEGIN, texture, level);
        RENDER_BACKEND.clearTexImage(texture, level, format, type, data);
        recordGpuCommand(GpuCommandType.CLEAR_TEX_IMAGE, GpuCommandPhase.END, texture, level);
        gpuCheckpoint(GpuCommandType.CLEAR_TEX_IMAGE);
    }

    public static int glGenSamplers() {
        requireContext("glGenSamplers");
        return RenderSystem.newSampler();
    }

    public static void glGenSamplers(IntBuffer samplers) {
        requireContext("glGenSamplers");
        for (int i = samplers.position(); i < samplers.limit(); i++) samplers.put(i, RenderSystem.newSampler());
    }

    public static void glGenSamplers(int[] samplers) {
        requireContext("glGenSamplers");
        for (int i = 0; i < samplers.length; i++) samplers[i] = RenderSystem.newSampler();
    }

    public static void glDeleteSamplers(int sampler) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        RENDER_BACKEND.deleteSamplers(sampler);
        RenderSystem.forgetSampler(sampler);
    }

    public static void glDeleteSamplers(IntBuffer samplers) {
        for (int i = samplers.position(); i < samplers.limit(); i++) glDeleteSamplers(samplers.get(i));
    }

    public static void glDeleteSamplers(int[] samplers) {
        for (int sampler : samplers) glDeleteSamplers(sampler);
    }

    public static void glBindSampler(int unit, int sampler) {
        DeferredTextureBinding.consume();
        // Sampling state is not part of the captured draw state, so an open batch has to drain first.
        beforeUncapturedStateChange();
        RenderSystem.bindSamplerNow(unit, sampler);
    }

    public static void glBindSamplers(int first, IntBuffer samplers) {
        DeferredTextureBinding.consume();
        if (samplers != null) glBindSamplers(first, samplers.remaining(), samplers);
    }

    public static void glBindSamplers(int first, int count, IntBuffer samplers) {
        DeferredTextureBinding.consume();
        if (samplers == null) {
            for (int i = 0; i < count; i++) glBindSampler(first + i, 0);
            return;
        }
        requireRemaining(samplers, count);
        final int base = samplers.position();
        for (int i = 0; i < count; i++) glBindSampler(first + i, samplers.get(base + i));
    }

    public static void glBindSamplers(int first, int[] samplers) {
        DeferredTextureBinding.consume();
        if (samplers == null) return;
        for (int i = 0; i < samplers.length; i++) glBindSampler(first + i, samplers[i]);
    }

    public static void glSamplerParameteri(int sampler, int pname, int param) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        RENDER_BACKEND.samplerParameteri(sampler, pname, param);
    }

    public static void glSamplerParameterf(int sampler, int pname, float param) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        RENDER_BACKEND.samplerParameterf(sampler, pname, param);
    }

    public static boolean glIsSampler(int sampler) { rejectExitCapture(); return RENDER_BACKEND.isSampler(sampler); }

    public static boolean glIsTexture(int texture) { rejectExitCapture(); return !GLSMTextureLifetime.isDeferredDelete(texture) && RENDER_BACKEND.isTexture(texture); }

    public static void glCreateTextures(int target, IntBuffer textures) {
        for (int i = textures.position(); i < textures.limit(); i++) textures.put(i, glCreateTextures(target));
    }

    public static void glCreateTextures(int target, int[] textures) {
        for (int i = 0; i < textures.length; i++) textures[i] = glCreateTextures(target);
    }

    public static void glBindTextures(int first, IntBuffer textures) {
        DeferredTextureBinding.consume();
        if (textures != null) glBindTextures(first, textures.remaining(), textures);
    }

    public static void glBindTextures(int first, int count, IntBuffer textures) {
        DeferredTextureBinding.consume();
        if (count < 0) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        if (first < 0 || first > MAX_ACTIVE_TEXTURE_UNITS - count) {
            GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
            return;
        }
        if (textures != null) requireRemaining(textures, count);
        for (int i = 0; i < count; i++) bindTextureUnitByName(first + i, textures == null ? 0 : textures.get(textures.position() + i));
    }

    public static void glBindTextures(int first, int[] textures) {
        DeferredTextureBinding.consume();
        if (textures != null) glBindTextures(first, textures.length, IntBuffer.wrap(textures));
    }

    public static void glBindMultiTextureEXT(int texunit, int target, int texture) {
        DeferredTextureBinding.consume();
        if (DisplayListManager.isRecording()) throw new UnsupportedOperationException("glBindMultiTextureEXT in display lists not yet implemented");
        if (!isValidTextureUnit(texunit - GL13.GL_TEXTURE0, texunit, "glBindMultiTextureEXT")) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final int saved = getActiveTextureUnitForServerState();
        glActiveTexture(texunit);
        try {
            glBindTexture(target, texture);
        } finally {
            glActiveTexture(GL13.GL_TEXTURE0 + saved);
        }
    }

    private static boolean isValidTextureUnit(int unit, int rawEnum, String function) {
        if (unit >= 0 && unit < MAX_ACTIVE_TEXTURE_UNITS) return true;
        GLStateManager.LOGGER.warn("{}({}) is not a valid texture unit enum (expected GL_TEXTURE0..GL_TEXTURE{}); ignoring", function, rawEnum, MAX_ACTIVE_TEXTURE_UNITS - 1);
        return false;
    }

    private static void requireRemaining(Buffer buffer, int count) {
        if (buffer.remaining() < count) throw new IllegalArgumentException("Number of remaining buffer elements is " + buffer.remaining() + ", must be at least " + count);
    }

    public static void glTexImage1D(int target, int level, int internalformat, int width, int border, int format, int type, ShortBuffer pixels) {
        glTexImage1D(target, level, internalformat, width, border, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexImage1D(int target, int level, int internalformat, int width, int border, int format, int type, IntBuffer pixels) {
        glTexImage1D(target, level, internalformat, width, border, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexImage1D(int target, int level, int internalformat, int width, int border, int format, int type, FloatBuffer pixels) {
        glTexImage1D(target, level, internalformat, width, border, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexImage1D(int target, int level, int internalformat, int width, int border, int format, int type, DoubleBuffer pixels) {
        glTexImage1D(target, level, internalformat, width, border, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexImage1D(int target, int level, int internalformat, int width, int border, int format, int type, long pixelBufferOffset) {
        beginPixelBufferUpload("glTexImage1D");
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        RENDER_BACKEND.texImage1D(target, level, internalformat, width, border, format, type, pixelBufferOffset);
        TextureAllocations.boundImage("tex_image_1d", target, level, internalformat, width, 1, 1);
        if (level == 0) TextureInfoCache.INSTANCE.onBoundStorage(target, internalformat, width, 1);
    }

    public static void glTexImage1D(int target, int level, int internalformat, int width, int border, int format, int type, ByteBuffer pixels) {
        beforeTextureTransfer();
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glTexImage1D in display lists not yet implemented");
        }
        suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texImage1D(target, level, internalformat, width, border, format, type, pixels);
            TextureAllocations.boundImage("tex_image_1d", target, level, internalformat, width, 1, 1);
            if (level == 0) TextureInfoCache.INSTANCE.onBoundStorage(target, internalformat, width, 1);
        } finally {
            restorePixelUnpackBuffer();
        }
    }

    public static void glTexImage3D(int target, int level, int internalformat, int width, int height, int depth, int border, int format, int type, ShortBuffer pixels) {
        glTexImage3D(target, level, internalformat, width, height, depth, border, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexImage3D(int target, int level, int internalformat, int width, int height, int depth, int border, int format, int type, FloatBuffer pixels) {
        glTexImage3D(target, level, internalformat, width, height, depth, border, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexImage3D(int target, int level, int internalformat, int width, int height, int depth, int border, int format, int type, DoubleBuffer pixels) {
        glTexImage3D(target, level, internalformat, width, height, depth, border, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexImage3D(int target, int level, int internalformat, int width, int height, int depth, int border, int format, int type, long pixelBufferOffset) {
        beginPixelBufferUpload("glTexImage3D");
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        recordGpuCommand(GpuCommandType.TEX_IMAGE_3D, GpuCommandPhase.BEGIN, target, packDimensions(width, height));
        RENDER_BACKEND.texImage3D(target, level, internalformat, width, height, depth, border, format, type, pixelBufferOffset);
        TextureAllocations.boundImage("tex_image_3d", target, level, internalformat, width, height, depth);
        if (level == 0) TextureInfoCache.INSTANCE.onBoundStorage(target, internalformat, width, height);
        recordGpuCommand(GpuCommandType.TEX_IMAGE_3D, GpuCommandPhase.END, target, packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_IMAGE_3D);
    }

    public static void glTexImage3D(int target, int level, int internalformat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        beforeTextureTransfer();
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glTexImage3D in display lists not yet implemented");
        }
        recordGpuCommand(GpuCommandType.TEX_IMAGE_3D, GpuCommandPhase.BEGIN, target, packDimensions(width, height));
        suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texImage3D(target, level, internalformat, width, height, depth, border, format, type, pixels);
            TextureAllocations.boundImage("tex_image_3d", target, level, internalformat, width, height, depth);
            if (level == 0) TextureInfoCache.INSTANCE.onBoundStorage(target, internalformat, width, height);
        } finally {
            restorePixelUnpackBuffer();
        }
        recordGpuCommand(GpuCommandType.TEX_IMAGE_3D, GpuCommandPhase.END, target, packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_IMAGE_3D);
    }

    public static void glTexImage3D(int target, int level, int internalformat, int width, int height, int depth, int border, int format, int type, IntBuffer pixels) {
        beforeTextureTransfer();
        internalformat = changeFormatIfDeprecated(internalformat, type);
        type = remapPixelTypeForGLES(format, type);
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glTexImage3D in display lists not yet implemented");
        }
        recordGpuCommand(GpuCommandType.TEX_IMAGE_3D, GpuCommandPhase.BEGIN, target, packDimensions(width, height));
        suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texImage3D(target, level, internalformat, width, height, depth, border, format, type, pixels);
            TextureAllocations.boundImage("tex_image_3d", target, level, internalformat, width, height, depth);
            if (level == 0) TextureInfoCache.INSTANCE.onBoundStorage(target, internalformat, width, height);
        } finally {
            restorePixelUnpackBuffer();
        }
        recordGpuCommand(GpuCommandType.TEX_IMAGE_3D, GpuCommandPhase.END, target, packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_IMAGE_3D);
    }

    public static void glTexSubImage1D(int target, int level, int xoffset, int width, int format, int type, ShortBuffer pixels) {
        glTexSubImage1D(target, level, xoffset, width, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage1D(int target, int level, int xoffset, int width, int format, int type, IntBuffer pixels) {
        glTexSubImage1D(target, level, xoffset, width, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage1D(int target, int level, int xoffset, int width, int format, int type, FloatBuffer pixels) {
        glTexSubImage1D(target, level, xoffset, width, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage1D(int target, int level, int xoffset, int width, int format, int type, DoubleBuffer pixels) {
        glTexSubImage1D(target, level, xoffset, width, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage1D(int target, int level, int xoffset, int width, int format, int type, long pixelBufferOffset) {
        beginPixelBufferUpload("glTexSubImage1D");
        RENDER_BACKEND.texSubImage1D(target, level, xoffset, width, format, type, pixelBufferOffset);
    }

    public static void glTexSubImage1D(int target, int level, int xoffset, int width, int format, int type, ByteBuffer pixels) {
        beforeTextureTransfer();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glTexSubImage1D in display lists not yet implemented");
        }
        suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texSubImage1D(target, level, xoffset, width, format, type, pixels);
        } finally {
            restorePixelUnpackBuffer();
        }
    }

    public static void glTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ShortBuffer pixels) {
        glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, IntBuffer pixels) {
        glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, FloatBuffer pixels) {
        glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, DoubleBuffer pixels) {
        glTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixelBytes(pixels));
        keepPixelsAlive(pixels);
    }

    public static void glTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, long pixelBufferOffset) {
        beginPixelBufferUpload("glTexSubImage3D");
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_3D, GpuCommandPhase.BEGIN, target, packDimensions(width, height));
        RENDER_BACKEND.texSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixelBufferOffset);
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_3D, GpuCommandPhase.END, target, packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_SUB_IMAGE_3D);
    }

    public static void glTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        beforeTextureTransfer();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glTexSubImage3D in display lists not yet implemented");
        }
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_3D, GpuCommandPhase.BEGIN, target, packDimensions(width, height));
        suspendPixelUnpackBuffer();
        try {
            RENDER_BACKEND.texSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
        } finally {
            restorePixelUnpackBuffer();
        }
        recordGpuCommand(GpuCommandType.TEX_SUB_IMAGE_3D, GpuCommandPhase.END, target, packDimensions(width, height));
        gpuCheckpoint(GpuCommandType.TEX_SUB_IMAGE_3D);
    }

    public static void glCopyTexImage1D(int target, int level, int internalFormat, int x, int y, int width, int border) {
        beforeTextureTransfer();
            if (DisplayListManager.isRecording()) {
                throw new UnsupportedOperationException("glCopyTexImage1D in display lists not yet implemented - if you see this, please report!");
            }
            RENDER_BACKEND.copyTexImage1D(target, level, internalFormat, x, y, width, border);
            TextureAllocations.boundImage("copy_tex_image_1d", target, level, internalFormat, width, 1, 1);
        }

    public static void glCopyTexSubImage1D(int target, int level, int xoffset, int x, int y, int width) {
        beforeTextureTransfer();
            if (DisplayListManager.isRecording()) {
                throw new UnsupportedOperationException("glCopyTexSubImage1D in display lists not yet implemented - if you see this, please report!");
            }
            RENDER_BACKEND.copyTexSubImage1D(target, level, xoffset, x, y, width);
        }

    public static void glCopyTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        beforeTextureTransfer();
            if (DisplayListManager.isRecording()) {
                throw new UnsupportedOperationException("glCopyTexSubImage3D in display lists not yet implemented - if you see this, please report!");
            }
            RENDER_BACKEND.copyTexSubImage3D(target, level, xoffset, yoffset, zoffset, x, y, width, height);
        }

    public static void glPixelStoref(int pname, float param) {
            glPixelStorei(pname, param < 0 ? -Math.round(-param) : Math.round(param));
        }

    public static void forcePixelUnpackState(PixelStoreState target) {
            PixelStoreState.applyDiff(ctx().pixelUnpackState, target, false);
        }

    public static void restorePixelUnpackState(PixelStoreState applied) {
            PixelStoreState.applyDiff(applied, ctx().pixelUnpackState, false);
        }

    public static void glGenerateMipmap(int target) {
        beforeTextureTransfer();
            recordGpuCommand(GpuCommandType.GENERATE_MIPMAP, GpuCommandPhase.BEGIN, getBoundTextureForGpuDiagnostics(), target);
            RENDER_BACKEND.generateMipmap(target);
            recordGpuCommand(GpuCommandType.GENERATE_MIPMAP, GpuCommandPhase.END, getBoundTextureForGpuDiagnostics(), target);
            gpuCheckpoint(GpuCommandType.GENERATE_MIPMAP);
        }

    public static void setActiveTexture(int textureUnit) {
            glActiveTexture(textureUnit);
        }

    public static int remapTexClamp(int pname, int param) {
            if (param == GL11.GL_CLAMP && (pname == GL11.GL_TEXTURE_WRAP_S || pname == GL11.GL_TEXTURE_WRAP_T || pname == GL12.GL_TEXTURE_WRAP_R)) {
                return GL12.GL_CLAMP_TO_EDGE;
            }
            return param;
        }

    public static float remapTexClamp(int pname, float param) {
            if ((int) param == GL11.GL_CLAMP && (pname == GL11.GL_TEXTURE_WRAP_S || pname == GL11.GL_TEXTURE_WRAP_T || pname == GL12.GL_TEXTURE_WRAP_R)) {
                return (float) GL12.GL_CLAMP_TO_EDGE;
            }
            return param;
        }

    public static void remapTexClampBuffer(int pname, IntBuffer params) {
            if (params.remaining() >= 1) {
                final int val = params.get(params.position());
                final int remapped = remapTexClamp(pname, val);
                if (remapped != val) params.put(params.position(), remapped);
            }
        }

    public static void glBindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        DeferredTextureBinding.consume();
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        final ImageUnitBinding binding = glCtx.imageUnits.get(unit);
        if (binding == null || level < 0 || layer < 0 || !isImageFormat(format)
                || (access != GL15.GL_READ_ONLY && access != GL15.GL_WRITE_ONLY && access != GL15.GL_READ_WRITE)) {
            GLStateManager.recordError(GL11.GL_INVALID_VALUE);
            return;
        }
        if (GLSMTextureLifetime.isDeferredDelete(texture)) return;
        binding.setBinding(texture, level, texture != 0 && layered, texture != 0 ? layer : 0, access, format);
        if (texture != 0 && unit > glCtx.maxBoundImageUnit) glCtx.maxBoundImageUnit = unit;
        RENDER_BACKEND.bindImageTexture(unit, texture, level, layered, layer, access, format);
    }

    public static void glBindImageTextures(int first, int count, IntBuffer textures) {
        DeferredTextureBinding.consume();
        if (first < 0 || count < 0) return;
        // Reading the last unit allocates the lazily sized table, so the range check also sizes it.
        if (count > 0 && ctx().imageUnits.get(first + count - 1) == null) return;
        if (textures != null) requireRemaining(textures, count);
        for (int i = 0; i < count; i++) bindImageUnitByName(first + i, textures == null ? 0 : textures.get(textures.position() + i));
    }

    public static void glBindImageTextures(int first, IntBuffer textures) {
        DeferredTextureBinding.consume();
        if (textures != null) glBindImageTextures(first, textures.remaining(), textures);
    }

    public static void glBindImageTextures(int first, int[] textures) {
        DeferredTextureBinding.consume();
        if (textures != null) glBindImageTextures(first, textures.length, IntBuffer.wrap(textures));
    }

    /**
     * Binds a whole texture to an image unit: level 0, layered for array, cube and multisample-array targets, and
     * read-write access in the texture's own internal format. A deferred name is rejected, and a format the driver
     * cannot bind as an image is skipped.
     */
    private static void bindImageUnitByName(int unit, int texture) {
        if (texture == 0) {
            glBindImageTexture(unit, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8);
            return;
        }
        if (GLSMTextureLifetime.isDeferredDelete(texture)) return;
        final int format = TextureInfoCache.INSTANCE.getInfo(texture).getInternalFormat();
        if (!isImageFormat(format)) return;
        final boolean layered = switch (GLSMTextureLifetime.targetOf(texture)) {
            case GL30.GL_TEXTURE_1D_ARRAY, GL30.GL_TEXTURE_2D_ARRAY, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP, GL40.GL_TEXTURE_CUBE_MAP_ARRAY, GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY -> true;
            default -> false;
        };
        glBindImageTexture(unit, texture, 0, layered, 0, GL15.GL_READ_WRITE, format);
    }

    public static boolean isImageFormat(int format) {
        return switch (format) {
            case GL30.GL_RGBA32F, GL30.GL_RGBA16F, GL30.GL_RG32F, GL30.GL_RG16F, GL30.GL_R11F_G11F_B10F, GL30.GL_R32F, GL30.GL_R16F,
                 GL30.GL_RGBA32UI, GL30.GL_RGBA16UI, GL33.GL_RGB10_A2UI, GL30.GL_RGBA8UI, GL30.GL_RG32UI, GL30.GL_RG16UI, GL30.GL_RG8UI, GL30.GL_R32UI, GL30.GL_R16UI, GL30.GL_R8UI,
                 GL30.GL_RGBA32I, GL30.GL_RGBA16I, GL30.GL_RGBA8I, GL30.GL_RG32I, GL30.GL_RG16I, GL30.GL_RG8I, GL30.GL_R32I, GL30.GL_R16I, GL30.GL_R8I,
                 GL11.GL_RGBA16, GL11.GL_RGB10_A2, GL11.GL_RGBA8, GL30.GL_RG16, GL30.GL_RG8, GL30.GL_R16, GL30.GL_R8,
                 GL31.GL_RGBA16_SNORM, GL31.GL_RGBA8_SNORM, GL31.GL_RG16_SNORM, GL31.GL_RG8_SNORM, GL31.GL_R16_SNORM, GL31.GL_R8_SNORM -> true;
            default -> false;
        };
    }

    public static ImageUnitBinding getImageUnitBinding(int unit) {
            return ctx().imageUnits.get(unit);
        }

    public static IntegerStateStack getActiveTextureUnitStack() {
            return ctx().activeTextureUnit;
        }

    public static TextureUnitArray getTextures() {
            return ctx().textures;
        }
}
