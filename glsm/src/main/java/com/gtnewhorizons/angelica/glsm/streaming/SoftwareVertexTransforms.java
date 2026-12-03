package com.gtnewhorizons.angelica.glsm.streaming;

import org.joml.Matrix4fc;

import java.nio.ByteBuffer;

/** Produces the existing 36-byte software vertex format from untransformed packed vertices. */
public interface SoftwareVertexTransforms {
    /** Returns the largest vertex batch accepted by the owned transient storage. */
    int maxVertices();

    /** Returns the largest number of transform commands accepted by one batch. */
    int maxCommands();

    /**
     * Selects compute from output vertices, commands, vertices requiring dynamic upload and actual workgroup count.
     * Callers sum each command's rounded-up tile count while collecting its existing metadata.
     */
    boolean prefersCompute(int vertices, int commands, int dynamicVertices, int tiles);

    /** Registers immutable source vertices until invalidate, returning zero when the source pool is full. */
    int register(Object key, int[] packed, int vertexCount);

    /** Changes after retired source ranges become available, allowing cached allocation failures to retry. */
    long sourceAllocationGeneration();

    /** Retires one source; its range becomes reusable at endFrame after encoded reads retain their contents. */
    void invalidate(Object key);

    /** Starts a batch whose output and command counts must match the subsequent submissions. */
    void begin(int vertexCount, int commandCount);

    /** Adds one registered mesh and returns its first output vertex relative to outputOffset. */
    int addStatic(int handle, Matrix4fc pose, int color, int light, Matrix4fc textureMatrix, boolean instance);

    /** Copies a borrowed vertex range before returning and reports its first output vertex. */
    int addDynamic(int[] packed, int firstVertex, int vertexCount, Matrix4fc pose, int color, int light,
                   Matrix4fc textureMatrix, boolean instance);

    /**
     * Copies final commands and borrowed vertices, resolving STATIC source handles and assigning output indices in order.
     * Dynamic source words address the original packed array, including the supplied firstVertex prefix.
     */
    int addEncoded(ByteBuffer records, int commandCount, int[] dynamicPacked, int firstVertex, int dynamicVertexCount);

    /**
     * Copies final commands while resolving each STATIC source field as an index into sourceHandles.
     * Positive table entries are registered handles; negative entries encode the complemented dynamic word offset.
     * Dynamic source fields retain their packed-array word offsets, including the firstVertex prefix.
     */
    int addEncoded(ByteBuffer records, int commandCount, int[] sourceHandles, int[] dynamicPacked,
                   int firstVertex, int dynamicVertexCount);

    /** Uploads this batch and transforms all of its tiles before the caller's ordinary draw. */
    void prepare();

    /** Returns the GPU buffer containing the prepared canonical output. */
    int bufferId();

    /** Returns the byte offset of this batch in bufferId. */
    long outputOffset();

    /** Changes whenever an earlier output range can no longer be replayed. */
    int epoch();

    /** Reports the CPU and GPU storage retained by this provider. */
    long allocatedBytes();

    /** Counts vertices prepared by this provider, including rebuilt transient ranges. */
    long transformedVertices();

    /** Counts completed compute preparation batches. */
    long preparedBatches();

    /** Retires transient writes after all of the caller's draws for this frame were encoded. */
    void endFrame();

    /** Releases the provider's source cache, transient storage and compute program. */
    void destroy();
}
