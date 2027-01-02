package com.dhj.actinium.render;

import com.dhj.actinium.config.ActiniumRuntimeOptions;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.streaming.ExtendedVertexFormats;
import com.gtnewhorizons.angelica.glsm.streaming.LineQuads;
import com.gtnewhorizons.angelica.glsm.streaming.OrphanStreamingBuffer;
import com.gtnewhorizons.angelica.glsm.streaming.PersistentStreamingBuffer;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorEntityIds;
import dhj.embeddedt.embeddium.api.debug.RenderDebugHooksHolder;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.client.renderer.BufferBuilder;
import net.coderbot.iris.vertices.IrisTextVertexSinkImpl.GlyphAttribute;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;
import java.util.Map;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

public final class BufferBuilderStreamingDrawer {
    private static final Logger LOGGER = LogManager.getLogger("BufferBuilderStreamingDrawer");
    private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("actinium.bufferBuilderStreaming", "true"));

    private static final Map<VertexFormat, DrawState> DRAW_STATES = new Object2ObjectOpenHashMap<>();
    private static PersistentStreamingBuffer persistentBuffer;
    private static boolean initialized;

    private static ByteBuffer extScratch;
    private static long extScratchAddress;
    private static int extScratchCapacity;

    private static final int EXTRAS = 1;
    private static final int IDS = 2;

    private BufferBuilderStreamingDrawer() {
    }

    public static boolean isEnabled() {
        return ENABLED && ActiniumRuntimeOptions.allowDirectMemoryAccess();
    }

    public static void draw(BufferBuilder bufferBuilder, String debugSource) {
        final boolean perfDebugEnabled = GLSMPerfDebug.isEnabled();
        final long perfStart = perfDebugEnabled ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.BUFFERBUILDER_STREAM_DRAW) : 0L;
        try {
            if (bufferBuilder.getVertexCount() <= 0) {
                bufferBuilder.reset();
                return;
            }

            VertexFormat format = bufferBuilder.getVertexFormat();
            int vertexCount = bufferBuilder.getVertexCount();
            int drawMode = bufferBuilder.getDrawMode();
            if (perfDebugEnabled) {
                GLSMPerfDebug.countBufferBuilder(debugSource, drawMode, vertexCount);
            }
            drawRaw(bufferBuilder.getByteBuffer(), format, vertexCount, drawMode, debugSource,
                TessellatorEntityIds.runsFor(bufferBuilder, vertexCount));
            TessellatorEntityIds.onReset(bufferBuilder);
            bufferBuilder.reset();
        } finally {
            GLSMPerfDebug.end(GLSMPerfDebug.Stage.BUFFERBUILDER_STREAM_DRAW, perfStart);
        }
    }

    public static void drawRaw(ByteBuffer buffer, VertexFormat format, int vertexCount, int drawMode, String debugSource) {
        drawRaw(buffer, format, vertexCount, drawMode, debugSource, 0);
    }

    private static void drawRaw(ByteBuffer buffer, VertexFormat format, int vertexCount, int drawMode, String debugSource,
                                int idRuns) {
        if (vertexCount <= 0) {
            return;
        }

        BatchStateGuard.beforeDraw();
        init();

        final boolean perfDebugEnabled = GLSMPerfDebug.isEnabled();

        DrawState state = ensureDrawState(format);
        int stride = format.getSize();
        int byteCount = vertexCount * stride;
        ByteBuffer upload = buffer.duplicate();
        upload.position(0);
        upload.limit(byteCount);

        final ImmediateExtendedAttribHandler handler = state.glyph ? null : GLSMHooks.immediateExtendedHandler;
        final boolean extras = handler != null && state.position >= 0 && state.uv >= 0
            && !LineQuads.isLineMode(drawMode) && handler.wantsExtended();
        final boolean ids = handler != null && idRuns > 1 && handler.wantsEntityIds();
        final int layout = (extras ? EXTRAS : 0) | (ids ? IDS : 0);
        if (layout != 0) {
            final int baseSize = stride;
            final int light = extras ? state.light : -1;
            final int extraOffset = baseSize + (light >= 0 ? Integer.BYTES : 0);
            final int idOffset = extraOffset + (extras ? ImmediateExtendedAttribHandler.EXT_STRIDE : 0);
            stride = idOffset + (ids ? ImmediateExtendedAttribHandler.ENTITY_IDS_STRIDE : 0);
            byteCount = Math.multiplyExact(vertexCount, stride);
            ensureExtScratch(byteCount);
            final long source = memAddress0(upload);
            ExtendedVertexFormats.widen(source, extScratchAddress, vertexCount, baseSize, stride, light);
            if (extras) {
                final int prim = ImmediateExtendedAttribHandler.extPrimVerts(drawMode, vertexCount);
                if (prim == 0) {
                    ExtendedVertexFormats.writeNeutral(extScratchAddress + extraOffset, stride, vertexCount);
                } else {
                    handler.buildPacked(source, baseSize, state.position, state.uv, state.normal,
                        vertexCount, prim, extScratchAddress + extraOffset, stride, false);
                }
            }
            if (ids) TessellatorEntityIds.write(extScratchAddress + idOffset, stride, vertexCount, idRuns);
            extScratch.position(0).limit(byteCount);
            upload = extScratch;
        }

        int savedVao = GLStateManager.getBoundVAO();
        int savedVbo = GLStateManager.getBoundVBO();
        int firstVertex = -1;
        boolean restoreArrayBuffer = false;
        boolean logDrawDiagnostics = GLSMDebug.shouldLogDrawDiagnostics();
        boolean checkDrawErrors = RenderDebugHooksHolder.shouldCaptureGlState();
        String formatDescription = logDrawDiagnostics || checkDrawErrors ? format.toString() : null;

        try {
            if (persistentBuffer != null) {
                final long uploadStart = perfDebugEnabled ? GLSMPerfDebug.now() : 0L;
                // Quad conversion indexes the shared EBO from firstVertex / 4, so a QUADS upload must start
                // on a quad boundary. Every other draw mode addresses vertices directly and needs no padding.
                firstVertex = persistentBuffer.upload(upload, stride, drawMode == GL11.GL_QUADS ? 4 : 1);
                if (perfDebugEnabled && firstVertex >= 0) {
                    GLSMPerfDebug.record(GLSMPerfDebug.Stage.BUFFERBUILDER_PERSISTENT_UPLOAD, uploadStart, GLSMPerfDebug.now());
                }
            }

            final DrawPath drawPath = DrawPath.fromFirstVertex(firstVertex);
            if (drawPath == DrawPath.ORPHAN && state.orphanBuffer == null) {
                restoreArrayBuffer = true;
                state.orphanBuffer = new OrphanStreamingBuffer();
            }
            final int vbo = drawPath == DrawPath.PERSISTENT ? persistentBuffer.getBufferId() : state.orphanBuffer.getBufferId();
            final int[] vaos = drawPath == DrawPath.PERSISTENT ? state.persistent : state.orphan;
            if (vaos[layout] == 0) {
                vaos[layout] = layout == 0 ? VanillaVertexBufferRenderer.createStreamingVertexArray(format, vbo)
                    : VanillaVertexBufferRenderer.createExtendedStreamingVertexArray(format, vbo, stride,
                        extras ? state.light : -1, extras, ids);
            }
            final int vao = drawPath.select(state.persistent[layout], state.orphan[layout]);
            // Force the real VAO binding even when the GLStateManager cache already matches.
            // Native code outside this drawer can change the actual binding without updating the cache.
            final long initialVaoBindStart = perfDebugEnabled
                ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.BUFFERBUILDER_INITIAL_VAO_BIND) : 0L;
            try {
                GLSMVertexInput.glBindVertexArray(vao);
            } finally {
                if (perfDebugEnabled) {
                    GLSMPerfDebug.end(GLSMPerfDebug.Stage.BUFFERBUILDER_INITIAL_VAO_BIND, initialVaoBindStart);
                }
            }
            if (drawPath.changesArrayBufferBinding()) {
                restoreArrayBuffer = true;
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
                final long uploadStart = perfDebugEnabled ? GLSMPerfDebug.now() : 0L;
                state.orphanBuffer.upload(upload);
                if (perfDebugEnabled) {
                    GLSMPerfDebug.record(GLSMPerfDebug.Stage.BUFFERBUILDER_ORPHAN_UPLOAD, uploadStart, GLSMPerfDebug.now());
                }
                firstVertex = 0;
            }

            if (logDrawDiagnostics) {
                GLSMDebug.logBufferBuilderUpload(formatDescription, drawMode, state.vertexFlags, stride, vertexCount, byteCount, vao, vbo);
            }

            final long prepareDrawStart = perfDebugEnabled
                ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.BUFFERBUILDER_PREPARE_DRAW) : 0L;
            try {
                GLStateManager.prepareWideLineEmulation(drawMode);
                ShaderManager.getInstance().preDraw(state.vertexFlags);
            } finally {
                if (perfDebugEnabled) {
                    GLSMPerfDebug.end(GLSMPerfDebug.Stage.BUFFERBUILDER_PREPARE_DRAW, prepareDrawStart);
                }
            }
            if (checkDrawErrors) {
                final long checkDrawErrorStart = perfDebugEnabled
                    ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.BUFFERBUILDER_CHECK_DRAW_ERRORS) : 0L;
                try {
                    RenderDebugHooksHolder.checkDrawError("bufferbuilder-stream:after-predraw", debugSource, drawMode, state.vertexFlags, stride, vertexCount, formatDescription, vao, vbo);
                } finally {
                    if (perfDebugEnabled) {
                        GLSMPerfDebug.end(GLSMPerfDebug.Stage.BUFFERBUILDER_CHECK_DRAW_ERRORS, checkDrawErrorStart);
                    }
                }
            }
            final long drawStart = perfDebugEnabled ? GLSMPerfDebug.now() : 0L;
            VanillaVertexBufferRenderer.drawPreparedArrays(drawMode, firstVertex, vertexCount);
            if (perfDebugEnabled) {
                GLSMPerfDebug.record(GLSMPerfDebug.Stage.BUFFERBUILDER_DRAW_CALL, drawStart, GLSMPerfDebug.now());
            }
            if (checkDrawErrors) {
                final long checkDrawErrorStart = perfDebugEnabled
                    ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.BUFFERBUILDER_CHECK_DRAW_ERRORS) : 0L;
                try {
                    RenderDebugHooksHolder.checkDrawError("bufferbuilder-stream:after-draw", debugSource, drawMode, state.vertexFlags, stride, vertexCount, formatDescription, vao, vbo);
                } finally {
                    if (perfDebugEnabled) {
                        GLSMPerfDebug.end(GLSMPerfDebug.Stage.BUFFERBUILDER_CHECK_DRAW_ERRORS, checkDrawErrorStart);
                    }
                }
            }
        } finally {
            final long restoreBindingsStart = perfDebugEnabled
                ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.BUFFERBUILDER_RESTORE_BINDINGS) : 0L;
            try {
                GLSMVertexInput.glBindVertexArray(savedVao);
                if (restoreArrayBuffer) {
                    GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, savedVbo);
                }
            } finally {
                if (perfDebugEnabled) {
                    GLSMPerfDebug.end(GLSMPerfDebug.Stage.BUFFERBUILDER_RESTORE_BINDINGS, restoreBindingsStart);
                }
            }
            if (checkDrawErrors) {
                final long checkDrawErrorStart = perfDebugEnabled
                    ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.BUFFERBUILDER_CHECK_DRAW_ERRORS) : 0L;
                try {
                    RenderDebugHooksHolder.checkDrawError("bufferbuilder-stream:after-restore", debugSource, drawMode, state.vertexFlags, stride, vertexCount, formatDescription, savedVao, savedVbo);
                } finally {
                    if (perfDebugEnabled) {
                        GLSMPerfDebug.end(GLSMPerfDebug.Stage.BUFFERBUILDER_CHECK_DRAW_ERRORS, checkDrawErrorStart);
                    }
                }
            }
        }
    }

    public static void endFrame() {
        if (persistentBuffer != null) {
            persistentBuffer.endFrame();
        }
    }

    public static void destroy() {
        for (DrawState state : DRAW_STATES.values()) {
            for (int vao : state.persistent) if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
            for (int vao : state.orphan) if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
            if (state.orphanBuffer != null) {
                state.orphanBuffer.destroy();
            }
        }
        DRAW_STATES.clear();
        if (extScratch != null) {
            memFree(extScratch);
            extScratch = null;
            extScratchAddress = 0L;
            extScratchCapacity = 0;
        }

        if (persistentBuffer != null) {
            persistentBuffer.destroy();
            persistentBuffer = null;
        }
        initialized = false;
    }

    /**
     * Splash replacements may migrate the GL context. Rebuild each VAO on its next draw and keep the shared VBOs.
     */
    public static void recreateVertexArrays() {
        if (!initialized) {
            return;
        }
        for (DrawState state : DRAW_STATES.values()) {
            invalidateForeignArrays(state.orphan);
            invalidateForeignArrays(state.persistent);
        }
    }

    private static void invalidateForeignArrays(int[] vaos) {
        for (int i = 0; i < vaos.length; i++) {
            if (vaos[i] != 0 && !VanillaVertexBufferRenderer.vaoMatchesCurrentContext(vaos[i])) vaos[i] = 0;
        }
    }

    private static void init() {
        if (initialized) {
            return;
        }
        initialized = true;

        persistentBuffer = PersistentStreamingBuffer.createOrNull(PersistentStreamingBuffer.DEFAULT_CAPACITY,
            GLSMPerfDebug.FenceSource.BUFFER_BUILDER);
        if (persistentBuffer != null) {
            LOGGER.info("Persistent BufferBuilder streaming buffer created ({}MB)", PersistentStreamingBuffer.DEFAULT_CAPACITY / (1024 * 1024));
        }
    }

    private static void ensureExtScratch(int requiredBytes) {
        if (extScratch != null && requiredBytes <= extScratchCapacity) return;

        int newCapacity = Math.max(0x4000, extScratchCapacity);
        while (newCapacity < requiredBytes) {
            newCapacity *= 2;
        }
        if (extScratch != null) memFree(extScratch);
        extScratch = memAlloc(newCapacity);
        extScratchAddress = memAddress0(extScratch);
        extScratchCapacity = newCapacity;
    }

    private static DrawState ensureDrawState(VertexFormat format) {
        DrawState state = DRAW_STATES.get(format);
        if (state != null) {
            return state;
        }

        state = new DrawState();
        state.vertexFlags = VanillaVertexBufferRenderer.vertexFlags(format);
        for (int i = 0; i < format.getElementCount(); i++) {
            final VertexFormatElement element = format.getElement(i);
            if (element instanceof GlyphAttribute) state.glyph = true;
            switch (element.getUsage()) {
                case POSITION -> {
                    if (element.getType() == VertexFormatElement.EnumType.FLOAT && element.getElementCount() >= 3)
                        state.position = format.getOffset(i);
                }
                case NORMAL -> {
                    if (element.getType() == VertexFormatElement.EnumType.BYTE && format.getOffset(i) + 4 <= format.getSize())
                        state.normal = format.getOffset(i);
                }
                case UV -> {
                    if (element.getIndex() == 0 && element.getType() == VertexFormatElement.EnumType.FLOAT
                        && element.getElementCount() >= 2) state.uv = format.getOffset(i);
                    if (element.getIndex() == 1 && element.getType() == VertexFormatElement.EnumType.SHORT
                        && element.getElementCount() == 2) state.light = format.getOffset(i);
                }
                default -> {}
            }
        }

        DRAW_STATES.put(format, state);
        return state;
    }

    private static final class DrawState {
        private boolean glyph;
        private int vertexFlags;
        private int position = -1;
        private int uv = -1;
        private int normal = -1;
        private int light = -1;
        private final int[] orphan = new int[4];
        private final int[] persistent = new int[4];
        private OrphanStreamingBuffer orphanBuffer;
    }

    /** Selects GL objects and binding restoration according to the completed upload path. */
    enum DrawPath {
        PERSISTENT(false),
        ORPHAN(true);

        private final boolean changesArrayBufferBinding;

        DrawPath(boolean changesArrayBufferBinding) {
            this.changesArrayBufferBinding = changesArrayBufferBinding;
        }

        static DrawPath fromFirstVertex(int firstVertex) {
            return firstVertex >= 0 ? PERSISTENT : ORPHAN;
        }

        int select(int persistentObject, int orphanObject) {
            return this == PERSISTENT ? persistentObject : orphanObject;
        }

        boolean changesArrayBufferBinding() {
            return this.changesArrayBufferBinding;
        }
    }
}
