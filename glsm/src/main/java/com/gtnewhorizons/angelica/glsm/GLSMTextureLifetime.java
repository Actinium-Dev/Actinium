package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.debug.capture.TextureAllocations;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;

import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.stacks.TextureBindingStack;
import com.gtnewhorizons.angelica.glsm.states.ImageUnitBinding;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.function.IntConsumer;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.MAX_ACTIVE_TEXTURE_UNITS;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.SplashState.isSplashComplete;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.registeredContexts;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.restorePixelUnpackBuffer;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.suspendPixelUnpackBuffer;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/**
 * Tracks the lifetime of texture names between the delete that retires them and the driver call that frees them.
 *
 * <p>Compat-profile drivers silently recreate a texture when it is bound after deletion, while core-profile drivers
 * raise {@code GL_INVALID_OPERATION}. Vanilla and mods bind deleted names often enough that the error path is not
 * viable, so a deleted texture keeps its name valid until {@code glGenTextures} has a reason to recycle it. Until then
 * the name is either attached to a framebuffer, which keeps its storage, or released to empty levels after
 * {@link #RELEASE_DELAY_FRAMES} frames so the GPU memory is returned without invalidating the name.
 *
 * <p>Rebinding a deferred name rescues it: the name is dropped from the state machine and its storage and parameters
 * are reset to the defaults a freshly generated texture reports.
 */
public final class GLSMTextureLifetime {

    private GLSMTextureLifetime() {}

    // Both drawables use the same texture names while Forge renders the splash.
    private static final Object SPLASH_LOCK = new Object();
    private static final Int2LongOpenHashMap deferredDeleteTextures = new Int2LongOpenHashMap();
    static final long DEFERRED_ABSENT = Long.MIN_VALUE;
    static final long DEFERRED_ATTACHED = -1;
    static final long DEFERRED_RELEASED = -2;
    static final int RELEASE_DELAY_FRAMES = 3;
    private static final ThreadLocal<IntArrayList> capturedDeletes = new ThreadLocal<>();
    private static long frameIndex;
    private static long nextReleaseFrame = Long.MAX_VALUE;
    private static final int GENERATED = -1;
    private static final Int2IntOpenHashMap textureTargets = new Int2IntOpenHashMap();
    private static final Int2IntOpenHashMap textureFramebufferRefs = new Int2IntOpenHashMap();
    private static final FloatBuffer TRANSPARENT_BLACK = BufferUtils.createFloatBuffer(4);
    private static final ProfilePoint Z_TEX_RELEASE_STORAGE = new ProfilePoint("texReleaseStorage");
    private static final ProfilePoint Z_TEX_RESCUE_RESET = new ProfilePoint("texRescueReset");
    private static final ProfilePoint Z_TEX_FLUSH_DELETES = new ProfilePoint("texFlushDeletes");
    static {
        deferredDeleteTextures.defaultReturnValue(DEFERRED_ABSENT);
    }

