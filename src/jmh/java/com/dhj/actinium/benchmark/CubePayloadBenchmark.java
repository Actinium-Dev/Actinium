package com.dhj.actinium.benchmark;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeDescriptors;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import org.joml.Matrix4f;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;

/** Measures CPU input preparation, including compact-path pose collection; GPU execution is measured separately. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
public class CubePayloadBenchmark {
    @Param({"1", "2", "5", "8", "32"})
    public int cubesPerPart;

    @Param({"1", "128", "1024"})
    public int partCount;

    @Param({"1", "8"})
    public int geometryKinds;

    private final GpuCubeDescriptors descriptions = new GpuCubeDescriptors();
    private CubeParams[] cubes;
    private CubeParams[][] cubesByPart;
    private Matrix4f[] poses;
    private float[] matrices;
    private ByteBuffer expanded;
    private ByteBuffer parts;
    private ByteBuffer references;
    private long expandedAddress;
    private long partAddress;
    private long referenceAddress;
    private final long ids = InstancedAttribs.packEntityInfo(7, 0, -1);

    @Setup(Level.Trial)
    public void prepare() {
        System.out.println("cube-payload-benchmark joml=" + Matrix4f.class.getResource("Matrix4f.class"));
        cubes = new CubeParams[cubesPerPart];
        for (int i = 0; i < cubes.length; i++) {
            cubes[i] = new CubeParams(-3.0f + i * 0.1f, -2.0f, -1.0f, 6.0f, 4.0f, 2.0f,
                0.05f, 0.1f, 0.2f, 0.15f, 0.05f, 0.05f);
        }
        poses = new Matrix4f[partCount];
        matrices = new float[partCount * 16];
        for (int part = 0; part < partCount; part++) {
            poses[part] = new Matrix4f().translate(part % 17, -part % 7, part % 13)
                .rotateXYZ(0.3f, 0.8f, -0.5f).scale(0.8f, 1.4f, 0.6f);
        }
        CubeParams[][] geometries = new CubeParams[geometryKinds][];
        for (int i = 0; i < geometries.length; i++) {
            geometries[i] = cubes.clone();
            descriptions.register(geometries[i], null, 0.125f, 0.25f, 0.5f, 0.5f);
        }
        cubesByPart = new CubeParams[partCount][];
        for (int part = 0; part < partCount; part++) cubesByPart[part] = geometries[part % geometryKinds];
        expanded = MemoryUtilities.memAlloc(partCount * cubesPerPart * CubeInstancedAttribs.STRIDE);
        parts = MemoryUtilities.memAlloc(partCount * GpuCubeLayout.PART_STRIDE);
        references = MemoryUtilities.memAlloc(partCount * cubesPerPart * GpuCubeLayout.REFERENCE_STRIDE);
        expandedAddress = MemoryUtilities.memAddress(expanded);
        partAddress = MemoryUtilities.memAddress(parts);
        referenceAddress = MemoryUtilities.memAddress(references);
    }

    @Benchmark
    public long expandedRecords() {
        long pointer = expandedAddress;
        for (int part = 0; part < partCount; part++) {
            for (CubeParams cube : cubesByPart[part]) {
                cube.writeRows(pointer, poses[part], 0.0625f);
                InstancedAttribs.writeTail(pointer, 0xC98EB6F2, 0, ids);
                InstancedAttribs.writeLightmap(pointer + CubeInstancedAttribs.OFFSET_LIGHTMAP_SCALE, 0x00E000B0);
                cube.writeTexture(pointer, 0.125f, 0.25f, 0.5f, 0.5f);
                pointer += CubeInstancedAttribs.STRIDE;
            }
        }
        return expanded.getLong(0) ^ expanded.getLong(expanded.limit() - Long.BYTES);
    }

    @Benchmark
    public long compactInputs() {
        for (int part = 0; part < partCount; part++) {
            poses[part].get(matrices, part * 16);
        }
        long reference = referenceAddress;
        for (int part = 0; part < partCount; part++) {
            CubeParams[] geometry = cubesByPart[part];
            int firstCube = descriptions.register(geometry, null, 0.125f, 0.25f, 0.5f, 0.5f);
            GpuCubeLayout.writePart(partAddress + (long) part * GpuCubeLayout.PART_STRIDE,
                matrices, part * 16, 0x00E000B0, 0xC98EB6F2, 0, ids, 0.0625f);
            for (int cube = 0; cube < geometry.length; cube++) {
                memPutInt(reference, part);
                memPutInt(reference + Integer.BYTES, firstCube + cube);
                reference += GpuCubeLayout.REFERENCE_STRIDE;
            }
        }
        return parts.getLong(0) ^ parts.getLong(parts.limit() - Long.BYTES)
            ^ references.getLong(references.limit() - Long.BYTES);
    }

    @TearDown(Level.Trial)
    public void release() {
        MemoryUtilities.memFree(expanded);
        MemoryUtilities.memFree(parts);
        MemoryUtilities.memFree(references);
        descriptions.destroy();
    }
}
