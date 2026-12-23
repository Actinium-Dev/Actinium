package com.dhj.actinium.render.model;

import com.gtnewhorizons.angelica.glsm.streaming.GpuModelPoseLayout;
import net.minecraft.client.model.ModelRenderer;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memRealloc;

/** Stores local snapshots without allocating a matrix per submitted part. */
final class ModelPoseBatchImpl implements ModelPoseBatch {
    private ByteBuffer roots = memAlloc(256 * GpuModelPoseLayout.ROOT_STRIDE);
    private ByteBuffer nodes = memAlloc(1024 * GpuModelPoseLayout.NODE_STRIDE);
    private ByteBuffer order = memAlloc(1024 * Integer.BYTES);
    private ByteBuffer resolved = memAlloc(1024 * GpuModelPoseLayout.MATRIX_STRIDE);
    private int[] parents = new int[1024];
    private int[] rootIndices = new int[1024];
    private int[] depths = new int[1024];
    private boolean[] resolvedNodes = new boolean[1024];
    private int[] chain = new int[16];
    private int[] depthSizes = new int[16];
    private int[] depthStarts = new int[16];
    private int[] depthCursors = new int[16];
    private int rootCount;
    private int nodeCount;
    private int depthCount;
    private long version;
    private long generation;
    private boolean orderDirty;
    private Object rootContext;
    private int rootGeneration;
    private int cachedRoot = -1;

    @Override
    public int addRoot(Matrix4fc pose) {
        final int required = Math.multiplyExact(rootCount + 1, GpuModelPoseLayout.ROOT_STRIDE);
        if (required > roots.capacity()) roots = grow(roots, required);
        GpuModelPoseLayout.writeRoot(memAddress0(roots) + (long) rootCount * GpuModelPoseLayout.ROOT_STRIDE, pose);
        version++;
        return rootCount++;
    }

    @Override
    public int addRoot(Matrix4fc pose, Object context, int generation) {
        if (cachedRoot >= 0 && rootContext == context && rootGeneration == generation) return cachedRoot;
        cachedRoot = addRoot(pose);
        rootContext = context;
        rootGeneration = generation;
        return cachedRoot;
    }

    @Override
    public int addNode(ModelRenderer part, float scale, boolean single, int parent, int root) {
        return appendNode(parent, root, part.offsetX, part.offsetY, part.offsetZ,
            part.rotationPointX * scale, part.rotationPointY * scale, part.rotationPointZ * scale,
            part.rotateAngleX, part.rotateAngleY, part.rotateAngleZ, single);
    }

    @Override
    public int addNode(int parent, int root, float offsetX, float offsetY, float offsetZ,
                       float pivotX, float pivotY, float pivotZ,
                       float radiansX, float radiansY, float radiansZ, boolean single) {
        if (root < 0 || root >= rootCount) throw new IndexOutOfBoundsException("Unknown model root " + root);
        if (parent < -1 || parent >= nodeCount) throw new IndexOutOfBoundsException("Unknown parent node " + parent);
        if (parent >= 0 && rootIndices[parent] != root) {
            throw new IllegalArgumentException("A model node and its parent must use the same root");
        }
        return appendNode(parent, root, offsetX, offsetY, offsetZ, pivotX, pivotY, pivotZ,
            radiansX, radiansY, radiansZ, single);
    }

    private int appendNode(int parent, int root, float offsetX, float offsetY, float offsetZ,
                           float pivotX, float pivotY, float pivotZ,
                           float radiansX, float radiansY, float radiansZ, boolean single) {
        if (nodeCount == parents.length) growNodes();
        final int node = nodeCount++;
        parents[node] = parent;
        rootIndices[node] = root;
        final int depth = parent < 0 ? 0 : depths[parent] + 1;
        depths[node] = depth;
        resolvedNodes[node] = false;
        if (depth == depthSizes.length) {
            final int capacity = Math.multiplyExact(depthSizes.length, 2);
            depthSizes = Arrays.copyOf(depthSizes, capacity);
            depthStarts = Arrays.copyOf(depthStarts, capacity);
            depthCursors = Arrays.copyOf(depthCursors, capacity);
        }
        depthCount = Math.max(depthCount, depth + 1);
        depthSizes[depth]++;
        final long address = memAddress0(nodes) + (long) node * GpuModelPoseLayout.NODE_STRIDE;
        GpuModelPoseLayout.writeNode(address, offsetX, offsetY, offsetZ, pivotX, pivotY, pivotZ,
            radians(radiansX), radians(radiansY), radians(radiansZ), parent, root, single);
        orderDirty = true;
        version++;
        return node;
    }

    private static float radians(float angle) { return angle == 0 ? angle : ModelPartPose.glRadians(angle); }

    @Override
    public Matrix4f pose(int node, Matrix4f destination) {
        int unresolved = 0;
        int ancestor = node;
        while (ancestor >= 0 && !resolvedNodes[ancestor]) {
            if (unresolved == chain.length) chain = Arrays.copyOf(chain, Math.multiplyExact(chain.length, 2));
            chain[unresolved++] = ancestor;
            ancestor = parents[ancestor];
        }
        if (ancestor >= 0) readMatrix(resolved, ancestor, destination);
        else readMatrix(roots, rootIndices[node], destination);
        for (int index = unresolved - 1; index >= 0; index--) {
            final int current = chain[index];
            applyLocal(destination, memAddress0(nodes) + (long) current * GpuModelPoseLayout.NODE_STRIDE);
            GpuModelPoseLayout.writeRoot(memAddress0(resolved)
                + (long) current * GpuModelPoseLayout.MATRIX_STRIDE, destination);
            resolvedNodes[current] = true;
        }
        return destination;
    }

