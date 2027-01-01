package net.coderbot.batchedentityrendering.impl;

import com.gtnewhorizon.gtnhlib.client.renderer.cel.model.quad.ModelQuadView;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexBatch;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexCommandLayout;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexTransforms;
import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import com.gtnewhorizons.angelica.rendering.tesr.MeshBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import com.gtnewhorizons.angelica.rendering.tesr.VertexTransform;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.coderbot.iris.uniforms.GlintMode;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memRealloc;

public class SegmentedBufferBuilder {

    public static final VertexFormat FORMAT = BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL;

    static final class LayerBuffer {
        final RenderLayer layer;
        ByteBuffer buffer;
        final NumericBuffer numericBuffer = NumericKernels.buffer();
        final MeshBuffer mesh = new MeshBuffer();
        int vertexCount;
        boolean uploaded;
        long lastUsedMs;
        private TransformCommands commands;
        private SoftwareVertexTransforms transforms;
        private boolean forceCpu;
        private int outputEpoch = -1;
        private int inputCommands;
        private int inputTiles;
        private int inputDynamicVertices;
        private boolean nativeOnlyInput;
        // Previous input counts avoid command packing for stable native workloads while allowing size changes.
        private boolean hasPreviousWorkload;
        private int previousVertices;
        private int previousCommands;
        private int previousTiles;
        private int previousDynamicVertices;
        private boolean previousNativeOnlyInput;
        private ObjectArrayList<TemplateBuffer> rejectedSources;
        private IntArrayList rejectedVertexCounts;
        private SoftwareVertexTransforms rejectedProvider;
        private long rejectedSourceGeneration;
        private int rejectedDynamicVertices;

        LayerBuffer(RenderLayer layer) {
            this.layer = layer;
        }

        void ensureCapacity(int bytes) {
            if (buffer == null) {
                buffer = BufferUtils.createByteBuffer(Math.max(bytes, Math.max(layer.getExpectedBufferSize(), 4096)));
            } else {
                buffer = MeshBuffer.ensureCapacity(buffer, bytes, true);
            }
            numericBuffer.bind(buffer);
        }

        /** Refreshes the vertex source and reports whether its attribute pointers need rebinding. */
        boolean uploadForDraw() {
            if (commands != null && commands.size() != 0 && !forceCpu) {
                final SoftwareVertexTransforms currentTransforms = TesrBatchRenderer.INSTANCE.softwareTransforms(layer.getVertexFormat());
                if (currentTransforms == null) {
                    requireCpu();
                } else {
                    final boolean sameProvider = transforms == currentTransforms;
                    transforms = currentTransforms;
                    if (sameProvider && uploaded && outputEpoch == transforms.epoch()) return false;
                    if (transforms.prefersCompute(vertexCount, commands.size(), commands.borrowedVertices, commands.tiles)) {
                        final int dynamicVertices = commands.resolveSources(transforms);
                        if (transforms.prefersCompute(vertexCount, commands.size(), dynamicVertices, commands.tiles)) {
                            clearRejectedSources();
                            transforms.begin(vertexCount, commands.size());
                            commands.submit(transforms);
                            transforms.prepare();
                            mesh.borrowGpu(layer.getVertexFormat(), layer.getDrawMode(), transforms.bufferId(),
                                transforms.outputOffset(), vertexCount);
                            outputEpoch = transforms.epoch();
                            uploaded = true;
                            return true;
                        }
                        rememberRejectedSources(transforms, dynamicVertices);
                    }
                    materializeCommands();
                }
            }
            if (uploaded) return false;
            uploaded = true;
            buffer.flip();
            try {
                mesh.upload(layer.getVertexFormat(), layer.getDrawMode(), buffer, vertexCount);
            } finally {
                buffer.position(buffer.limit()).limit(buffer.capacity());
            }
            return true;
        }