    /**
     * Defers deleting a texture until it has been reclaimed: the name stays valid, so the driver never sees a bind
     * or attach of a name it already forgot.
     */
    static void deferDeleteTexture(int id) {
        final GLContextState glCtx = ctx();
        if (id == 0) return;
        BatchStateGuard.beforeTextureOrFramebufferAccess();

        final int savedUnit = GLSMTextures.getActiveTextureUnitForServerState();
        int activeUnit = savedUnit;
        if (isCachingEnabled()) {
            final boolean deleting2D = targetOf(id) == GL11.GL_TEXTURE_2D;
            for (int unit = 0; unit <= glCtx.maxBoundTextureUnit; unit++) {
                final TextureBindingStack bindings = glCtx.textures.getTextureUnitBindings(unit);
                int targets = bindings.slotsHolding(id);
                final boolean probe2D = deleting2D && GLSMTextures.needs2DBindingQuery(bindings);
                if (targets == 0 && !probe2D) continue;
                if (unit != activeUnit) {
                    RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + unit);
                    activeUnit = unit;
                }
                if (probe2D && bindTook(GL11.GL_TEXTURE_2D, id)) targets |= 1 << TextureTargets.TEXTURE_2D;
                if (targets == 0) continue;
                glCtx.invalidateModelDrawInputs();
                for (int slots = targets; slots != 0; slots &= slots - 1) {
                    final int slot = Integer.numberOfTrailingZeros(slots);
                    RENDER_BACKEND.bindTexture(TextureTargets.target(slot), 0);
                    bindings.markApplied(slot);
                }
                mod(bindings).clear(targets);
                if ((targets & 1 << TextureTargets.TEXTURE_2D) != 0) {
                    GLSMTextures.notifyTextureBindSync(GL11.GL_TEXTURE_2D, unit, 0);
                }
            }
        } else {
            final int target = targetOf(id);
            for (int unit = 0; unit < MAX_ACTIVE_TEXTURE_UNITS; unit++) {
                RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + unit);
                if (bindTook(target, id)) RENDER_BACKEND.bindTexture(target, 0);
                activeUnit = unit;
            }
        }

        for (int i = 0; i <= glCtx.maxBoundImageUnit; i++) {
            final ImageUnitBinding image = glCtx.imageUnits.get(i);
            if (image != null && image.getTexture() == id) {
                RENDER_BACKEND.bindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8);
                image.reset();
            }
        }

        if (activeUnit != savedUnit) {
            RENDER_BACKEND.activeTexture(GL13.GL_TEXTURE0 + savedUnit);
        }

        detachFromFramebuffer(glCtx, GL30.GL_DRAW_FRAMEBUFFER, glCtx.drawFramebuffer, id);
        if (glCtx.readFramebuffer != glCtx.drawFramebuffer) detachFromFramebuffer(glCtx, GL30.GL_READ_FRAMEBUFFER, glCtx.readFramebuffer, id);
        markDeferred(id);
    }

    /**
     * Enters {@code id} into the state machine. A name that is still attached somewhere keeps its storage, so the
     * release is only scheduled once the last framebuffer slot drops it.
     */
    static void markDeferred(int id) {
        if (isSplashComplete()) {
            defer(id);
        } else {
            synchronized (SPLASH_LOCK) {
                defer(id);
            }
        }
    }

    private static void defer(int id) {
        if (textureFramebufferRefs.get(id) > 0) deferredDeleteTextures.put(id, DEFERRED_ATTACHED);
        else scheduleRelease(id);
        final IntArrayList capture = capturedDeletes.get();
        if (capture != null) capture.add(id);
    }

    /** No frames elapse between temporary pipelines. Other threads still need the usual delay. */
    public static void captureDeletes() {
        if (capturedDeletes.get() != null) throw new IllegalStateException("Nested texture delete capture");
        capturedDeletes.set(new IntArrayList());
    }

    public static void releaseCapturedDeletes() {
        final IntArrayList capture = capturedDeletes.get();
        capturedDeletes.remove();
        for (int i = 0; i < capture.size(); i++) {
            final int id = capture.getInt(i);
            synchronized (SPLASH_LOCK) {
                if (deferredDeleteTextures.get(id) < 0) continue;
                releaseStorage(id);
                deferredDeleteTextures.put(id, DEFERRED_RELEASED);
            }
        }
    }

    private static void scheduleRelease(int id) {
        deferredDeleteTextures.put(id, frameIndex);
        nextReleaseFrame = Math.min(nextReleaseFrame, frameIndex + RELEASE_DELAY_FRAMES);
    }

    static final long BIND_REJECTED = Long.MIN_VALUE + 1;

    /**
     * Claims a deferred name for a bind, rescuing it. Returns {@link #BIND_REJECTED} when the bind target contradicts
     * the target the texture was created with, which must drop the bind instead of retargeting a live texture.
     */
    static long claimForBind(int texture, int target) {
        if (texture <= 0) return DEFERRED_ABSENT;
        if (isSplashComplete()) return claim(texture, target);
        synchronized (SPLASH_LOCK) {
            return claim(texture, target);
        }
    }

    private static long claim(int texture, int target) {
        final long state = deferredDeleteTextures.isEmpty() ? DEFERRED_ABSENT : deferredDeleteTextures.get(texture);
        final int known = textureTargets.get(texture);
        if (state != DEFERRED_ABSENT) return targetOf(texture) == target ? deferredDeleteTextures.remove(texture) : BIND_REJECTED;
        if (known > 0) return known == target ? DEFERRED_ABSENT : BIND_REJECTED;
        if (known == GENERATED) textureTargets.put(texture, target);
        else if (known != -target) textureTargets.put(texture, -target);
        return DEFERRED_ABSENT;
    }

    static void finishRescue(int target, int texture, long claim) {
        if (claim != DEFERRED_ABSENT) {
            resetRescuedTexture(target, texture, claim);
            CaptureResources.created("texture", texture);
        }
    }

    static int targetOf(int texture) {
        final int target = knownTargetOf(texture);
        return target != 0 ? target : GL11.GL_TEXTURE_2D;
    }

    static int knownTargetOf(int texture) {
        if (isSplashComplete()) return knownTarget(texture);
        synchronized (SPLASH_LOCK) {
            return knownTarget(texture);
        }
    }

    private static int knownTarget(int texture) {
        final int target = Math.abs(textureTargets.get(texture));
        return target > 1 ? target : 0;
    }

    static void markGenerated(int texture) {
        recordTarget(texture, GENERATED);
    }

    static boolean isDeferredDelete(int texture) {
        if (texture == 0) return false;
        if (isSplashComplete()) return deferredDeleteTextures.containsKey(texture);
        synchronized (SPLASH_LOCK) {
            return deferredDeleteTextures.containsKey(texture);
        }
    }

    /**
     * Advances the frame counter and releases the storage of every deferred texture whose delay has elapsed. Deletion
     * stays deferred until {@link #flushDeferredTextureDeletes()}: releasing only empties the storage so the name keeps
     * working, while flushing hands the name back to the driver.
     */
    public static void onFrameEnd() {
        if (!isSplashComplete()) return;
        frameIndex++;
        releaseDueTextures(GLSMTextureLifetime::releaseStorage);
    }

    static void releaseDueTextures(IntConsumer releaseStorage) {
        if (frameIndex < nextReleaseFrame) return;
        nextReleaseFrame = Long.MAX_VALUE;
        for (var iterator = FastutilIterators.fastIterator(deferredDeleteTextures); iterator.hasNext(); ) {
            Int2LongMap.Entry entry = iterator.next();
            final long since = entry.getLongValue();
            if (since < 0) continue;
            if (frameIndex - since < RELEASE_DELAY_FRAMES) {
                nextReleaseFrame = Math.min(nextReleaseFrame, since + RELEASE_DELAY_FRAMES);
                continue;
            }
            final int id = entry.getIntKey();
            releaseStorage.accept(id);
            entry.setValue(DEFERRED_RELEASED);
        }
    }

    /** Counts deferred names whose storage has not been released yet, for tests and diagnostics. */
    public static int deferredTexturesAwaitingRelease() {
        synchronized (SPLASH_LOCK) {
            return countUnreleased();
        }
    }

    private static int countUnreleased() {
        int count = 0;
        final LongIterator it = deferredDeleteTextures.values().iterator();
        while (it.hasNext()) {
            if (it.nextLong() != DEFERRED_RELEASED) count++;
        }
        return count;
    }

    /**
     * Advances the frame counter without running a release pass. Production reaches the same counter through
     * {@link #onFrameEnd()}; tests drive it separately so a pass can run with an injected release action.
     */
    static void advanceFrameForTesting() {
        frameIndex++;
    }

    /** Clears the shared tables so one test's names never leak into the next. */
    static void resetForTesting() {
        deferredDeleteTextures.clear();
        textureTargets.clear();
        textureFramebufferRefs.clear();
        frameIndex = 0;
        nextReleaseFrame = Long.MAX_VALUE;
    }

    /** Drops every released name from the table the way {@link #flushDeferredTextureDeletes()} does, minus the driver. */
    static int flushReleasedForTesting() {
        int flushed = 0;
        final var it = FastutilIterators.fastIterator(deferredDeleteTextures);
        while (it.hasNext()) {
            final Int2LongMap.Entry entry = it.next();
            if (entry.getLongValue() == DEFERRED_ATTACHED) continue;
            final int id = entry.getIntKey();
            it.remove();
            textureTargets.remove(id);
            flushed++;
        }
        return flushed;
    }

    private static boolean hasReleasableStorage(int target) {
        return target == GL11.GL_TEXTURE_1D || target == GL11.GL_TEXTURE_2D || target == GL12.GL_TEXTURE_3D
            || target == GL31.GL_TEXTURE_RECTANGLE || target == GL31.GL_TEXTURE_BUFFER;
    }

    private static void releaseStorage(int id) {
        final int target = targetOf(id);
        if (!hasReleasableStorage(target)) return;

        final long token = RenderProfiling.beginCpu(Z_TEX_RELEASE_STORAGE);
        try {
            final int previous = RENDER_BACKEND.getInteger(TextureTargets.bindingQuery(target));
            RENDER_BACKEND.bindTexture(target, id);
            try {
                if (bindTook(target, id)) releaseBoundStorage(target);
            } finally {
                RENDER_BACKEND.bindTexture(target, previous == id ? 0 : previous);
            }
        } finally {
            RenderProfiling.endCpu(token);
        }
    }

    static void recordTarget(int texture, int target) {
        if (texture <= 0) return;
        if (isSplashComplete()) {
            textureTargets.put(texture, target);
        } else {
            synchronized (SPLASH_LOCK) {
                textureTargets.put(texture, target);
            }
        }
    }

    private static void releaseBoundStorage(int target) {
        if (target == GL31.GL_TEXTURE_BUFFER) {
            RENDER_BACKEND.texBuffer(target, GL30.GL_R32UI, 0);
            return;
        }
        if (RenderSystem.supportsTextureStorage() && RENDER_BACKEND.getTexParameteri(target, GL42.GL_TEXTURE_IMMUTABLE_FORMAT) != 0) return;
        int size = RENDER_BACKEND.getTexLevelParameteri(target, 0, GL11.GL_TEXTURE_WIDTH);
        if (target != GL11.GL_TEXTURE_1D) size = Math.max(size, RENDER_BACKEND.getTexLevelParameteri(target, 0, GL11.GL_TEXTURE_HEIGHT));
        if (target == GL12.GL_TEXTURE_3D) size = Math.max(size, RENDER_BACKEND.getTexLevelParameteri(target, 0, GL12.GL_TEXTURE_DEPTH));
        final int levels = target == GL31.GL_TEXTURE_RECTANGLE ? 1 : Math.max(1, 32 - Integer.numberOfLeadingZeros(size));
        suspendPixelUnpackBuffer();
        try {
            for (int level = 0; level < levels; level++) {
                switch (target) {
                    case GL11.GL_TEXTURE_1D -> RENDER_BACKEND.texImage1D(target, level, GL11.GL_RGBA8, 0, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                    case GL12.GL_TEXTURE_3D -> RENDER_BACKEND.texImage3D(target, level, GL11.GL_RGBA8, 0, 0, 0, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                    default -> RENDER_BACKEND.texImage2D(target, level, GL11.GL_RGBA8, 0, 0, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                }
                TextureAllocations.boundImage("release_texture_storage", target, level, GL11.GL_RGBA8, 0, 0, target == GL12.GL_TEXTURE_3D ? 0 : 1);
            }
        } finally {
            restorePixelUnpackBuffer();
        }
    }

    private static boolean bindTook(int target, int texture) {
        return RENDER_BACKEND.getInteger(TextureTargets.bindingQuery(target)) == texture;
    }

    private static void resetRescuedTexture(int target, int texture, long state) {
        long texRescueResetToken = RenderProfiling.beginCpu(Z_TEX_RESCUE_RESET);
        try {
            if (!bindTook(target, texture)) return;
            if (state >= 0 && hasReleasableStorage(target)) releaseBoundStorage(target);
            if (target == GL31.GL_TEXTURE_BUFFER || target == GL32.GL_TEXTURE_2D_MULTISAMPLE || target == GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY) return;
            final boolean rectangle = target == GL31.GL_TEXTURE_RECTANGLE;
            final int wrap = rectangle ? GL12.GL_CLAMP_TO_EDGE : GL11.GL_REPEAT;
            RENDER_BACKEND.texParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, rectangle ? GL11.GL_LINEAR : GL11.GL_NEAREST_MIPMAP_LINEAR);
            RENDER_BACKEND.texParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            RENDER_BACKEND.texParameteri(target, GL11.GL_TEXTURE_WRAP_S, wrap);
            RENDER_BACKEND.texParameteri(target, GL11.GL_TEXTURE_WRAP_T, wrap);
            RENDER_BACKEND.texParameteri(target, GL12.GL_TEXTURE_WRAP_R, wrap);
            RENDER_BACKEND.texParameteri(target, GL12.GL_TEXTURE_BASE_LEVEL, 0);
            if (!rectangle) RENDER_BACKEND.texParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, 1000);
            RENDER_BACKEND.texParameterf(target, GL12.GL_TEXTURE_MIN_LOD, -1000.0f);
            RENDER_BACKEND.texParameterf(target, GL12.GL_TEXTURE_MAX_LOD, 1000.0f);
            RENDER_BACKEND.texParameteri(target, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            RENDER_BACKEND.texParameteri(target, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL);
            RENDER_BACKEND.texParameteri(target, GL33.GL_TEXTURE_SWIZZLE_R, GL11.GL_RED);
            RENDER_BACKEND.texParameteri(target, GL33.GL_TEXTURE_SWIZZLE_G, GL11.GL_GREEN);
            RENDER_BACKEND.texParameteri(target, GL33.GL_TEXTURE_SWIZZLE_B, GL11.GL_BLUE);
            RENDER_BACKEND.texParameteri(target, GL33.GL_TEXTURE_SWIZZLE_A, GL11.GL_ALPHA);
            if (!RenderSystem.isGLES()) {
                RENDER_BACKEND.texParameterf(target, GL14.GL_TEXTURE_LOD_BIAS, 0.0f);
                RENDER_BACKEND.texParameterfv(target, GL11.GL_TEXTURE_BORDER_COLOR, TRANSPARENT_BLACK);
            }
            if (RenderSystem.supportsStencilTexturing()) RENDER_BACKEND.texParameteri(target, GL43.GL_DEPTH_STENCIL_TEXTURE_MODE, GL11.GL_DEPTH_COMPONENT);
            if (RENDER_BACKEND.isAnisotropicSupported()) RENDER_BACKEND.texParameterf(target, EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT, 1.0f);
        } finally {
            RenderProfiling.endCpu(texRescueResetToken);
        }
    }

    /** Flush deferred deletes so the driver can recycle names. */
    static void flushDeferredTextureDeletes() {
        if (!isSplashComplete() || deferredDeleteTextures.isEmpty()) return;
        long texFlushDeletesToken = RenderProfiling.beginCpu(Z_TEX_FLUSH_DELETES);
        try {
            final var it = FastutilIterators.fastIterator(deferredDeleteTextures);
            while (it.hasNext()) {
                final Int2LongMap.Entry entry = it.next();
                if (entry.getLongValue() == DEFERRED_ATTACHED) continue;
                final int id = entry.getIntKey();
                it.remove();
                RENDER_BACKEND.deleteTextures(id);
                textureTargets.remove(id);
                // Every live context keeps its own cached bindings, so each has to forget the name.
                for (GLContextState glCtx : registeredContexts) {
                    GLSMTextures.clearTextureBindings(glCtx, id);
                }
            }
        } finally {
            RenderProfiling.endCpu(texFlushDeletesToken);
        }
    }

    private static final int DEPTH_SLOT = 16;
    private static final int STENCIL_SLOT = 17;
    static final int FRAMEBUFFER_SLOTS = 18;

    private static int attachmentSlot(int attachment) {
        return switch (attachment) {
            case GL30.GL_DEPTH_ATTACHMENT -> DEPTH_SLOT;
            case GL30.GL_STENCIL_ATTACHMENT -> STENCIL_SLOT;
            default -> attachment >= GL30.GL_COLOR_ATTACHMENT0 && attachment <= GL30.GL_COLOR_ATTACHMENT15 ? attachment - GL30.GL_COLOR_ATTACHMENT0 : -1;
        };
    }

    private static int slotAttachment(int slot) {
        return switch (slot) {
            case DEPTH_SLOT -> GL30.GL_DEPTH_ATTACHMENT;
            case STENCIL_SLOT -> GL30.GL_STENCIL_ATTACHMENT;
            default -> GL30.GL_COLOR_ATTACHMENT0 + slot;
        };
    }

    static boolean beginAttach(int target, int attachment, int texture) {
        final GLContextState glCtx = ctx();
        return beginAttach(glCtx, target == GL30.GL_READ_FRAMEBUFFER ? glCtx.readFramebuffer : glCtx.drawFramebuffer, attachment, texture);
    }

    static boolean beginAttach(GLContextState glCtx, int framebuffer, int attachment, int texture) {
        if (isDeferredDelete(texture)) return false;
        if (framebuffer == glCtx.drawFramebuffer) BatchStateGuard.beforeTextureOrFramebufferAccess();
        trackFramebufferAttachment(glCtx, framebuffer, attachment, texture);
        return true;
    }

    static void trackFramebufferAttachment(GLContextState glCtx, int framebuffer, int attachment, int texture) {
        if (framebuffer == 0) return;
        if (attachment == GL30.GL_DEPTH_STENCIL_ATTACHMENT) {
            trackFramebufferAttachment(glCtx, framebuffer, GL30.GL_DEPTH_ATTACHMENT, texture);
            trackFramebufferAttachment(glCtx, framebuffer, GL30.GL_STENCIL_ATTACHMENT, texture);
            return;
        }
        final int slot = attachmentSlot(attachment);
        if (slot < 0) return;
        int[] slots = glCtx.framebufferTextures.get(framebuffer);
        if (slots == null) {
            if (texture == 0) return;
            slots = new int[FRAMEBUFFER_SLOTS];
            synchronized (glCtx.framebufferTextures) {
                final int[] current = glCtx.framebufferTextures.get(framebuffer);
                if (current == null) glCtx.framebufferTextures.put(framebuffer, slots);
                else slots = current;
            }
        }
        setFramebufferSlot(slots, slot, texture);
    }

    static void setFramebufferSlot(int[] slots, int slot, int texture) {
        if (isSplashComplete() && !RENDER_BACKEND.sharesFramebuffers()) {
            updateAttachment(slots, slot, texture);
        } else {
            synchronized (SPLASH_LOCK) {
                updateAttachment(slots, slot, texture);
            }
        }
    }

    private static void updateAttachment(int[] slots, int slot, int texture) {
        final int previous = slots[slot];
        if (previous == texture) return;
        slots[slot] = texture;
        changeAttachment(previous, texture);
    }

    private static void changeAttachment(int previous, int texture) {
        if (texture != 0) textureFramebufferRefs.addTo(texture, 1);
        if (previous != 0 && textureFramebufferRefs.addTo(previous, -1) == 1) {
            textureFramebufferRefs.remove(previous);
            if (deferredDeleteTextures.get(previous) == DEFERRED_ATTACHED) scheduleRelease(previous);
        }
    }

    private static void detachFromFramebuffer(GLContextState glCtx, int target, int framebuffer, int texture) {
        final int[] slots = glCtx.framebufferTextures.get(framebuffer);
        if (slots == null) return;
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] != texture) continue;
            RENDER_BACKEND.framebufferTexture2D(target, slotAttachment(slot), GL11.GL_TEXTURE_2D, 0, 0);
            setFramebufferSlot(slots, slot, 0);
        }
    }
}
