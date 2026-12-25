package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;

import java.nio.ByteBuffer;
import java.util.function.IntFunction;

/** Retains conversion storage and numeric views until the owning upload context is released. */
public final class PixelUploadWorkspace implements IntFunction<NumericBuffer>, AutoCloseable {
    private final NumericBuffer inputView = NumericKernels.buffer();
    private final NumericBuffer destinationView = NumericKernels.buffer();
    private ByteBuffer storage;
    private ByteBuffer unpack;

    /** Creates an empty workspace; native storage is allocated only when conversion needs an output. */
    public PixelUploadWorkspace() {}

    /** Pixel unpack input must survive conversions that resize the output buffer. */
    public ByteBuffer unpackBuffer(int bytes) {
        if (unpack == null || unpack.capacity() < bytes) {
            unpack = MemoryUtilities.memRealloc(unpack, bytes);
        }
        return unpack.clear().limit(bytes);
    }

    /** Borrows the result until the next conversion; uploads must copy it before that next call. */
    public ByteBuffer prepare(int format, int type, int destinationFormat, ByteBuffer source, int width, int height,
                              ContextState.PixelStoreState pixelStore) {
        return PixelOps.prepareUploadBuffer(format, type, destinationFormat, source, width, height,
            pixelStore, inputView, this);
    }

    /** Uses the GL internal format to discard alpha when the SDL allocation has an extra channel. */
    public ByteBuffer prepare(int format, int type, ResourceManager.TextureMeta meta, ByteBuffer source,
        int width, int height, int depth, boolean volume, ContextState.PixelStoreState store) {
        if (source != null && ColorUpload.supports(meta.sdlFormat())) {
            return ColorUpload.convert(format, type, meta.sdlFormat(), meta.glFormat(),
                source, width, height, depth, volume, store, this);
        }
        return prepare(format, type, meta.sdlFormat(), source, width, Math.multiplyExact(height, depth), store);
    }

    /** Supplies reusable destination memory after the pixel converter determines its exact output size. */
    @Override
    public NumericBuffer apply(int bytes) {
        if (storage == null || storage.capacity() < bytes) {
            destinationView.clear();
            storage = storage == null ? MemoryUtilities.memAlloc(bytes) : MemoryUtilities.memRealloc(storage, bytes);
            destinationView.bind(storage);
        }
        storage.clear();
        return destinationView;
    }

    /** Releases only independently allocated legacy results after the upload has copied their contents. */
    public void release(ByteBuffer prepared, ByteBuffer source) {
        if (prepared != source && prepared != storage) MemoryUtilities.memFree(prepared);
    }

    /** Drops borrowed source references before freeing the owned conversion destination. */
    @Override
    public void close() {
        inputView.clear();
        destinationView.clear();
        MemoryUtilities.memFree(storage);
        storage = null;
        MemoryUtilities.memFree(unpack);
        unpack = null;
    }
}