        boolean defersTransforms() {
            if (forceCpu) return false;
            if (vertexCount == 0) {
                transforms = TesrBatchRenderer.INSTANCE.softwareTransforms(layer.getVertexFormat());
                if (transforms != null && rejectedProvider != null && (transforms != rejectedProvider
                    || transforms.sourceAllocationGeneration() != rejectedSourceGeneration)) clearRejectedSources();
                final int dynamicVertices = rejectedProvider == null ? previousDynamicVertices : rejectedDynamicVertices;
                if (transforms != null && hasPreviousWorkload && (previousNativeOnlyInput
                    || !transforms.prefersCompute(previousVertices, previousCommands, dynamicVertices, previousTiles))) {
                    transforms = null;
                }
                if (transforms != null && commands == null) commands = new TransformCommands();
            }
            return transforms != null;
        }

        void recordTransform(TemplateBuffer template, int vertices, boolean dynamic) {
            if (rejectedProvider != null && (inputCommands >= rejectedSources.size()
                || rejectedSources.get(inputCommands) != template || rejectedVertexCounts.getInt(inputCommands) != vertices)) {
                clearRejectedSources();
            }
            inputCommands++;
            inputTiles += (vertices + SoftwareVertexBatch.TILE_VERTICES - 1) / SoftwareVertexBatch.TILE_VERTICES;
            if (dynamic) inputDynamicVertices += vertices;
        }

        private void rememberRejectedSources(SoftwareVertexTransforms provider, int dynamicVertices) {
            if (rejectedSources == null) {
                rejectedSources = new ObjectArrayList<>();
                rejectedVertexCounts = new IntArrayList();
            } else {
                rejectedSources.clear();
                rejectedVertexCounts.clear();
            }
            for (int i = 0, count = commands.size(); i < count; i++) {
                rejectedSources.add(commands.templates.get(i));
                rejectedVertexCounts.add(memGetInt(memAddress0(commands.records)
                    + (long) i * SoftwareVertexCommandLayout.STRIDE + 8));
            }
            rejectedProvider = provider;
            rejectedSourceGeneration = provider.sourceAllocationGeneration();
            rejectedDynamicVertices = dynamicVertices;
        }

        private void clearRejectedSources() {
            if (rejectedSources != null) {
                rejectedSources.clear();
                rejectedVertexCounts.clear();
            }
            rejectedProvider = null;
            rejectedDynamicVertices = 0;
        }

        void requireCpu() {
            materializeCommands();
            forceCpu = true;
            transforms = null;
        }

        private void materializeCommands() {
            if (commands == null || commands.size() == 0) return;
            ensureCapacity(layer.getVertexFormat().getVertexSize() * vertexCount);
            commands.writeCpu(buffer, numericBuffer, layer.getVertexFormat());
            commands.clear();
            uploaded = false;
            forceCpu = true;
        }

        void setupDraw() {
            mesh.bind();
        }

        void draw(int firstVertex, int count) {
            mesh.draw(firstVertex, count);
        }

        void finishDraw() {
            mesh.unbind();
        }

        void reset() {
            if (vertexCount != 0) {
                if (rejectedProvider != null && (nativeOnlyInput || inputCommands != rejectedSources.size())) clearRejectedSources();
                hasPreviousWorkload = true;
                previousVertices = vertexCount;
                previousCommands = inputCommands;
                previousTiles = inputTiles;
                previousDynamicVertices = inputDynamicVertices;
                previousNativeOnlyInput = nativeOnlyInput;
            }
            if (buffer != null) buffer.clear();
            vertexCount = 0;
            uploaded = false;
            if (commands != null) commands.clear();
            transforms = null;
            forceCpu = false;
            outputEpoch = -1;
            inputCommands = 0;
            inputTiles = 0;
            inputDynamicVertices = 0;
            nativeOnlyInput = false;
        }

        void delete() {
            mesh.delete();
            numericBuffer.clear();
            if (commands != null) commands.delete();
            clearRejectedSources();
        }
    }

    private static final class TransformCommands {
        private final ObjectArrayList<TemplateBuffer> templates = new ObjectArrayList<>();
        private final IntArrayList firstVertices = new IntArrayList();
        private final IntArrayList sourceHandles = new IntArrayList();
        private final IntArrayList packed = new IntArrayList();
        private ByteBuffer records;
        private int vertices;
        private int tiles;
        private int borrowedVertices;
        private int dynamicVertices;
        private int revision;
        private int sourceRevision = -1;
        private long sourceGeneration;
        private SoftwareVertexTransforms sourceProvider;
        private final Matrix4f pose = new Matrix4f();
        private final Matrix4f texture = new Matrix4f();
        private final Vector3f scratch = new Vector3f();

