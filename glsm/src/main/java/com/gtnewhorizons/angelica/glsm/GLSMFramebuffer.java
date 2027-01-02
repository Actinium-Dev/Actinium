package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureChanges;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;

import com.gtnewhorizons.angelica.glsm.DisplayListManager.RecordMode;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandPhase;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;
import com.gtnewhorizons.angelica.glsm.stacks.DrawBuffersStack;
import com.gtnewhorizons.angelica.glsm.states.FramebufferState;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.beforeUncapturedStateChange;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.DEFAULT_DRAW_BUFFER;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.ctx;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.gpuCheckpoint;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.initConfig;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isCachingEnabled;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.isGpuDiagnosticCacheTrusted;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.mod;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordGpuCommand;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.recordError;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.rejectExitCapture;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.remapPixelTypeForGLES;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.requireContext;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.restorePixelPackBuffer;
import static com.gtnewhorizons.angelica.glsm.GLStateManager.suspendPixelPackBuffer;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

public final class GLSMFramebuffer {

    private GLSMFramebuffer() {}

    /** A short, one-shot watch for a known draw target during foreign rendering. */
    public static final class DrawTargetWatch {
        private int target;

        /** Replacing a watch invalidates the outer observation, including for a nested view of the same FBO. */
        public void begin(int framebuffer) {
            target = framebuffer;
            ctx().drawTargetWatch = ctx().drawFramebuffer == framebuffer ? null : this;
        }

        /** Returns true if neither a draw binding nor a texture transfer could have modified the image. */
        public boolean end() {
            if (ctx().drawTargetWatch != this) return false;
            ctx().drawTargetWatch = null;
            return true;
        }
    }

    private static long firstClearBlockNanos;
    private static boolean firstClearPending;

    /** Arms first-clear timing for the frame that follows. Called after each presentation. */
    static void armFirstClear() {
        firstClearPending = true;
    }

    public static void markRedrawnEachFrame(int framebuffer) {
        framebufferState(ctx(), framebuffer).redrawnEachFrame = true;
    }

    public static boolean tryShowTexture(int texture) {
        rejectExitCapture();
        return !DisplayListManager.isRecording() && RENDER_BACKEND.tryShowTexture(texture);
    }

    static FramebufferState framebufferState(GLContextState glCtx, int framebuffer) {
        if (framebuffer == 0) return glCtx.defaultFramebufferState;
        FramebufferState state = glCtx.framebufferStates.get(framebuffer);
        if (state == null) {
            state = new FramebufferState(GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT0);
            synchronized (glCtx.framebufferStates) {
                final FramebufferState other = glCtx.framebufferStates.get(framebuffer);
                if (other != null) return other;
                glCtx.framebufferStates.put(framebuffer, state);
            }
        }
        return state;
    }

    static void syncBoundFramebufferStates(GLContextState glCtx, boolean draw, boolean read) {
        if (draw) {
            final FramebufferState state = framebufferState(glCtx, glCtx.drawFramebuffer);
            if (state != glCtx.drawBuffer.current()) mod(glCtx.drawBuffer).setCurrent(state);
        }
        if (read) {
            final FramebufferState state = framebufferState(glCtx, glCtx.readFramebuffer);
            if (state != glCtx.readBuffer.current()) mod(glCtx.readBuffer).setCurrent(state);
        }
    }

    static void applyRestoredDrawBuffers(GLContextState glCtx, int[] saved) {
        boolean multiple = false;
        for (int i = 1; i < saved.length; i++) multiple |= saved[i] != GL11.GL_NONE;
        final int framebuffer = glCtx.drawFramebuffer;
        if (!multiple) {
            if (!validDrawBuffer(framebuffer, saved[0])) return;
        } else {
            final IntBuffer scratch = glCtx.drawBuffersScratch;
            scratch.clear();
            scratch.put(saved).flip();
            if (!validDrawBuffers(framebuffer, scratch, 0)) return;
        }
        System.arraycopy(saved, 0, glCtx.drawBuffer.current().drawBuffers, 0, saved.length);
        issueDrawBuffers(glCtx);
    }

    static void applyRestoredReadBuffer(GLContextState glCtx, int saved) {
        if (!validReadBuffer(glCtx.readFramebuffer, saved)) return;
        glCtx.readBuffer.current().readBuffer = saved;
        RENDER_BACKEND.readBuffer(saved);
    }

    private static void issueSingleDrawBuffer(int mode) {
        if (RenderSystem.isGLES()) {
            RENDER_BACKEND.drawBuffers(mode);
        } else {
            RENDER_BACKEND.drawBuffer(mode);
        }
    }

    static void issueDrawBuffers(GLContextState glCtx) {
        final int[] buffers = glCtx.drawBuffer.current().drawBuffers;
        int last = 0;
        for (int i = 1; i < buffers.length; i++) {
            if (buffers[i] != GL11.GL_NONE) last = i;
        }
        if (last == 0) {
            issueSingleDrawBuffer(buffers[0]);
            return;
        }
        final IntBuffer scratch = glCtx.drawBuffersScratch;
        scratch.clear();
        for (int i = 0; i <= last; i++) scratch.put(i, buffers[i]);
        scratch.limit(last + 1);
        RENDER_BACKEND.drawBuffers(scratch);
    }