    private static void applyLocal(Matrix4f pose, long address) {
        ModelPartPose.recordCpuComposition();
        final boolean single = (memGetInt(address + 56) & GpuModelPoseLayout.SINGLE) != 0;
        final float offsetX = memGetFloat(address), offsetY = memGetFloat(address + 4), offsetZ = memGetFloat(address + 8);
        if (!single && (offsetX != 0 || offsetY != 0 || offsetZ != 0)) pose.translate(offsetX, offsetY, offsetZ);
        final float pivotX = memGetFloat(address + 16), pivotY = memGetFloat(address + 20), pivotZ = memGetFloat(address + 24);
        if (pivotX != 0 || pivotY != 0 || pivotZ != 0) pose.translate(pivotX, pivotY, pivotZ);
        final float angleX = memGetFloat(address + 32), angleY = memGetFloat(address + 36), angleZ = memGetFloat(address + 40);
        if (single) {
            if (angleY != 0) pose.rotateY(angleY);
            if (angleX != 0) pose.rotateX(angleX);
            if (angleZ != 0) pose.rotateZ(angleZ);
        } else {
            if (angleZ != 0) pose.rotateZ(angleZ);
            if (angleY != 0) pose.rotateY(angleY);
            if (angleX != 0) pose.rotateX(angleX);
        }
    }

    private static void readMatrix(ByteBuffer buffer, int index, Matrix4f destination) {
        final long address = memAddress0(buffer) + (long) index * GpuModelPoseLayout.ROOT_STRIDE;
        destination.set(memGetFloat(address), memGetFloat(address + 4), memGetFloat(address + 8), memGetFloat(address + 12),
            memGetFloat(address + 16), memGetFloat(address + 20), memGetFloat(address + 24), memGetFloat(address + 28),
            memGetFloat(address + 32), memGetFloat(address + 36), memGetFloat(address + 40), memGetFloat(address + 44),
            memGetFloat(address + 48), memGetFloat(address + 52), memGetFloat(address + 56), memGetFloat(address + 60));
    }

    private void growNodes() {
        final int capacity = Math.multiplyExact(parents.length, 2);
        parents = Arrays.copyOf(parents, capacity);
        rootIndices = Arrays.copyOf(rootIndices, capacity);
        depths = Arrays.copyOf(depths, capacity);
        resolvedNodes = Arrays.copyOf(resolvedNodes, capacity);
        nodes = grow(nodes, Math.multiplyExact(capacity, GpuModelPoseLayout.NODE_STRIDE));
        order = grow(order, Math.multiplyExact(capacity, Integer.BYTES));
        resolved = grow(resolved, Math.multiplyExact(capacity, GpuModelPoseLayout.MATRIX_STRIDE));
    }

    private static ByteBuffer grow(ByteBuffer buffer, int required) {
        return memRealloc(buffer, Math.max(required, Math.multiplyExact(buffer.capacity(), 2)));
    }

    private void prepareOrder() {
        if (!orderDirty) return;
        int first = 0;
        for (int depth = 0; depth < depthCount; depth++) {
            depthStarts[depth] = first;
            depthCursors[depth] = first;
            first += depthSizes[depth];
        }
        final long address = memAddress0(order);
        for (int node = 0; node < nodeCount; node++) {
            memPutInt(address + (long) depthCursors[depths[node]]++ * Integer.BYTES, node);
        }
        orderDirty = false;
    }

    @Override
    public long version() { return version; }

    @Override
    public long generation() { return generation; }

    @Override
    public ByteBuffer roots() { return roots.position(0).limit(rootCount * GpuModelPoseLayout.ROOT_STRIDE); }

    @Override
    public ByteBuffer nodes() { return nodes.position(0).limit(nodeCount * GpuModelPoseLayout.NODE_STRIDE); }

    @Override
    public ByteBuffer depthOrder() {
        prepareOrder();
        return order.position(0).limit(nodeCount * Integer.BYTES);
    }

    @Override
    public int[] nodeDepths() { return depths; }

    @Override
    public int rootCount() { return rootCount; }

    @Override
    public int nodeCount() { return nodeCount; }

    @Override
    public int depthCount() { return depthCount; }

    @Override
    public int depthFirst(int depth) {
        prepareOrder();
        return depthStarts[depth];
    }

    @Override
    public int depthSize(int depth) { return depthSizes[depth]; }

    @Override
    public void clear() {
        Arrays.fill(depthSizes, 0, depthCount, 0);
        rootCount = 0;
        nodeCount = 0;
        depthCount = 0;
        orderDirty = false;
        rootContext = null;
        cachedRoot = -1;
        version++;
        generation++;
    }

    @Override
    public void delete() {
        generation++;
        version++;
        memFree(roots);
        memFree(nodes);
        memFree(order);
        memFree(resolved);
        roots = nodes = order = resolved = null;
        rootContext = null;
    }

    @Override
    public long allocatedBytes() {
        return (long) roots.capacity() + nodes.capacity() + order.capacity() + resolved.capacity()
            + ((long) parents.length + rootIndices.length + depths.length + chain.length
                + depthSizes.length + depthStarts.length + depthCursors.length) * Integer.BYTES + resolvedNodes.length;
    }
}