        int size() { return templates.size(); }

        void add(TemplateBuffer template, int[] data, int count, Matrix4fc matrix, int color, int light,
                 Matrix4fc textureMatrix) {
            final int index = size();
            final int required = (index + 1) * SoftwareVertexCommandLayout.STRIDE;
            if (records == null) records = memAlloc(Math.max(4096, required));
            else if (records.capacity() < required) records = memRealloc(records, Math.max(required, records.capacity() * 2));
            templates.add(template);
            int first = -1;
            if (template == null) {
                first = packed.size() / 8;
                packed.addElements(packed.size(), data, 0, count * 8);
                borrowedVertices += count;
            }
            firstVertices.add(first);
            sourceHandles.add(0);
            SoftwareVertexCommandLayout.write(memAddress0(records) + (long) index * SoftwareVertexCommandLayout.STRIDE,
                template != null ? index : first * 8, vertices, count, template != null,
                matrix, color, light, textureMatrix, template != null);
            vertices += count;
            tiles += (count + SoftwareVertexBatch.TILE_VERTICES - 1) / SoftwareVertexBatch.TILE_VERTICES;
            revision++;
        }

        int resolveSources(SoftwareVertexTransforms transforms) {
            final long generation = transforms.sourceAllocationGeneration();
            if (sourceProvider == transforms && sourceGeneration == generation && sourceRevision == revision) return dynamicVertices;
            int dynamic = borrowedVertices;
            for (int i = 0, count = size(); i < count; i++) {
                final TemplateBuffer template = templates.get(i);
                if (template != null) {
                    final int handle = template.softwareSource(transforms);
                    sourceHandles.set(i, handle);
                    if (handle == 0) dynamic += template.vertexCount;
                }
            }
            sourceProvider = transforms;
            sourceGeneration = generation;
            sourceRevision = revision;
            dynamicVertices = dynamic;
            return dynamic;
        }

        void submit(SoftwareVertexTransforms transforms) {
            if (dynamicVertices > borrowedVertices) {
                for (int i = 0, count = size(); i < count; i++) {
                    final TemplateBuffer template = templates.get(i);
                    if (template == null || sourceHandles.getInt(i) != 0) continue;
                    int first = firstVertices.getInt(i);
                    if (first < 0) {
                        first = packed.size() / 8;
                        packed.addElements(packed.size(), template.data, 0, template.vertexCount * 8);
                        firstVertices.set(i, first);
                    }
                    sourceHandles.set(i, ~(first * 8));
                }
            }
            records.position(0).limit(size() * SoftwareVertexCommandLayout.STRIDE);
            transforms.addEncoded(records, size(), sourceHandles.elements(), packed.elements(), 0,
                dynamicVertices == 0 ? 0 : packed.size() / 8);
        }

        void writeCpu(ByteBuffer output, NumericBuffer view, VertexFormat format) {
            int written = 0;
            for (int i = 0, count = size(); i < count; i++) {
                final long pointer = memAddress0(records) + (long) i * SoftwareVertexCommandLayout.STRIDE;
                SoftwareVertexCommandLayout.readPose(pointer, pose);
                final Matrix4fc uv = SoftwareVertexCommandLayout.readTexture(pointer, texture);
                final TemplateBuffer template = templates.get(i);
                if (template != null) {
                    written = VertexTransform.writeInstance(view, written, format, template, pose, scratch,
                        memGetInt(pointer + 88), memGetInt(pointer + 92), uv);
                } else {
                    written = VertexTransform.writePackedVertices(output, written, format, packed.elements(),
                        firstVertices.getInt(i), memGetInt(pointer + 8), pose, scratch);
                }
            }
            output.position(written);
        }

        long allocatedBytes() {
            final Object[] retainedTemplates = templates.elements();
            return (long) (firstVertices.elements().length + sourceHandles.elements().length + packed.elements().length) * Integer.BYTES
                + (records == null ? 0 : records.capacity())
                + (long) retainedTemplates.length * Long.BYTES;
        }

        void clear() {
            templates.clear();
            firstVertices.clear();
            sourceHandles.clear();
            packed.clear();
            vertices = 0;
            tiles = 0;
            borrowedVertices = 0;
            dynamicVertices = 0;
            sourceProvider = null;
            revision++;
        }