    private static int drawBufferAt(IntBuffer bufs, int single, int count, int pos, int i) {
        return i >= count ? GL11.GL_NONE : bufs == null ? single : bufs.get(pos + i);
    }

    private static void changeDrawBuffers(GLContextState glCtx, int framebuffer, IntBuffer bufs, int single) {
        if (!isCachingEnabled()) {
            beforeUncapturedStateChange();
            return;
        }
        final FramebufferState state = framebufferState(glCtx, framebuffer);
        final int[] buffers = state.drawBuffers;
        final int count = bufs == null ? 1 : bufs.remaining();
        final int pos = bufs == null ? 0 : bufs.position();
        boolean same = true;
        for (int i = 0; i < buffers.length && same; i++) same = buffers[i] == drawBufferAt(bufs, single, count, pos, i);
        if (same) return;
        glCtx.drawFramebufferGeneration++;
        if (state == glCtx.drawBuffer.current()) {
            beforeUncapturedStateChange();
            glCtx.invalidateModelDrawInputs();
            mod(glCtx.drawBuffer);
        }
        for (int i = 0; i < buffers.length; i++) buffers[i] = drawBufferAt(bufs, single, count, pos, i);
    }

    static boolean validDrawBufferIndex(int buf) {
        if (buf >= 0 && buf < GLStateManager.MAX_DRAW_BUFFERS) return true;
        recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    private static boolean validDrawBufferCount(int count) {
        if (count >= 0 && count <= GLStateManager.MAX_DRAW_BUFFERS) return true;
        recordError(GL11.GL_INVALID_VALUE);
        return false;
    }

    private static final int FRONT_LEFT_BIT = 1;
    private static final int BACK_LEFT_BIT = 1 << 1;
    private static final int FRONT_RIGHT_BIT = 1 << 2;
    private static final int BACK_RIGHT_BIT = 1 << 3;
    private static final int COLOR0_SHIFT = 4;
    private static final int UNSUPPORTED_BIT = 1 << (COLOR0_SHIFT + GLStateManager.MAX_DRAW_BUFFERS);
    private static final int BAD_MASK = -1;
    private static final int COLOR_ATTACHMENT_ENUMS = 32;

    private static boolean defaultSingleBuffered() {
        return DEFAULT_DRAW_BUFFER != GL11.GL_BACK && DEFAULT_DRAW_BUFFER != GL11.GL_BACK_LEFT;
    }

    private static int backToFront(int framebuffer, int buffer) {
        if (framebuffer != 0 || !defaultSingleBuffered()) return buffer;
        return switch (buffer) {
            case GL11.GL_BACK -> GL11.GL_FRONT;
            case GL11.GL_BACK_RIGHT -> GL11.GL_FRONT_RIGHT;
            case GL11.GL_BACK_LEFT -> GL11.GL_FRONT_LEFT;
            default -> buffer;
        };
    }

    private static int supportedBufferMask(int framebuffer) {
        if (framebuffer != 0) return ((1 << GLStateManager.MAX_DRAW_BUFFERS) - 1) << COLOR0_SHIFT;
        return defaultSingleBuffered() ? FRONT_LEFT_BIT : FRONT_LEFT_BIT | BACK_LEFT_BIT;
    }

    private static int drawBufferMask(int framebuffer, int buffer) {
        return switch (backToFront(framebuffer, buffer)) {
            case GL11.GL_NONE -> 0;
            case GL11.GL_FRONT -> FRONT_LEFT_BIT | FRONT_RIGHT_BIT;
            case GL11.GL_BACK -> BACK_LEFT_BIT | BACK_RIGHT_BIT;
            case GL11.GL_RIGHT -> FRONT_RIGHT_BIT | BACK_RIGHT_BIT;
            case GL11.GL_FRONT_RIGHT -> FRONT_RIGHT_BIT;
            case GL11.GL_BACK_RIGHT -> BACK_RIGHT_BIT;
            case GL11.GL_BACK_LEFT -> BACK_LEFT_BIT;
            case GL11.GL_FRONT_AND_BACK -> FRONT_LEFT_BIT | BACK_LEFT_BIT | FRONT_RIGHT_BIT | BACK_RIGHT_BIT;
            case GL11.GL_LEFT -> FRONT_LEFT_BIT | BACK_LEFT_BIT;
            case GL11.GL_FRONT_LEFT -> FRONT_LEFT_BIT;
            case GL11.GL_AUX0, GL11.GL_AUX1, GL11.GL_AUX2, GL11.GL_AUX3 -> UNSUPPORTED_BIT;
            default -> {
                final int attachment = buffer - GL30.GL_COLOR_ATTACHMENT0;
                if (attachment >= 0 && attachment < GLStateManager.MAX_DRAW_BUFFERS) yield 1 << (COLOR0_SHIFT + attachment);
                yield attachment >= 0 && attachment < COLOR_ATTACHMENT_ENUMS ? UNSUPPORTED_BIT : BAD_MASK;
            }
        };
    }

    private static int readBufferBit(int framebuffer, int buffer) {
        return switch (backToFront(framebuffer, buffer)) {
            case GL11.GL_FRONT, GL11.GL_LEFT, GL11.GL_FRONT_LEFT, GL11.GL_FRONT_AND_BACK -> FRONT_LEFT_BIT;
            case GL11.GL_BACK, GL11.GL_BACK_LEFT -> BACK_LEFT_BIT;
            case GL11.GL_RIGHT, GL11.GL_FRONT_RIGHT -> FRONT_RIGHT_BIT;
            case GL11.GL_BACK_RIGHT -> BACK_RIGHT_BIT;
            case GL11.GL_AUX0, GL11.GL_AUX1, GL11.GL_AUX2, GL11.GL_AUX3 -> UNSUPPORTED_BIT;
            default -> {
                final int attachment = buffer - GL30.GL_COLOR_ATTACHMENT0;
                if (attachment >= 0 && attachment < GLStateManager.MAX_DRAW_BUFFERS) yield 1 << (COLOR0_SHIFT + attachment);
                yield attachment >= 0 && attachment < COLOR_ATTACHMENT_ENUMS ? UNSUPPORTED_BIT : 0;
            }
        };
    }

    private static boolean validDrawBuffer(int framebuffer, int buffer) {
        if (buffer == GL11.GL_NONE) return true;
        final int mask = drawBufferMask(framebuffer, buffer);
        if (mask == BAD_MASK) {
            recordError(GL11.GL_INVALID_ENUM);
            return false;
        }
        if ((mask & supportedBufferMask(framebuffer)) == 0) {
            recordError(GL11.GL_INVALID_OPERATION);
            return false;
        }
        return true;
    }

    private static boolean backIsSingleDrawBuffer() {
        return GLStateManager.capabilities == null || GLStateManager.capabilities.OpenGL40;
    }

    private static boolean validDrawBuffers(int framebuffer, IntBuffer bufs, int single) {
        final int count = bufs == null ? 1 : bufs.remaining();
        if (!validDrawBufferCount(count)) return false;
        final int pos = bufs == null ? 0 : bufs.position();
        final boolean gles = RenderSystem.isGLES();
        if (gles && framebuffer == 0) {
            final int first = count == 1 ? (bufs == null ? single : bufs.get(pos)) : GL11.GL_NONE;
            if (count != 1 || (first != GL11.GL_NONE && first != GL11.GL_BACK)) {
                recordError(GL11.GL_INVALID_OPERATION);
                return false;
            }
        }
        final int supported = supportedBufferMask(framebuffer);
        int used = 0;
        for (int i = 0; i < count; i++) {
            final int buffer = bufs == null ? single : bufs.get(pos + i);
            if (!gles && buffer == GL11.GL_BACK && framebuffer == 0 && backIsSingleDrawBuffer()) {
                if (count != 1) {
                    recordError(GL11.GL_INVALID_OPERATION);
                    return false;
                }
            } else if (buffer == GL11.GL_FRONT || buffer == GL11.GL_LEFT || buffer == GL11.GL_RIGHT || buffer == GL11.GL_FRONT_AND_BACK
                || (buffer == GL11.GL_BACK && !gles)) {
                recordError(GL11.GL_INVALID_ENUM);
                return false;
            }
            int mask = drawBufferMask(framebuffer, buffer);
            if (mask == BAD_MASK) {
                recordError(GL11.GL_INVALID_ENUM);
                return false;
            }
            if (buffer == GL11.GL_NONE) continue;
            if (framebuffer != 0 && buffer >= GL30.GL_COLOR_ATTACHMENT0 + GLStateManager.MAX_DRAW_BUFFERS) {
                recordError(GL11.GL_INVALID_OPERATION);
                return false;
            }
            mask &= supported;
            if (mask == 0 || (gles && framebuffer != 0 && buffer != GL30.GL_COLOR_ATTACHMENT0 + i) || (mask & used) != 0) {
                recordError(GL11.GL_INVALID_OPERATION);
                return false;
            }
            used |= mask;
        }
        return true;
    }

    private static boolean validReadBuffer(int framebuffer, int buffer) {
        if (buffer == GL11.GL_NONE) return true;
        final boolean legal = !RenderSystem.isGLES() || buffer == GL11.GL_BACK
            || (buffer >= GL30.GL_COLOR_ATTACHMENT0 && buffer < GL30.GL_COLOR_ATTACHMENT0 + COLOR_ATTACHMENT_ENUMS);
        final int bit = legal ? readBufferBit(framebuffer, buffer) : 0;
        if (bit == 0) {
            recordError(GL11.GL_INVALID_ENUM);
            return false;
        }
        if ((bit & supportedBufferMask(framebuffer)) == 0) {
            recordError(GL11.GL_INVALID_OPERATION);
            return false;
        }
        return true;
    }

    public static void glDrawBuffer(int mode) {
        rejectExitCapture();
        final RecordMode recordMode = DisplayListManager.getRecordMode();
        if (recordMode != RecordMode.NONE) {
            DisplayListManager.recordDrawBuffer(mode);
            if (recordMode == RecordMode.COMPILE) {
                return;
            }
        }
        if (DepthEcho.replaying()) return;
        final GLContextState glCtx = ctx();
        if (!validDrawBuffer(glCtx.drawFramebuffer, mode)) return;
        changeDrawBuffers(glCtx, glCtx.drawFramebuffer, null, mode);
        issueSingleDrawBuffer(mode);
    }

    /** Clear the draw slots of a shader pass, using a single glClear for floating-point and normalized targets. */
    public static void clearColorBuffers(int[] types, float red, float green, float blue, float alpha) {
        GLSMBlend.glClearColor(red, green, blue, alpha);
        if (types == null) {
            glClear(GL11.GL_COLOR_BUFFER_BIT);
            return;
        }
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        ctx().colorTransferGeneration++;
        recordGpuCommand(GpuCommandType.CLEAR, GpuCommandPhase.BEGIN, GL11.GL_COLOR_BUFFER_BIT, 0);
        RENDER_BACKEND.clearColorBuffers(types, red, green, blue, alpha);
        recordGpuCommand(GpuCommandType.CLEAR, GpuCommandPhase.END, GL11.GL_COLOR_BUFFER_BIT, 0);
        gpuCheckpoint(GpuCommandType.CLEAR);
    }

    public static void glClear(int mask) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordClear(mask);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        if ((mask & GL11.GL_DEPTH_BUFFER_BIT) != 0 && DepthEcho.protectsDepth(getDrawFramebuffer())) {
            mask &= ~GL11.GL_DEPTH_BUFFER_BIT;
            if (mask == 0) return;
        }
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        if ((mask & GL11.GL_COLOR_BUFFER_BIT) != 0) ctx().colorTransferGeneration++;
        recordGpuCommand(GpuCommandType.CLEAR, GpuCommandPhase.BEGIN, mask, 0);
        if (firstClearPending && GLStateManager.isMainThread() && getDrawFramebuffer() == 0) {
            firstClearPending = false;
            final long start = System.nanoTime();
            RENDER_BACKEND.clear(mask);
            final long end = System.nanoTime();
            if (end > start) {
                firstClearBlockNanos += end - start;
                RENDER_BACKEND.recordGate(end - start, end);
            }
        } else {
            RENDER_BACKEND.clear(mask);
        }
        recordGpuCommand(GpuCommandType.CLEAR, GpuCommandPhase.END, mask, 0);
        gpuCheckpoint(GpuCommandType.CLEAR);
    }

