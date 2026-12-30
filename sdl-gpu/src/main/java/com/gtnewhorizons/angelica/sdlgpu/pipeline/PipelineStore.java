package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.transform.UscaledRetype;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;

import java.util.List;
import java.util.function.IntToLongFunction;
import java.util.function.LongSupplier;

import static org.lwjgl.sdl.SDLGPU.SDL_ReleaseGPUGraphicsPipeline;

public final class PipelineStore {
    static final long BAD_PIPELINE_SENTINEL = -1L;

    private final Device device;
    private final Long2LongOpenHashMap map = new Long2LongOpenHashMap();
    private volatile IntToLongFunction bufferHandleResolver;
    private int livenessGen = 1;

    public PipelineStore(Device device) {
        this.device = device;
        map.defaultReturnValue(0L);
    }

    Device device() { return device; }

    public void setBufferHandleResolver(IntToLongFunction resolver) { this.bufferHandleResolver = resolver; }
    IntToLongFunction bufferHandleResolver() { return bufferHandleResolver; }

    public void bumpLivenessGen() { livenessGen++; }
    int livenessGen() { return livenessGen; }

    /** Supplies shader variants for vertex formats that require integer-to-float conversion. */
    public interface VertexVariantResolver {
        /** Returns a cached or newly compiled variant matching the supplied attribute layout. */
        ShaderManager.VertexVariant resolve(int program, ShaderManager.ProgramObject executable, long key, List<UscaledRetype.Attrib> attribs);
    }

    private volatile VertexVariantResolver vertexVariantResolver;

    public void setVertexVariantResolver(VertexVariantResolver resolver) { this.vertexVariantResolver = resolver; }
    VertexVariantResolver vertexVariantResolver() { return vertexVariantResolver; }

    /** Applies the logical bit widths of integer attachments when creating a graphics pipeline. */
    public interface PackedOutputResolver {
        /** Returns the fragment shader for the current program and RGB10_A2UI draw slots. */
        long resolve(int program, ShaderManager.ProgramObject executable, int slots);
    }

    private volatile PackedOutputResolver packedOutputResolver;

    public void setPackedOutputResolver(PackedOutputResolver resolver) { packedOutputResolver = resolver; }
    PackedOutputResolver packedOutputResolver() { return packedOutputResolver; }

    /** Resolves D3D12 shader variants for GL storage ranges shorter than a raw descriptor word. */
    public interface StorageLengthResolver {
        /** Keeps the selected stage's input and output conversions when specializing array lengths. */
        long resolve(ShaderManager.ProgramObject executable, boolean vertex, long shader, int emptySlots);
    }

    private volatile StorageLengthResolver storageLengthResolver;

    public void setStorageLengthResolver(StorageLengthResolver resolver) { this.storageLengthResolver = resolver; }
    StorageLengthResolver storageLengthResolver() { return storageLengthResolver; }

    public long getOrBuild(long key, LongSupplier builder) {
        synchronized (this) {
            final long hit = map.get(key);
            if (hit == BAD_PIPELINE_SENTINEL) return 0L;
            if (hit != 0L) return hit;
            final long built = builder.getAsLong();
            if (built == BAD_PIPELINE_SENTINEL) { map.put(key, BAD_PIPELINE_SENTINEL); return 0L; }
            if (built != 0L) map.put(key, built);
            return built;
        }
    }

    public void shutdown() {
        synchronized (this) {
            final LongIterator it = map.values().iterator();
            while (it.hasNext()) {
                final long v = it.nextLong();
                if (v != BAD_PIPELINE_SENTINEL) SDL_ReleaseGPUGraphicsPipeline(device.getDevice(), v);
            }
            map.clear();
        }
    }
}