        void delete() {
            memFree(records);
            records = null;
            clear();
        }
    }

    private final Map<RenderLayer, LayerBuffer> layerBuffers = new Object2ObjectOpenHashMap<>();
    private final ObjectArrayList<LayerBuffer> bufferList = new ObjectArrayList<>();
    private final ObjectArrayList<BufferSegment> segments = new ObjectArrayList<>();
    private LayerBuffer current;
    private RenderLayer currentType;
    private int currentBlockEntityId;
    private int currentItemId;
    private GlintMode currentGlint;
    private int currentEntityId;
    private int currentRenderedBlockEntityId;
    private int currentEntityColor;
    private int currentOverlayUv;
    private int segmentStartVertex;

    public void begin(RenderLayer type, int blockEntityId) {
        begin(type, blockEntityId, false);
    }

    public void begin(RenderLayer type, int blockEntityId, boolean entityKind) {
        final CapturedRenderingState state = CapturedRenderingState.INSTANCE;
        final int entityId = entityKind ? blockEntityId : state.getCurrentRenderedEntity();
        final int renderedBlockEntityId = entityKind ? state.getCurrentRenderedBlockEntity() : blockEntityId;
        final int entityColor = AngelicaBufferSource.packEntityColor(state.getCurrentEntityColor());
        final int overlayUv = state.getOverlayUv();
        final int itemId = state.getCurrentRenderedItem();
        final GlintMode glint = state.getInlineGlint();
        if (type == currentType && blockEntityId == currentBlockEntityId && entityId == currentEntityId
            && renderedBlockEntityId == currentRenderedBlockEntityId && itemId == currentItemId
            && glint == currentGlint && entityColor == currentEntityColor && overlayUv == currentOverlayUv && current != null) {
            return;
        }
        endSegment();
        LayerBuffer buffer = layerBuffers.get(type);
        if (buffer == null) {
            buffer = new LayerBuffer(type);
            layerBuffers.put(type, buffer);
            bufferList.add(buffer);
        }
        current = buffer;
        currentType = type;
        currentBlockEntityId = blockEntityId;
        currentItemId = itemId;
        currentGlint = glint;
        currentEntityId = entityId;
        currentRenderedBlockEntityId = renderedBlockEntityId;
        currentEntityColor = entityColor;
        currentOverlayUv = overlayUv;
        segmentStartVertex = current.vertexCount;
    }

    public void addQuad(ModelQuadView quad) {
        if (current == null) {
            throw new IllegalStateException("addQuad() without begin()");
        }
        final VertexFormat format = currentType.getVertexFormat();
        current.nativeOnlyInput = true;
        current.requireCpu();
        ensureCurrentCapacity(format.getVertexSize() * 4);
        format.writeQuad(quad, current.buffer);
        current.vertexCount += 4;
    }

    public void addTemplateInstance(TemplateBuffer template, Matrix4fc mv, Vector3f scratch, int colorABGR, int packedLight, Matrix4fc texMatrix) {
        if (current == null) {
            throw new IllegalStateException("addTemplateInstance() without begin()");
        }
        if (template.vertexCount == 0) return;
        final VertexFormat format = currentType.getVertexFormat();
        current.recordTransform(template, template.vertexCount, false);
        if (current.defersTransforms()) {
            current.commands.add(template, null, template.vertexCount, mv, colorABGR, packedLight, texMatrix);
            current.vertexCount += template.vertexCount;
            return;
        }
        ensureCurrentCapacity(format.getVertexSize() * template.vertexCount);
        final ByteBuffer buffer = current.buffer;
        buffer.position(VertexTransform.writeInstance(current.numericBuffer, buffer.position(), format, template, mv, scratch,
            colorABGR, packedLight, texMatrix));
        current.vertexCount += template.vertexCount;
    }