    public static long takeFirstClearBlockNanos() {
        final long value = firstClearBlockNanos;
        firstClearBlockNanos = 0L;
        return value;
    }

    public static void glReadBuffer(int mode) {
        rejectExitCapture();
        if (DisplayListManager.isRecording()) {
            throw new UnsupportedOperationException("glReadBuffer in display lists not yet implemented - if you see this, please report!");
        }
        final GLContextState glCtx = ctx();
        if (!validReadBuffer(glCtx.readFramebuffer, mode)) return;
        storeReadBuffer(glCtx, glCtx.readFramebuffer, mode);
        RENDER_BACKEND.readBuffer(mode);
    }

    public static void glDrawBuffers(int buffer) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDrawBuffers(1, buffer);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final GLContextState glCtx = ctx();
        if (!validDrawBuffers(glCtx.drawFramebuffer, null, buffer)) return;
        changeDrawBuffers(glCtx, glCtx.drawFramebuffer, null, buffer);
        RENDER_BACKEND.drawBuffers(buffer);
    }

    public static void glDrawBuffers(IntBuffer bufs) {
        rejectExitCapture();
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDrawBuffers(bufs.remaining(), bufs);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final GLContextState glCtx = ctx();
        if (!validDrawBuffers(glCtx.drawFramebuffer, bufs, 0)) return;
        changeDrawBuffers(glCtx, glCtx.drawFramebuffer, bufs, 0);
        RENDER_BACKEND.drawBuffers(bufs);
    }

    public static void glDrawBuffers(int[] bufs) {
        rejectExitCapture();
        final IntBuffer values = IntBuffer.wrap(bufs);
        final RecordMode mode = DisplayListManager.getRecordMode();
        if (mode != RecordMode.NONE) {
            DisplayListManager.recordDrawBuffers(bufs.length, values);
            if (mode == RecordMode.COMPILE) {
                return;
            }
        }
        final GLContextState glCtx = ctx();
        if (!validDrawBuffers(glCtx.drawFramebuffer, values, 0)) return;
        changeDrawBuffers(glCtx, glCtx.drawFramebuffer, values, 0);
        RENDER_BACKEND.drawBuffers(bufs);
    }

    private static void storeReadBuffer(GLContextState glCtx, int framebuffer, int mode) {
        if (!isCachingEnabled()) return;
        final FramebufferState state = framebufferState(glCtx, framebuffer);
        if (state.readBuffer == mode) return;
        if (state == glCtx.readBuffer.current()) mod(glCtx.readBuffer);
        state.readBuffer = mode;
    }

    public static void glNamedFramebufferReadBuffer(int framebuffer, int mode) {
        namedReadBuffer(framebuffer, mode, false);
    }

    public static void glFramebufferReadBufferEXT(int framebuffer, int mode) {
        namedReadBuffer(framebuffer, mode, true);
    }

    private static void namedReadBuffer(int framebuffer, int mode, boolean ext) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (!validNamedFramebuffer(glCtx, framebuffer, ext) || !validReadBuffer(framebuffer, mode)) return;
        storeReadBuffer(glCtx, framebuffer, mode);
        if (ext) RENDER_BACKEND.framebufferReadBufferEXT(framebuffer, mode);
        else RENDER_BACKEND.namedFramebufferReadBuffer(framebuffer, mode);
    }

    public static void glNamedFramebufferDrawBuffer(int framebuffer, int buffer) {
        namedDrawBuffer(framebuffer, buffer, false);
    }

    public static void glFramebufferDrawBufferEXT(int framebuffer, int buffer) {
        namedDrawBuffer(framebuffer, buffer, true);
    }

    private static void namedDrawBuffer(int framebuffer, int buffer, boolean ext) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (!validNamedFramebuffer(glCtx, framebuffer, ext) || !validDrawBuffer(framebuffer, buffer)) return;
        changeDrawBuffers(glCtx, framebuffer, null, buffer);
        if (ext) RENDER_BACKEND.framebufferDrawBufferEXT(framebuffer, buffer);
        else RENDER_BACKEND.namedFramebufferDrawBuffer(framebuffer, buffer);
    }

    public static void glNamedFramebufferDrawBuffers(int framebuffer, int buffer) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (!validNamedFramebuffer(glCtx, framebuffer, false) || !validDrawBuffers(framebuffer, null, buffer)) return;
        changeDrawBuffers(glCtx, framebuffer, null, buffer);
        final IntBuffer scratch = glCtx.drawBuffersScratch;
        scratch.clear();
        scratch.put(buffer).flip();
        RENDER_BACKEND.namedFramebufferDrawBuffers(framebuffer, scratch);
    }

    public static void glNamedFramebufferDrawBuffers(int framebuffer, IntBuffer buffers) {
        namedDrawBuffers(framebuffer, buffers, false);
    }

    public static void glNamedFramebufferDrawBuffers(int framebuffer, int[] buffers) {
        namedDrawBuffers(framebuffer, IntBuffer.wrap(buffers), false);
    }

    public static void nglNamedFramebufferDrawBuffers(int framebuffer, int count, long buffers) {
        namedDrawBuffers(framebuffer, count, buffers, false);
    }

    public static void glFramebufferDrawBuffersEXT(int framebuffer, IntBuffer buffers) {
        namedDrawBuffers(framebuffer, buffers, true);
    }

    public static void glFramebufferDrawBuffersEXT(int framebuffer, int[] buffers) {
        namedDrawBuffers(framebuffer, IntBuffer.wrap(buffers), true);
    }

    public static void nglFramebufferDrawBuffersEXT(int framebuffer, int count, long buffers) {
        namedDrawBuffers(framebuffer, count, buffers, true);
    }

    private static void namedDrawBuffers(int framebuffer, int count, long buffers, boolean ext) {
        rejectExitCapture();
        if (!validDrawBufferCount(count)) return;
        final IntBuffer values = count == 0 ? ctx().drawBuffersScratch.duplicate().clear().limit(0) : MemoryUtilities.memIntBuffer(buffers, count);
        namedDrawBuffers(framebuffer, values, ext);
    }

    private static void namedDrawBuffers(int framebuffer, IntBuffer buffers, boolean ext) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        if (!validNamedFramebuffer(glCtx, framebuffer, ext) || !validDrawBuffers(framebuffer, buffers, 0)) return;
        changeDrawBuffers(glCtx, framebuffer, buffers, 0);
        if (!buffers.isDirect()) {
            final IntBuffer scratch = glCtx.drawBuffersScratch;
            scratch.clear();
            scratch.put(buffers.duplicate()).flip();
            buffers = scratch;
        }
        if (ext) RENDER_BACKEND.framebufferDrawBuffersEXT(framebuffer, buffers);
        else RENDER_BACKEND.namedFramebufferDrawBuffers(framebuffer, buffers);
    }

    private static boolean validNamedFramebuffer(GLContextState glCtx, int framebuffer, boolean ext) {
        if (ext || framebuffer == 0 || glCtx.framebufferStates.containsKey(framebuffer) || RENDER_BACKEND.isFramebuffer(framebuffer)) return true;
        recordError(GL11.GL_INVALID_OPERATION);
        return false;
    }

    public static void glBindFramebuffer(int target, int framebuffer) {
        rejectExitCapture();
        if (target != GL30.GL_FRAMEBUFFER && target != GL30.GL_DRAW_FRAMEBUFFER && target != GL30.GL_READ_FRAMEBUFFER) {
            recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        int capture = ctx().coverageFramebuffer;
        boolean changesCoverage = capture != 0 && (target == GL30.GL_FRAMEBUFFER || target == GL30.GL_DRAW_FRAMEBUFFER)
            && (ctx().drawFramebuffer == capture) != (framebuffer == capture);
        if (changesCoverage) beforeUncapturedStateChange();
        int previousDraw = ctx().drawFramebuffer;
        int previousRead = ctx().readFramebuffer;
        if ((target == GL30.GL_FRAMEBUFFER || target == GL30.GL_DRAW_FRAMEBUFFER) && previousDraw != framebuffer) {
            BatchStateGuard.beforeTextureOrFramebufferAccess();
        }
        if (target == GL30.GL_FRAMEBUFFER) {
            if (ctx().drawFramebuffer == framebuffer && ctx().readFramebuffer == framebuffer) return;
            if (ctx().drawFramebuffer != framebuffer) {
                ctx().invalidateModelDrawInputs();
                ctx().drawFramebufferGeneration++;
            }
            ctx().drawFramebuffer = framebuffer;
            ctx().readFramebuffer = framebuffer;
        } else if (target == GL30.GL_DRAW_FRAMEBUFFER) {
            if (ctx().drawFramebuffer == framebuffer) return;
            ctx().invalidateModelDrawInputs();
            ctx().drawFramebufferGeneration++;
            ctx().drawFramebuffer = framebuffer;
        } else if (target == GL30.GL_READ_FRAMEBUFFER) {
            if (ctx().readFramebuffer == framebuffer) return;
            ctx().readFramebuffer = framebuffer;
        }
        syncBoundFramebufferStates(ctx(), previousDraw != ctx().drawFramebuffer, previousRead != ctx().readFramebuffer);
        final DrawTargetWatch watch = ctx().drawTargetWatch;
        if (watch != null && target != GL30.GL_READ_FRAMEBUFFER && framebuffer == watch.target) {
            ctx().drawTargetWatch = null;
        }
        recordGpuCommand(GpuCommandType.FRAMEBUFFER_BIND, target, framebuffer);
        RENDER_BACKEND.bindFramebuffer(target, framebuffer);
        if (changesCoverage) GLSMBlend.reissueCoverageState();
        if (target == GL30.GL_FRAMEBUFFER || target == GL30.GL_DRAW_FRAMEBUFFER)
            CaptureChanges.integer("framebuffer_draw", previousDraw, framebuffer);
        if (target == GL30.GL_FRAMEBUFFER || target == GL30.GL_READ_FRAMEBUFFER)
            CaptureChanges.integer("framebuffer_read", previousRead, framebuffer);
    }

    public static void glDeleteFramebuffers(int framebuffer) {
        rejectExitCapture();
        if (framebuffer == 0) return;
        if (framebuffer != 0 && ctx().coverageFramebuffer == framebuffer) GLSMBlend.setCoverageFramebuffer(0);
        if (ctx().drawFramebuffer == framebuffer) {
            BatchStateGuard.beforeTextureOrFramebufferAccess();
            ctx().invalidateModelDrawInputs();
            ctx().drawFramebuffer = 0;
            ctx().drawFramebufferGeneration++;
        }
        if (ctx().readFramebuffer == framebuffer) ctx().readFramebuffer = 0;
        ctx().framebufferStates.remove(framebuffer);
        syncBoundFramebufferStates(ctx(), true, true);
        // Slots of a deleted framebuffer no longer keep their textures alive.
        final int[] slots = ctx().framebufferTextures.remove(framebuffer);
        if (slots != null) {
            for (int slot = 0; slot < slots.length; slot++) GLSMTextureLifetime.setFramebufferSlot(slots, slot, 0);
        }
        RENDER_BACKEND.deleteFramebuffers(framebuffer);
        CaptureResources.deleted("framebuffer", framebuffer);
    }

    public static void glDeleteFramebuffers(IntBuffer framebuffers) {
        for (int i = framebuffers.position(); i < framebuffers.limit(); i++) glDeleteFramebuffers(framebuffers.get(i));
    }

    public static void glDeleteFramebuffers(int[] framebuffers) {
        for (int framebuffer : framebuffers) glDeleteFramebuffers(framebuffer);
    }

    public static int glGenFramebuffers() {
        return CaptureResources.created("framebuffer", RENDER_BACKEND.genFramebuffers());
    }

    public static void glGenFramebuffers(IntBuffer framebuffers) {
        requireContext("glGenFramebuffers");
        for (int i = framebuffers.position(); i < framebuffers.limit(); i++) framebuffers.put(i, glGenFramebuffers());
    }

    public static void glGenFramebuffers(int[] framebuffers) {
        requireContext("glGenFramebuffers");
        for (int i = 0; i < framebuffers.length; i++) framebuffers[i] = glGenFramebuffers();
    }

    public static int glCheckFramebufferStatus(int target) {
        rejectExitCapture();
        return RENDER_BACKEND.checkFramebufferStatus(target);
    }

    public static int glGetFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        rejectExitCapture();
        return RENDER_BACKEND.getFramebufferAttachmentParameteri(target, attachment, pname);
    }

    public static void glFramebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTexture2D(target, attachment, textarget, texture, level);
    }

    public static void glFramebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTexture1D(target, attachment, textarget, texture, level);
    }

    public static void glFramebufferTexture3D(int target, int attachment, int textarget, int texture, int level, int zoffset) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTexture3D(target, attachment, textarget, texture, level, zoffset);
    }

    public static void glFramebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTextureLayer(target, attachment, texture, level, layer);
    }

    public static void glNamedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(ctx(), framebuffer, attachment, texture)) return;
        RENDER_BACKEND.namedFramebufferTexture(framebuffer, attachment, texture, level);
    }

    public static void glNamedFramebufferTextureLayer(int framebuffer, int attachment, int texture, int level, int layer) {
        final int previous = swapDrawFramebuffer(framebuffer);
        try {
            glFramebufferTextureLayer(GL30.GL_DRAW_FRAMEBUFFER, attachment, texture, level, layer);
        } finally {
            swapDrawFramebuffer(previous);
        }
    }

    public static void glFramebufferTextureFace(int target, int attachment, int texture, int level, int face) {
        glFramebufferTexture2D(target, attachment, face, texture, level);
    }

    public static void glNamedFramebufferTextureEXT(int framebuffer, int attachment, int texture, int level) {
        final int previous = swapDrawFramebuffer(framebuffer);
        try {
            glFramebufferTexture(GL30.GL_DRAW_FRAMEBUFFER, attachment, texture, level);
        } finally {
            swapDrawFramebuffer(previous);
        }
    }

    public static void glNamedFramebufferTexture1DEXT(int framebuffer, int attachment, int textarget, int texture, int level) {
        final int previous = swapDrawFramebuffer(framebuffer);
        try {
            glFramebufferTexture1D(GL30.GL_DRAW_FRAMEBUFFER, attachment, textarget, texture, level);
        } finally {
            swapDrawFramebuffer(previous);
        }
    }

    public static void glNamedFramebufferTexture2DEXT(int framebuffer, int attachment, int textarget, int texture, int level) {
        final int previous = swapDrawFramebuffer(framebuffer);
        try {
            glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, textarget, texture, level);
        } finally {
            swapDrawFramebuffer(previous);
        }
    }

    public static void glNamedFramebufferTexture3DEXT(int framebuffer, int attachment, int textarget, int texture, int level, int zoffset) {
        final int previous = swapDrawFramebuffer(framebuffer);
        try {
            glFramebufferTexture3D(GL30.GL_DRAW_FRAMEBUFFER, attachment, textarget, texture, level, zoffset);
        } finally {
            swapDrawFramebuffer(previous);
        }
    }

    public static void glNamedFramebufferTextureFaceEXT(int framebuffer, int attachment, int texture, int level, int face) {
        glNamedFramebufferTexture2DEXT(framebuffer, attachment, face, texture, level);
    }

    private static int swapDrawFramebuffer(int framebuffer) {
        final GLContextState glCtx = ctx();
        final int previous = glCtx.drawFramebuffer;
        if (previous != framebuffer) {
            BatchStateGuard.beforeTextureOrFramebufferAccess();
            glCtx.invalidateModelDrawInputs();
        }
        glCtx.drawFramebuffer = framebuffer;
        syncBoundFramebufferStates(glCtx, previous != framebuffer, false);
        RENDER_BACKEND.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        return previous;
    }

    public static void attachTextureForReading(int attachment, int texture) {
        if (!GLSMTextureLifetime.beginAttach(GL30.GL_READ_FRAMEBUFFER, attachment, texture)) return;
        RENDER_BACKEND.framebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, texture, 0);
    }

    public static boolean glIsFramebuffer(int framebuffer) { rejectExitCapture(); return RENDER_BACKEND.isFramebuffer(framebuffer); }

    public static boolean glIsRenderbuffer(int renderbuffer) { rejectExitCapture(); return RENDER_BACKEND.isRenderbuffer(renderbuffer); }

    public static void glBindRenderbuffer(int target, int renderbuffer) { rejectExitCapture(); RENDER_BACKEND.bindRenderbuffer(target, renderbuffer); }

    public static void glDeleteRenderbuffers(int renderbuffer) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        RENDER_BACKEND.deleteRenderbuffers(renderbuffer);
    }

    public static void glRenderbufferStorage(int target, int internalformat, int width, int height) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        RENDER_BACKEND.renderbufferStorage(target, internalformat, width, height);
    }

    public static void glRenderbufferStorageMultisample(int target, int samples, int internalformat, int width, int height) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        RENDER_BACKEND.renderbufferStorageMultisample(target, samples, internalformat, width, height);
    }

    public static void glNamedFramebufferRenderbuffer(int framebuffer, int attachment, int renderbuffertarget, int renderbuffer) {
        final int previous = swapDrawFramebuffer(framebuffer);
        try {
            glFramebufferRenderbuffer(GL30.GL_DRAW_FRAMEBUFFER, attachment, renderbuffertarget, renderbuffer);
        } finally {
            swapDrawFramebuffer(previous);
        }
    }

    public static int glGenRenderbuffers() { return RENDER_BACKEND.genRenderbuffers(); }

    public static void glGenRenderbuffers(IntBuffer renderbuffers) {
        requireContext("glGenRenderbuffers");
        for (int i = renderbuffers.position(); i < renderbuffers.limit(); i++) renderbuffers.put(i, RENDER_BACKEND.genRenderbuffers());
    }

    public static void glGenRenderbuffers(int[] renderbuffers) {
        requireContext("glGenRenderbuffers");
        for (int i = 0; i < renderbuffers.length; i++) renderbuffers[i] = RENDER_BACKEND.genRenderbuffers();
    }

    public static void glFramebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
        rejectExitCapture();
        if (DepthEcho.replaying()) return;
        // A renderbuffer replaces the texture in the slot, so the slot no longer keeps a texture alive.
        GLSMTextureLifetime.beginAttach(target, attachment, 0);
        RENDER_BACKEND.framebufferRenderbuffer(target, attachment, renderbuffertarget, renderbuffer);
    }

    public static boolean framebufferCompletenessIsMeaningful() { return RENDER_BACKEND.framebufferCompletenessIsMeaningful(); }

    public static void glReadPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        type = remapPixelTypeForGLES(format, type);
        suspendPixelPackBuffer();
        try {
            RENDER_BACKEND.readPixels(x, y, width, height, format, type, pixels);
        } finally {
            restorePixelPackBuffer();
        }
    }

    public static void glReadPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        type = remapPixelTypeForGLES(format, type);
        suspendPixelPackBuffer();
        try {
            RENDER_BACKEND.readPixels(x, y, width, height, format, type, pixels);
        } finally {
            restorePixelPackBuffer();
        }
    }

    public static void glReadPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        type = remapPixelTypeForGLES(format, type);
        suspendPixelPackBuffer();
        try {
            RENDER_BACKEND.readPixels(x, y, width, height, format, type, pixels);
        } finally {
            restorePixelPackBuffer();
        }
    }

    public static void glReadPixels(int x, int y, int width, int height, int format, int type, long pixelBufferOffset) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        type = remapPixelTypeForGLES(format, type);
        RENDER_BACKEND.readPixels(x, y, width, height, format, type, pixelBufferOffset);
        GLSMBuffers.wrote(GL21.GL_PIXEL_PACK_BUFFER);
    }

    public static void glFramebufferTexture(int target, int attachment, int texture, int level) {
        rejectExitCapture();
        if (!GLSMTextureLifetime.beginAttach(target, attachment, texture)) return;
        RENDER_BACKEND.framebufferTexture(target, attachment, texture, level);
    }

    public static void glBlitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        rejectExitCapture();
        BatchStateGuard.beforeTextureOrFramebufferAccess();
        if ((mask & GL11.GL_DEPTH_BUFFER_BIT) != 0 && DepthEcho.protectsDepth(getDrawFramebuffer())) {
            mask &= ~GL11.GL_DEPTH_BUFFER_BIT;
            if (mask == 0) return;
        }
        if ((mask & GL11.GL_COLOR_BUFFER_BIT) != 0) ctx().colorTransferGeneration++;
        final boolean cacheTrusted = isGpuDiagnosticCacheTrusted();
        final int diagnosticReadFramebuffer = GpuCommandDiagnostics.trustedValue(cacheTrusted, ctx().readFramebuffer);
        final int diagnosticDrawFramebuffer = GpuCommandDiagnostics.trustedValue(cacheTrusted, ctx().drawFramebuffer);
        recordGpuCommand(
            GpuCommandType.BLIT_FRAMEBUFFER,
            GpuCommandPhase.BEGIN,
            diagnosticReadFramebuffer,
            diagnosticDrawFramebuffer
        );
        RENDER_BACKEND.blitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
        recordGpuCommand(
            GpuCommandType.BLIT_FRAMEBUFFER,
            GpuCommandPhase.END,
            diagnosticReadFramebuffer,
            diagnosticDrawFramebuffer
        );
        gpuCheckpoint(GpuCommandType.BLIT_FRAMEBUFFER);
    }

    public static boolean isFramebufferEnabled() {
            return initConfig != null && initConfig.isFramebufferSupported() && initConfig.isFboEnabled();
        }


    public static int getDrawFramebufferGeneration() {
            return ctx().drawFramebufferGeneration;
        }

    public static DrawBuffersStack getDrawBuffer() {
            return ctx().drawBuffer;
        }

    public static int getDrawFramebuffer() {
            return ctx().drawFramebuffer;
        }

    public static int getReadFramebuffer() {
            return ctx().readFramebuffer;
        }
}
