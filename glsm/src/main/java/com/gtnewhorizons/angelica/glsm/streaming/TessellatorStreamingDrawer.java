package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.glsm.QuadConverter;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.hooks.LineDrawHandler;
import com.gtnewhorizons.angelica.glsm.states.Color4;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;

/**
 * Replaces the vanilla Tessellator's FFP client-array draw path with a streaming VBO+VAO approach for GL 3.3 core profile compatibility.
 * <p>
 * Uses a persistent-mapped ring buffer on GL4.4+ hardware (zero-copy uploads with fence sync),
 * falling back to the classic orphan pattern on older hardware or on overflow.
 * Maintains two VAO sets (persistent + orphan) per vertex format (up to 16 combinations).
 */
public class TessellatorStreamingDrawer {

    private static final Logger LOGGER = LogManager.getLogger("TessellatorStreamingDrawer");
    private static final int FORMAT_COUNT = VertexFlags.BITSET_SIZE; // 16
    private static final int INITIAL_REPACK_CAPACITY = 0x10000;
    private static final int RAW_VERTEX_STRIDE_INTS = 8;
    private static final int ITEM_VERTEX_STRIDE_INTS = 7;
    private static final int ITEM_FLAGS = VertexFlags.TEXTURE_BIT | VertexFlags.COLOR_BIT | VertexFlags.NORMAL_BIT;
    private static final VertexFormat[] RAW_FORMATS = {
        DefaultVertexFormat.POSITION,
        DefaultVertexFormat.POSITION_TEXTURE,
        DefaultVertexFormat.POSITION_COLOR,
        DefaultVertexFormat.POSITION_TEXTURE_COLOR,
        DefaultVertexFormat.POSITION_NORMAL,
        DefaultVertexFormat.POSITION_TEXTURE_NORMAL,
        DefaultVertexFormat.POSITION_NORMAL_COLOR,
        DefaultVertexFormat.POSITION_TEXTURE_COLOR_NORMAL,
        DefaultVertexFormat.POSITION_LIGHT,
        DefaultVertexFormat.POSITION_TEXTURE_LIGHT,
        DefaultVertexFormat.POSITION_COLOR_LIGHT,
        DefaultVertexFormat.POSITION_TEXTURE_COLOR_LIGHT,
        DefaultVertexFormat.POSITION_NORMAL_LIGHT,
        DefaultVertexFormat.POSITION_TEXTURE_LIGHT_NORMAL,
        DefaultVertexFormat.POSITION_COLOR_LIGHT_NORMAL,
        DefaultVertexFormat.POSITION_COLOR_TEXTURE_LIGHT_NORMAL
    };
    private static final int[][] RAW_COPY_INDICES = {
        {0, 1, 2},
        {0, 1, 2, 3, 4},
        {0, 1, 2, 5},
        {0, 1, 2, 3, 4, 5},
        {0, 1, 2, 6},
        {0, 1, 2, 3, 4, 6},
        {0, 1, 2, 6, 5},
        {0, 1, 2, 3, 4, 5, 6},
        {0, 1, 2, 7},
        {0, 1, 2, 3, 4, 7},
        {0, 1, 2, 5, 7},
        {0, 1, 2, 3, 4, 5, 7},
        {0, 1, 2, 6, 7},
        {0, 1, 2, 3, 4, 7, 6},
        {0, 1, 2, 5, 7, 6},
        {0, 1, 2, 5, 3, 4, 7, 6}
    };

    private static PersistentStreamingBuffer persistentBuffer;
    private static final OrphanStreamingBuffer[] orphanBuffers = new OrphanStreamingBuffer[FORMAT_COUNT];

    private static ByteBuffer extScratch;
    private static long extScratchAddress;
    private static int extScratchCapacity;


    private static ByteBuffer repackBuffer;
    private static IntBuffer repackIntBuffer;
    private static long repackAddress;
    private static int repackCapacity;

    private static ByteBuffer lineQuadBuffer;
    private static long lineQuadAddress;
    private static int lineQuadCapacity;

    private static boolean initialized = false;

    static {
        // Initial repack buffer: 64KB
        repackCapacity = INITIAL_REPACK_CAPACITY;
        repackBuffer = memAlloc(repackCapacity);
        repackAddress = memAddress0(repackBuffer);
        repackIntBuffer = repackBuffer.order(ByteOrder.nativeOrder()).asIntBuffer();
    }

    private static void init() {
        if (initialized) return;
        initialized = true;

        persistentBuffer = PersistentStreamingBuffer.createOrNull(PersistentStreamingBuffer.DEFAULT_CAPACITY,
            GLSMPerfDebug.FenceSource.TESSELLATOR);
        if (persistentBuffer != null) {
            LOGGER.info("Persistent streaming buffer created ({}MB)", PersistentStreamingBuffer.DEFAULT_CAPACITY / (1024 * 1024));
        }
    }