    public void addPackedVertices(int[] packed, int vertexCount, Matrix4fc mv, Vector3f scratch) {
        if (current == null) {
            throw new IllegalStateException("addPackedVertices() without begin()");
        }
        if (vertexCount == 0) return;
        final VertexFormat format = currentType.getVertexFormat();
        current.recordTransform(null, vertexCount, true);
        if (current.defersTransforms()) {
            current.commands.add(null, packed, vertexCount, mv, -1, 0, null);
            current.vertexCount += vertexCount;
            return;
        }
        ensureCurrentCapacity(format.getVertexSize() * vertexCount);
        final ByteBuffer buffer = current.buffer;
        buffer.position(VertexTransform.writePackedVertices(current.numericBuffer, buffer.position(), format, packed, vertexCount, mv, scratch));
        current.vertexCount += vertexCount;
    }

    private void ensureCurrentCapacity(int bytes) {
        current.ensureCapacity(bytes);
    }

    private void endSegment() {
        if (current != null && current.vertexCount > segmentStartVertex) {
            segments.add(new BufferSegment(currentType, currentBlockEntityId, currentEntityId, currentRenderedBlockEntityId,
                currentItemId, currentGlint, currentEntityColor, currentOverlayUv, segmentStartVertex,
                current.vertexCount - segmentStartVertex, current));
        }
        segmentStartVertex = current == null ? 0 : current.vertexCount;
    }

    public List<BufferSegment> getSegments() {
        endSegment();
        currentType = null;
        current = null;
        return segments;
    }

    public boolean isEmpty() {
        final var bufferListSize = bufferList.size();
        final Object[] bufferListArray = bufferList.elements();
        for (int i = 0, n = bufferListSize; i < n; i++) {
            if (((LayerBuffer) bufferListArray[i]).vertexCount != 0) return false;
        }
        return true;
    }

    public int getVertexCount() {
        int total = 0;
        final var bufferListSize = bufferList.size();
        final Object[] bufferListArray = bufferList.elements();
        for (int i = 0, n = bufferListSize; i < n; i++) {
            total += ((LayerBuffer) bufferListArray[i]).vertexCount;
        }
        return total;
    }

    public void reset() {
        final var bufferListSize = bufferList.size();
        final Object[] bufferListArray = bufferList.elements();
        for (int i = 0, n = bufferListSize; i < n; i++) {
            ((LayerBuffer) bufferListArray[i]).reset();
        }
        segments.clear();
        currentType = null;
        current = null;
        currentBlockEntityId = 0;
        segmentStartVertex = 0;
    }

    public void resetAndReclaim(long nowMs, long maxIdleMs) {
        final var bufferListSize = bufferList.size();
        final Object[] bufferListArray = bufferList.elements();
        for (int i = bufferListSize - 1; i >= 0; i--) {
            final LayerBuffer lb = ((LayerBuffer) bufferListArray[i]);
            if (lb.vertexCount > 0) {
                lb.lastUsedMs = nowMs;
            }
            lb.reset();
            if (nowMs - lb.lastUsedMs > maxIdleMs) {
                lb.delete();
                layerBuffers.remove(lb.layer);
                bufferList.remove(i);
            }
        }
        segments.clear();
        currentType = null;
        current = null;
        currentBlockEntityId = 0;
        segmentStartVertex = 0;
    }

    public void freeAll() {
        final var bufferListSize = bufferList.size();
        final Object[] bufferListArray = bufferList.elements();
        for (int i = 0, n = bufferListSize; i < n; i++) {
            final LayerBuffer buffer = (LayerBuffer) bufferListArray[i];
            buffer.delete();
        }
        layerBuffers.clear();
        bufferList.clear();
        segments.clear();
        currentType = null;
        current = null;
        currentBlockEntityId = 0;
        segmentStartVertex = 0;
    }

    public long allocatedBytes() {
        long bytes = 0;
        for (int i = 0, count = bufferList.size(); i < count; i++) {
            final LayerBuffer layer = bufferList.get(i);
            if (layer.buffer != null) bytes += layer.buffer.capacity();
            final TransformCommands commands = layer.commands;
            if (commands != null) bytes += commands.allocatedBytes();
            if (layer.rejectedSources != null) {
                final Object[] rejected = layer.rejectedSources.elements();
                bytes += (long) rejected.length * Long.BYTES
                    + (long) layer.rejectedVertexCounts.elements().length * Integer.BYTES;
            }
        }
        return bytes;
    }

    public int bufferCount() {
        return layerBuffers.size();
    }
}
