package com.dhj.actinium.benchmark;

import com.gtnewhorizons.angelica.glsm.numeric.NumericKernels;
import com.gtnewhorizons.angelica.glsm.numeric.NumericBuffer;
import com.gtnewhorizons.angelica.glsm.numeric.PixelKernel;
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
import org.openjdk.jmh.annotations.Warmup;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.TimeUnit;

/** Includes strided input traversal, conversion and contiguous native output in each measurement. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
public class PixelKernelBenchmark {
    @Param({"17", "64", "257", "1024"})
    public int width;

    @Param({"swap", "alpha", "luminance", "luminanceAlpha", "rgb10a2", "copy"})
    public String conversion;

    @Param({"0", "12"})
    public int padding;

    private PixelKernel kernel;
    private ByteBuffer source;
    private ByteBuffer destination;
    private final NumericBuffer sourceView = NumericKernels.buffer();
    private final NumericBuffer destinationView = NumericKernels.buffer();
    private int sourceStride;
    private int outputEnd;
    private int operation;

    @Setup(Level.Trial)
    public void prepare() {
        kernel = NumericKernels.pixels();
        operation = switch (conversion) {
            case "swap" -> 0;
            case "alpha" -> 1;
            case "luminance" -> 2;
            case "luminanceAlpha" -> 3;
            case "rgb10a2" -> 4;
            case "copy" -> 5;
            default -> throw new IllegalArgumentException("Unknown pixel conversion: " + conversion);
        };
        int channels = switch (operation) {
            case 1, 2 -> 1;
            case 3 -> 2;
            default -> 4;
        };
        sourceStride = width * channels + padding;
        source = ByteBuffer.allocateDirect(16 + width * sourceStride).order(ByteOrder.nativeOrder());
        for (int i = 16; i < source.capacity(); i++) source.put(i, (byte) (i * 37 + i / 17));
        source.position(16);
        outputEnd = 16 + width * width * 4;
        destination = ByteBuffer.allocateDirect(outputEnd + 16).order(ByteOrder.nativeOrder());
        destination.position(16).limit(outputEnd);
        sourceView.bind(source);
        destinationView.bind(destination);
        System.out.println("numeric-benchmark vector=" + NumericKernels.isVectorized()
            + " vectorBits=" + NumericKernels.vectorBits() + " width=" + width
            + " conversion=" + conversion + " padding=" + padding);
    }

    @Benchmark
    public long convertAndWrite() {
        sourceView.bind(source);
        destinationView.bind(destination);
        return convert();
    }

    /** Includes the source-wrapper replacement seen in typed-buffer upload adapters. */
    @Benchmark
    public long replaceSourceViewAndWrite() {
        sourceView.bind(source.duplicate());
        destinationView.bind(destination);
        return convert();
    }

    private long convert() {
        switch (operation) {
            case 0 -> kernel.swapRedBlue(sourceView, 16, sourceStride, destinationView, 16, width, width);
            case 1 -> kernel.expandRgba(sourceView, 16, sourceStride, destinationView, 16, width, width, 1, true);
            case 2 -> kernel.expandRgba(sourceView, 16, sourceStride, destinationView, 16, width, width, 1, false);
            case 3 -> kernel.expandRgba(sourceView, 16, sourceStride, destinationView, 16, width, width, 2, false);
            case 4 -> kernel.packRgb10A2(sourceView, 16, sourceStride, destinationView, 16, width, width, true);
            case 5 -> kernel.copyRows(sourceView, 16, sourceStride, destinationView, 16, width * 4, width);
            default -> throw new IllegalStateException("Unknown pixel operation: " + operation);
        }
        return destination.getLong(16) ^ destination.getLong(outputEnd - Long.BYTES);
    }
}