    /**
     * Draw the vanilla Tessellator's data using streaming VBO+VAO instead of FFP client arrays.
     */
    public static int draw(ITessellatorData tess) {
        if (!tess.isDrawing()) {
            throw new IllegalStateException("Not tesselating!");
        }
        final boolean perfDebugEnabled = GLSMPerfDebug.isEnabled();
        final long perfStart = perfDebugEnabled ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.STREAM_DRAW) : 0L;
        try {
            tess.setDrawing(false);
            final int vertexCount = tess.getVertexCount();
            if (vertexCount == 0) {
                return tess.getRawBufferIndex() * Integer.BYTES;
            }

            final int drawMode = tess.getDrawMode();
            final boolean hasTexture = tess.hasTexture();
            final boolean hasColor = tess.hasColor();
            final boolean hasBrightness = tess.hasBrightness();
            final boolean sourceHasNormals = tess.hasNormals();
            final ImmediateExtendedAttribHandler normalHandler = GLSMHooks.immediateExtendedHandler;
            final boolean faceNormals = !sourceHasNormals && normalHandler != null
                && ImmediateExtendedAttribHandler.extPrimVerts(drawMode, vertexCount) == 4
                && normalHandler.wantsFaceNormals();
            final boolean hasNormals = sourceHasNormals || faceNormals;

            GLStateManager.requireExitVertexDefaults(!hasNormals, !hasTexture, !hasColor, !hasBrightness);
            final int flags = VertexFlags.convertToFlags(hasTexture, hasColor, hasNormals, hasBrightness);
            final VertexFormat base = DefaultVertexFormat.ALL_FORMATS[flags];
            final int idRuns = TessellatorEntityIds.runsFor(tess, vertexCount);
            final boolean canExtend = normalHandler != null && !LineQuads.isLineMode(drawMode);
            final boolean doExt = canExtend && hasTexture && normalHandler.wantsExtended();
            final boolean doIds = canExtend && idRuns > 1 && normalHandler.wantsEntityIds();
            final VertexFormat format = doExt ? ExtendedVertexFormats.of(base) : base;
            final int slot = flags | (doExt ? StreamingVaos.MID_TEX_AND_TANGENT : 0) | (doIds ? StreamingVaos.ENTITY_IDS : 0);
            final int vertexSize = format.getVertexSize() + (doIds ? ImmediateExtendedAttribHandler.ENTITY_IDS_STRIDE : 0);
            ensureRepackCapacity(vertexCount * vertexSize);

            final ByteBuffer item = flags == ITEM_FLAGS && !faceNormals && supportsRawPacking(flags)
                ? tess.borrowItemVertexBuffer() : null;
            final boolean singleQuadFastPath;
            final int packedBytes;
            if (item != null) {
                packedBytes = packItemVertices(repackIntBuffer, item, vertexCount, vertexSize);
                singleQuadFastPath = drawMode == GL11.GL_QUADS && vertexCount == 4 && isPackedItemQuadFastPath(repackIntBuffer, vertexSize / Integer.BYTES);
            } else {
                final int[] rawBuffer = tess.getBorrowedRawBuffer();
                final int rawBufferIndex = tess.getRawBufferIndex();
                if (faceNormals) normalHandler.writeFaceNormals(rawBuffer, vertexCount);
                if (doIds) {
                    writeVertices(format, rawBuffer, vertexCount, repackAddress, vertexSize);
                    packedBytes = vertexSize * vertexCount;
                } else {
                    final int rawPackedBytes = doExt ? -1 : packRawVertices(repackIntBuffer, rawBuffer, rawBufferIndex, flags);
                    packedBytes = rawPackedBytes >= 0 ? rawPackedBytes
                        : (int) (format.writeToBuffer0(repackAddress, rawBuffer, rawBufferIndex) - repackAddress);
                }
                singleQuadFastPath = isSingleQuadFastPath(drawMode, vertexCount, flags, rawBuffer, rawBufferIndex);
            }
            if (doExt) ExtendedVertexFormats.writeExtras(format, repackAddress, vertexCount, drawMode, false, vertexSize);
            if (doIds) TessellatorEntityIds.write(repackAddress + format.getVertexSize(), vertexSize, vertexCount, idRuns);
            repackBuffer.position(0);
            repackBuffer.limit(packedBytes);

            final GLContextState swappedCtx = idRuns >= 1 && !doIds ? GLStateManager.ctx() : null;
            final long restoreIds = swappedCtx != null ? swapEntityIds(swappedCtx, TessellatorEntityIds.firstRunIds()) : 0L;
            try {
                uploadAndDraw(repackBuffer, slot, format, vertexSize, drawMode, vertexCount, singleQuadFastPath);
            } finally {
                if (swappedCtx != null) swapEntityIds(swappedCtx, restoreIds);
            }
            if (perfDebugEnabled) {
                GLSMPerfDebug.count(GLSMPerfDebug.Source.STREAM_TESSELLATOR);
            }

            if (tess.getRawBufferSize() > 0x20000 && tess.getRawBufferIndex() < (tess.getRawBufferSize() << 3)) {
                tess.setRawBufferSize(0x10000);
                tess.setRawBuffer(new int[tess.getRawBufferSize()]);
            }

            return tess.getRawBufferIndex() * Integer.BYTES;
        } finally {
            try {
                TessellatorEntityIds.onReset(tess);
                tess.angelica$reset();
            } finally {
                if (perfDebugEnabled) {
                    GLSMPerfDebug.end(GLSMPerfDebug.Stage.STREAM_DRAW, perfStart);
                }
            }
        }
    }

    /**
     * Materialises the attributes the caller never supplied, so every vertex in the packed buffer
     * carries the full streaming layout.
     *
     * <p>Batched entity and TESR draws read {@link ITessellatorData#getRawBuffer()} directly and
     * merge vertices into shared buffers, so a missing colour, lightmap, normal or texture
     * coordinate has to be filled from the current GL state before the buffer is queued rather
     * than at draw time.</p>
     */
    public static void fillMissingAttributes(ITessellatorData tess) {
        fillMissingAttributes(tess, tess.getRawBuffer());
    }

    /** Fills the same temporary view the caller will synchronously copy into its draw storage. */
    public static void fillMissingAttributes(ITessellatorData tess, int[] rawBuffer) {
        final int vertexCount = tess.getVertexCount();
        if (rawBuffer == null || rawBuffer.length < vertexCount * ModelQuadUtil.VERTEX_SIZE) {
            throw new IllegalStateException("Packed vertex buffer does not hold " + vertexCount
                + " vertices in the shared " + ModelQuadUtil.VERTEX_SIZE + "-int layout");
        }

        final boolean fillTexture = !tess.hasTexture();
        final boolean fillColor = !tess.hasColor();
        final boolean fillBrightness = !tess.hasBrightness();
        final boolean missingNormal = !tess.hasNormals();
        final int defaultColor;
        if (fillColor) {
            final Color4 c = GLSMCurrentAttribs.getColor();
            defaultColor = ((int) (Color4.clamp01(c.getAlpha()) * 255) << 24) | ((int) (Color4.clamp01(c.getBlue()) * 255) << 16)
                | ((int) (Color4.clamp01(c.getGreen()) * 255) << 8) | (int) (Color4.clamp01(c.getRed()) * 255);
        } else {
            defaultColor = 0;
        }

        final int defaultBrightness = fillBrightness ? GLSMConfig.packedLastBrightness() : 0;

        final ImmediateExtendedAttribHandler normalHandler = GLSMHooks.immediateExtendedHandler;
        final boolean faceNormals = missingNormal && normalHandler != null
            && ImmediateExtendedAttribHandler.extPrimVerts(tess.getDrawMode(), vertexCount) == 4 && normalHandler.wantsFaceNormals();
        final boolean fillNormal = missingNormal && !faceNormals;
        GLStateManager.requireExitVertexDefaults(fillNormal, fillTexture, fillColor, fillBrightness);

        final int defaultNormal;
        if (fillNormal) {
            final Vector3f n = ShaderManager.getCurrentNormal();
            defaultNormal = (packNormalComponent(n.z) << 16) | ((packNormalComponent(n.y) & 0xFF) << 8) | (packNormalComponent(n.x) & 0xFF);
        } else {
            defaultNormal = 0;
        }

        final int defaultTexU, defaultTexV;
        if (fillTexture) {
            final Vector4f tc = ShaderManager.getCurrentTexCoord();
            defaultTexU = Float.floatToRawIntBits(tc.x);
            defaultTexV = Float.floatToRawIntBits(tc.y);
        } else {
            defaultTexU = 0;
            defaultTexV = 0;
        }

        if (fillTexture || fillColor || fillNormal || fillBrightness) {
            for (int i = 0; i < vertexCount; i++) {
                final int base = i * ModelQuadUtil.VERTEX_SIZE;
                if (fillTexture) {
                    rawBuffer[base | ModelQuadUtil.TEX_X_INDEX] = defaultTexU;
                    rawBuffer[base | ModelQuadUtil.TEX_Y_INDEX] = defaultTexV;
                }
                if (fillColor) {
                    rawBuffer[base | ModelQuadUtil.COLOR_INDEX] = defaultColor;
                }
                if (fillNormal) {
                    rawBuffer[base | ModelQuadUtil.NORMAL_INDEX] = defaultNormal;
                }
                if (fillBrightness) {
                    rawBuffer[base | ModelQuadUtil.LIGHT_INDEX] = defaultBrightness;
                }
            }
        }
        if (faceNormals) {
            normalHandler.writeFaceNormals(rawBuffer, vertexCount);
        }
    }

    private static int packNormalComponent(float value) {
        final float clamped = Math.max(-1.0f, Math.min(1.0f, value));
        return (int) (clamped * 127);
    }

    /**
     * Draw DirectTessellator data via streaming VBO+VAO. Used for live immediate mode emulation.
     */
    public static void drawDirect(DirectTessellator dt) {
        final boolean perfDebugEnabled = GLSMPerfDebug.isEnabled();
        final long perfStart = perfDebugEnabled ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.STREAM_DRAW_DIRECT) : 0L;
        try {
            final VertexFormat format = dt.getVertexFormat();
            if (format == null) {
                return;
            }

            final int vertexCount = dt.getVertexCount();
            if (vertexCount == 0) {
                return;
            }

            final int drawMode = dt.getDrawMode();
            final int flags = format.getVertexFlags();
            final ByteBuffer buffer = dt.getWriteBuffer();
            final int vertexSize = format.getVertexSize();

            if (!tryExtended(buffer, flags, format, drawMode, vertexCount)) {
                uploadAndDraw(buffer, flags, format, vertexSize, drawMode, vertexCount, false);
            }
            if (perfDebugEnabled) {
                GLSMPerfDebug.count(GLSMPerfDebug.Source.DIRECT_EXTERNAL);
            }
        } finally {
            GLSMPerfDebug.end(GLSMPerfDebug.Stage.STREAM_DRAW_DIRECT, perfStart);
        }
    }

    /**
     * Upload pre-packed vertex data and draw. Public API for external batch systems.
     * @param packedData  buffer positioned at 0 with limit set to total bytes
     * @param drawMode    GL draw mode (GL_QUADS, GL_TRIANGLES, etc.)
     * @param flags       vertex format flags (from VertexFlags)
     * @param vertexCount number of vertices
     */
    public static void drawPacked(ByteBuffer packedData, int drawMode, int flags, int vertexCount) {
        final VertexFormat format = DefaultVertexFormat.ALL_FORMATS[flags];
        final int vertexSize = format.getVertexSize();
        if (!tryExtended(packedData, flags, format, drawMode, vertexCount)) {
            uploadAndDraw(packedData, flags, format, vertexSize, drawMode, vertexCount, false);
        }
    }

    private static String cachedDebugInfo = "Stream: not initialized";
    private static long lastDebugUpdateNanos;
    private static final long DEBUG_UPDATE_INTERVAL_NS = 500_000_000L; // 500ms

    public static String getDebugInfo() {
        if (!initialized) return "Stream: not initialized";

        final long now = System.nanoTime();
        if (now - lastDebugUpdateNanos < DEBUG_UPDATE_INTERVAL_NS) {
            return cachedDebugInfo;
        }
        lastDebugUpdateNanos = now;

        int orphanCount = 0;
        int orphanBytes = 0;
        for (int i = 0; i < FORMAT_COUNT; i++) {
            if (orphanBuffers[i] != null) {
                orphanCount++;
                orphanBytes += orphanBuffers[i].getCapacity();
            }
        }

        if (persistentBuffer != null) {
            cachedDebugInfo = String.format("Stream: Persistent %s (%s free) + %d orphan (%s)",
                formatBytes(persistentBuffer.getCapacity()), formatBytes(persistentBuffer.getRemaining()),
                orphanCount, formatBytes(orphanBytes));
        } else {
            cachedDebugInfo = String.format("Stream: Orphan (%d bufs, %s)", orphanCount, formatBytes(orphanBytes));
        }
        return cachedDebugInfo;
    }

    private static String formatBytes(int bytes) {
        if (bytes >= 1024 * 1024) return String.format("%5.1fMB", bytes / (1024.0 * 1024.0));
        if (bytes >= 1024) return String.format("%5.1fKB", bytes / 1024.0);
        return String.format("%5dB", bytes);
    }

    public static void endFrame() {
        if (persistentBuffer != null) {
            persistentBuffer.endFrame();
        }
    }

    /**
     * Upload packed vertex data to a streaming buffer and issue the draw call.
     * Tries the persistent ring buffer first, falls back to orphan buffer on overflow.
     */
    private static void uploadAndDraw(
        ByteBuffer packed,
        int slot,
        VertexFormat format,
        int vertexSize,
        int drawMode,
        int vertexCount,
        boolean singleQuadFastPath
    ) {
        final boolean perfDebugEnabled = GLSMPerfDebug.isEnabled();
        final long perfStart = perfDebugEnabled ? GLSMPerfDebug.begin(GLSMPerfDebug.Stage.STREAM_UPLOAD_AND_DRAW) : 0L;
        try {
            if (LineQuads.isLineMode(drawMode) && drawLinesAsQuads(packed, format, drawMode, vertexCount)) {
                return;
            }
            final boolean perfSampled = perfStart != 0L;
            final StreamingVaos vaos = GLStateManager.getStreamingVaos();
            final boolean lineQuads = LineQuads.isQuadFormat(format);
            final int[] persistentVAOs = lineQuads ? vaos.lineQuadPersistentVAOs : vaos.persistentVAOs;
            final int[] orphanVAOs = lineQuads ? vaos.lineQuadOrphanVAOs : vaos.orphanVAOs;
            final int flags = format.getVertexFlags();
            ensureVAO(persistentVAOs, orphanVAOs, slot, format);

            int firstVertex = -1;

            if (persistentBuffer != null) {
                final long uploadStart = perfSampled ? GLSMPerfDebug.now() : 0L;
                final int alignment = drawMode == GL11.GL_QUADS ? 4 : lineQuads ? LineQuads.VERTICES_PER_SEGMENT : 1;
                firstVertex = persistentBuffer.upload(packed, vertexSize, alignment);
                if (perfSampled) {
                    GLSMPerfDebug.record(GLSMPerfDebug.Stage.STREAM_PERSISTENT_UPLOAD, uploadStart, GLSMPerfDebug.now());
                }
            }

            final boolean persistentPath = firstVertex >= 0;
            final int vao;
            final int bufferId;
            if (persistentPath) {
                vao = persistentVAOs[slot];
                bufferId = persistentBuffer.getBufferId();
                GLSMVertexInput.glBindVertexArray(vao);
            } else {
                vao = orphanVAOs[slot];
                bufferId = orphanBuffers[flags].getBufferId();
                GLSMVertexInput.glBindVertexArray(vao);
                final long uploadStart = perfSampled ? GLSMPerfDebug.now() : 0L;
                orphanBuffers[flags].upload(packed);
                if (perfSampled) {
                    GLSMPerfDebug.record(GLSMPerfDebug.Stage.STREAM_ORPHAN_UPLOAD, uploadStart, GLSMPerfDebug.now());
                }
                firstVertex = 0;
            }

            if (GLSMDebug.isEnabled()) {
                GLSMDebug.logStreamingDraw(
                    drawMode,
                    flags,
                    vertexSize,
                    vertexCount,
                    vertexCount * vertexSize,
                    firstVertex,
                    persistentPath,
                    vao,
                    bufferId,
                packed);
            }
            GLStateManager.prepareWideLineEmulation(drawMode);
            if (GLSMDebug.isEnabled()) {
                final int activeProgram = GLStateManager.getActiveProgram();
                if (activeProgram != 0) {
                    GLSMDebug.logDrawOnActiveProgram("stream", drawMode, flags, vertexCount, activeProgram);
                }
            }
            final long preDrawStart = perfSampled ? GLSMPerfDebug.now() : 0L;
            ShaderManager.getInstance().preDraw(flags);
            if (perfSampled) {
                GLSMPerfDebug.record(GLSMPerfDebug.Stage.STREAM_SHADER_PREDRAW, preDrawStart, GLSMPerfDebug.now());
            }
            final long drawStart = perfSampled ? GLSMPerfDebug.now() : 0L;
            drawWithQuadConversion(drawMode, firstVertex, vertexCount, singleQuadFastPath);
            if (perfSampled) {
                GLSMPerfDebug.record(GLSMPerfDebug.Stage.STREAM_DRAW_CALL, drawStart, GLSMPerfDebug.now());
            }
            GLSMVertexInput.glBindVertexArray(0);
            ShaderManager.getInstance().clearClientVertexFlags();
        } finally {
            GLSMPerfDebug.end(GLSMPerfDebug.Stage.STREAM_UPLOAD_AND_DRAW, perfStart);
        }
    }

    /**
     * Expands a line draw into quads and streams them. The FFP path needs the line-quad vertex key, so the draw
     * runs with {@code lineQuadsActive} set; a host line program takes the direction-only layout instead.
     */
    private static boolean drawLinesAsQuads(ByteBuffer packed, VertexFormat format, int drawMode, int vertexCount) {
        final int segments = LineQuads.segmentCount(drawMode, vertexCount);
        if (segments == 0) {
            return false;
        }
        final LineDrawHandler handler = GLSMHooks.lineDrawHandler;
        if (handler != null && handler.bindLineProgram()) {
            try {
                drawLineQuads(packed, format, drawMode, vertexCount, segments, false);
            } finally {
                handler.restoreProgram();
            }
            return true;
        }
        if (GLSMDraws.ffpWidensLineQuads()) {
            final GLContextState glCtx = GLStateManager.ctx();
            glCtx.lineQuadsActive = true;
            try {
                drawLineQuads(packed, format, drawMode, vertexCount, segments, true);
            } finally {
                glCtx.lineQuadsActive = false;
            }
            return true;
        }
        return false;
    }

    /** Streams direction quads while the caller holds the pack's line program. */
    public static void drawPackLineQuads(DirectTessellator lines) {
        drawPackLineQuads(lines.getWriteBuffer(), lines.getVertexFormat(), lines.getDrawMode(), lines.getVertexCount());
    }

    public static void drawPackLineQuads(ByteBuffer packed, VertexFormat format, int mode, int count) {
        final int segments = LineQuads.segmentCount(mode, count);
        if (segments > 0) {
            drawLineQuads(packed, format, mode, count, segments, false);
        }
    }

    private static void drawLineQuads(ByteBuffer packed, VertexFormat format, int drawMode, int vertexCount, int segments, boolean otherEnd) {
        final VertexFormat quadFormat = LineQuads.quadFormat(format);
        final int quadVertices = segments * LineQuads.VERTICES_PER_SEGMENT;
        final int quadBytes = quadVertices * quadFormat.getVertexSize();
        ensureLineQuadCapacity(quadBytes);
        final long src = memAddress0(packed) + packed.position();
        if (otherEnd) {
            LineQuads.expandWithOtherEnd(src, format, drawMode, vertexCount, lineQuadAddress);
        } else {
            LineQuads.expandWithDirection(src, format, drawMode, vertexCount, lineQuadAddress);
        }
        lineQuadBuffer.position(0);
        lineQuadBuffer.limit(quadBytes);
        final boolean culled = LineQuads.disableCulling();
        try {
            uploadAndDraw(lineQuadBuffer, quadFormat.getVertexFlags(), quadFormat, quadFormat.getVertexSize(), GL11.GL_TRIANGLES, quadVertices, false);
        } finally {
            LineQuads.restoreCulling(culled);
        }
        if (lineQuadCapacity > 0x20000 && quadBytes < (lineQuadCapacity >> 3)) {
            memFree(lineQuadBuffer);
            lineQuadBuffer = null;
            lineQuadCapacity = 0;
        }
    }

    private static void ensureLineQuadCapacity(int requiredBytes) {
        if (lineQuadBuffer != null && requiredBytes <= lineQuadCapacity) return;

        int newCapacity = Math.max(0x4000, lineQuadCapacity);
        while (newCapacity < requiredBytes) {
            newCapacity *= 2;
        }
        if (lineQuadBuffer != null) memFree(lineQuadBuffer);
        lineQuadBuffer = memAlloc(newCapacity);
        lineQuadAddress = memAddress0(lineQuadBuffer);
        lineQuadCapacity = newCapacity;
    }

    private static boolean tryExtended(ByteBuffer packed, int flags, VertexFormat format, int drawMode, int vertexCount) {
        final ImmediateExtendedAttribHandler handler = GLSMHooks.immediateExtendedHandler;
        if (handler == null || !handler.wantsExtended() || !format.hasTexture()
            || LineQuads.isLineMode(drawMode) || LineQuads.isQuadFormat(format)) return false;

        final VertexFormat extended = ExtendedVertexFormats.of(format);
        final int stride = extended.getVertexSize();
        final int bytes = vertexCount * stride;
        ensureExtScratch(bytes);
        ExtendedVertexFormats.widen(format, memAddress0(packed) + packed.position(), extScratchAddress, vertexCount);
        ExtendedVertexFormats.writeExtras(extended, extScratchAddress, vertexCount, drawMode, false);
        extScratch.position(0).limit(bytes);
        uploadAndDraw(extScratch, flags | StreamingVaos.MID_TEX_AND_TANGENT, extended, stride, drawMode, vertexCount, false);
        shrinkExtScratchIfOversized(bytes);
        return true;
    }

    private static void writeVertices(VertexFormat format, int[] raw, int count, long dst, int stride) {
        final var elements = format.getElements();
        for (int i = 0; i < count; i++) {
            long pointer = dst + (long) i * stride;
            for (int j = 0; j < elements.size(); j++) {
                pointer += elements.get(j).getWriter().writeAttribute(pointer, raw, i * RAW_VERTEX_STRIDE_INTS);
            }
        }
    }

    /**
     * Swaps the recorded ids of a draw whose vertices carry several runs, and returns the previous value so the
     * caller can restore it after the draw.
     */
    private static long swapEntityIds(GLContextState glCtx, long ids) {
        final long previous = glCtx.entityIds;
        if (previous != ids) {
            glCtx.entityIds = ids;
            glCtx.dirtyEntityIdsAttrib = true;
        }
        return previous;
    }

    private static void setupBufferState(VertexFormat format, int slot) {
        if ((slot & StreamingVaos.ENTITY_IDS) == 0) {
            format.setupBufferState(0L);
            return;
        }
        final int stride = format.getVertexSize() + ImmediateExtendedAttribHandler.ENTITY_IDS_STRIDE;
        long offset = 0;
        for (VertexFormatElement element : format.getElements()) {
            element.setupBufferState(offset, stride);
            offset += element.getByteSize();
        }
        ImmediateExtendedAttribHandler.setupEntityIdsPointer(offset, stride);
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

    private static void shrinkExtScratchIfOversized(int lastRequiredBytes) {
        if (extScratchCapacity > 0x20000 && lastRequiredBytes < (extScratchCapacity >> 3)) {
            memFree(extScratch);
            extScratchCapacity = 0x4000;
            extScratch = memAlloc(extScratchCapacity);
            extScratchAddress = memAddress0(extScratch);
        }
    }

    private static void drawWithQuadConversion(int drawMode, int firstVertex, int vertexCount, boolean singleQuadFastPath) {
        GLSMDraws.countDraws(1);
        FfpExtendedAttribs.beginInternalDraw();
        try {
            GLSMDraws.drawPreparedArrays(drawMode, firstVertex, vertexCount, singleQuadFastPath);
        } finally {
            FfpExtendedAttribs.endInternalDraw();
        }
    }

    /**
     * Ensure the repack buffer is large enough for the given byte count.
     * Public for use by external batch systems that need to pack data before calling {@link #drawPacked}.
     */
    public static void ensureRepackCapacity(int requiredBytes) {
        if (repackBuffer != null && requiredBytes <= repackCapacity) return;

        int newCapacity = nextRepackCapacity(repackCapacity, requiredBytes);

        if (repackBuffer != null) {
            memFree(repackBuffer);
        }
        repackBuffer = memAlloc(newCapacity);
        repackAddress = memAddress0(repackBuffer);
        repackIntBuffer = repackBuffer.order(ByteOrder.nativeOrder()).asIntBuffer();
        repackCapacity = newCapacity;
    }

    static int packItemVertices(IntBuffer destination, ByteBuffer source, int vertexCount) {
        return packItemVertices(destination, source, vertexCount, ITEM_VERTEX_STRIDE_INTS * Integer.BYTES);
    }

    private static int packItemVertices(IntBuffer destination, ByteBuffer source, int vertexCount, int vertexSize) {
        final int stride = ITEM_VERTEX_STRIDE_INTS * Integer.BYTES;
        destination.clear();
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            final int at = vertex * stride;
            final int normal = Byte.toUnsignedInt(source.get(at + 24))
                | Byte.toUnsignedInt(source.get(at + 25)) << 8
                | Byte.toUnsignedInt(source.get(at + 26)) << 16;
            destination.put(source.getInt(at))
                .put(source.getInt(at + 4))
                .put(source.getInt(at + 8))
                .put(source.getInt(at + 16))
                .put(source.getInt(at + 20))
                .put(source.getInt(at + 12))
                .put(normal);
            if (vertexSize != stride) destination.position((vertex + 1) * (vertexSize / Integer.BYTES));
        }
        return destination.position() * Integer.BYTES;
    }

    static int packRawVertices(IntBuffer destination, int[] rawBuffer, int rawBufferIndex, int flags) {
        if (!supportsRawPacking(flags)) {
            return -1;
        }

        destination.clear();
        if (flags == ITEM_FLAGS) {
            for (int index = 0; index < rawBufferIndex; index += RAW_VERTEX_STRIDE_INTS) {
                destination.put(rawBuffer[index])
                    .put(rawBuffer[index + 1])
                    .put(rawBuffer[index + 2])
                    .put(rawBuffer[index + 3])
                    .put(rawBuffer[index + 4])
                    .put(rawBuffer[index + 5])
                    .put(rawBuffer[index + 6]);
            }
        } else if (flags == VertexFlags.COLOR_BIT) {
            for (int index = 0; index < rawBufferIndex; index += RAW_VERTEX_STRIDE_INTS) {
                destination.put(rawBuffer, index, 3);
                destination.put(rawBuffer[index + 5]);
            }
        } else if ((flags & ~(VertexFlags.TEXTURE_BIT | VertexFlags.COLOR_BIT)) == 0) {
            final int copiedInts = flags == (VertexFlags.TEXTURE_BIT | VertexFlags.COLOR_BIT) ? 6
                : flags == VertexFlags.TEXTURE_BIT ? 5 : 3;
            for (int index = 0; index < rawBufferIndex; index += RAW_VERTEX_STRIDE_INTS) {
                destination.put(rawBuffer, index, copiedInts);
            }
        } else {
            final int[] copyIndices = RAW_COPY_INDICES[flags];
            for (int index = 0; index < rawBufferIndex; index += RAW_VERTEX_STRIDE_INTS) {
                for (int copyIndex : copyIndices) {
                    destination.put(rawBuffer[index + copyIndex]);
                }
            }
        }
        return destination.position() * Integer.BYTES;
    }

    static boolean supportsRawPacking(int flags) {
        return flags >= 0 && flags < RAW_FORMATS.length && DefaultVertexFormat.ALL_FORMATS[flags] == RAW_FORMATS[flags];
    }

    /**
     * A single rectangular quad can use a non-indexed fan and avoid the shared quad EBO.
     * Flat-sensitive attributes must be constant so the provoking vertex remains equivalent.
     */
    static boolean isSingleQuadFastPath(int drawMode, int vertexCount, int flags, int[] rawBuffer, int rawBufferIndex) {
        if (drawMode != GL11.GL_QUADS || vertexCount != 4 || rawBufferIndex != RAW_VERTEX_STRIDE_INTS * 4) {
            return false;
        }
        if (!isParallelogram(rawBuffer, 0)) {
            return false;
        }
        if ((flags & VertexFlags.TEXTURE_BIT) != 0 && !isParallelogram(rawBuffer, 3)) {
            return false;
        }
        if ((flags & VertexFlags.COLOR_BIT) != 0 && !hasConstantAttribute(rawBuffer, 5)) {
            return false;
        }
        if ((flags & VertexFlags.NORMAL_BIT) != 0 && !hasConstantAttribute(rawBuffer, 6)) {
            return false;
        }
        return (flags & VertexFlags.BRIGHTNESS_BIT) == 0 || hasConstantAttribute(rawBuffer, 7);
    }

    static boolean isPackedItemQuadFastPath(IntBuffer packed) {
        return isPackedItemQuadFastPath(packed, ITEM_VERTEX_STRIDE_INTS);
    }

    private static boolean isPackedItemQuadFastPath(IntBuffer packed, int stride) {
        for (int component = 0; component < 5; component++) {
            if (!oppositeCornersMatch(packed.get(component), packed.get(stride + component),
                packed.get(stride * 2 + component), packed.get(stride * 3 + component))) return false;
        }
        for (int attribute = 5; attribute < ITEM_VERTEX_STRIDE_INTS; attribute++) {
            final int first = packed.get(attribute);
            if (packed.get(stride + attribute) != first || packed.get(stride * 2 + attribute) != first
                || packed.get(stride * 3 + attribute) != first) return false;
        }
        return true;
    }

    private static boolean hasConstantAttribute(int[] rawBuffer, int attributeOffset) {
        final int first = rawBuffer[attributeOffset];
        return rawBuffer[RAW_VERTEX_STRIDE_INTS + attributeOffset] == first
            && rawBuffer[RAW_VERTEX_STRIDE_INTS * 2 + attributeOffset] == first
            && rawBuffer[RAW_VERTEX_STRIDE_INTS * 3 + attributeOffset] == first;
    }

    private static boolean isParallelogram(int[] rawBuffer, int attributeOffset) {
        for (int component = 0; component < (attributeOffset == 0 ? 3 : 2); component++) {
            final int offset = attributeOffset + component;
            if (!oppositeCornersMatch(rawBuffer[offset], rawBuffer[RAW_VERTEX_STRIDE_INTS + offset],
                rawBuffer[RAW_VERTEX_STRIDE_INTS * 2 + offset], rawBuffer[RAW_VERTEX_STRIDE_INTS * 3 + offset])) return false;
        }
        return true;
    }

    private static boolean oppositeCornersMatch(int first, int second, int third, int fourth) {
        return Float.intBitsToFloat(first) + Float.intBitsToFloat(third)
            == Float.intBitsToFloat(second) + Float.intBitsToFloat(fourth);
    }

    /** Calculates the next power-of-two repack capacity, including after a full drawer destroy. */
    static int nextRepackCapacity(int currentCapacity, int requiredBytes) {
        if (requiredBytes <= currentCapacity) return currentCapacity;

        int newCapacity = Math.max(INITIAL_REPACK_CAPACITY, currentCapacity);
        while (newCapacity < requiredBytes) {
            newCapacity *= 2;
        }
        return newCapacity;
    }

    /** Get the repack buffer's native address. Valid until next {@link #ensureRepackCapacity} call. */
    public static long getRepackAddress() {
        return repackAddress;
    }

    /** Get the repack ByteBuffer. Caller must set position/limit before passing to {@link #drawPacked}. */
    public static ByteBuffer getRepackBuffer() {
        return repackBuffer;
    }

    private static void ensureVAO(int[] persistentVAOs, int[] orphanVAOs, int slot, VertexFormat format) {
        final int flags = format.getVertexFlags();
        init();
        if (orphanBuffers[flags] == null) orphanBuffers[flags] = new OrphanStreamingBuffer();

        if (orphanVAOs[slot] == 0) {
            orphanVAOs[slot] = GLSMVertexInput.glGenVertexArrays();
            GLSMVertexInput.glBindVertexArray(orphanVAOs[slot]);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, orphanBuffers[flags].getBufferId());
            setupBufferState(format, slot);
            QuadConverter.attachSharedEboToCurrentVao();
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMVertexInput.glBindVertexArray(0);
        }

        if (persistentBuffer != null && persistentVAOs[slot] == 0) {
            persistentVAOs[slot] = GLSMVertexInput.glGenVertexArrays();
            GLSMVertexInput.glBindVertexArray(persistentVAOs[slot]);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, persistentBuffer.getBufferId());
            setupBufferState(format, slot);
            QuadConverter.attachSharedEboToCurrentVao();
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMVertexInput.glBindVertexArray(0);
        }
    }

    private static void deleteVaos(int[] vaos) {
        for (int i = 0; i < vaos.length; i++) {
            if (vaos[i] != 0) GLSMVertexInput.glDeleteVertexArrays(vaos[i]);
            vaos[i] = 0;
        }
    }

    /** Delete live resources, or discard references after the old display context has died. */
    public static void destroy() {
        final StreamingVaos vaos = GLStateManager.getStreamingVaos();
        if (GLStateManager.displayContextMigrated()) {
            vaos.reset();
            return;
        }
        deleteVaos(vaos.persistentVAOs);
        deleteVaos(vaos.orphanVAOs);
        deleteVaos(vaos.lineQuadPersistentVAOs);
        deleteVaos(vaos.lineQuadOrphanVAOs);
        for (int i = 0; i < FORMAT_COUNT; i++) {
            if (orphanBuffers[i] != null) { orphanBuffers[i].destroy(); orphanBuffers[i] = null; }
        }
        if (extScratch != null) {
            memFree(extScratch);
            extScratch = null;
            extScratchAddress = 0;
            extScratchCapacity = 0;
        }
        if (persistentBuffer != null) {
            persistentBuffer.destroy();
            persistentBuffer = null;
        }
        if (repackBuffer != null) {
            memFree(repackBuffer);
            repackBuffer = null;
            repackIntBuffer = null;
            repackAddress = 0;
            repackCapacity = 0;
        }
        initialized = false;
    }
}
