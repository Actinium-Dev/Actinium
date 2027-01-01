package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.SPV;
import org.lwjgl.util.shaderc.SPVBinary;
import org.lwjgl.util.shaderc.SPVMessageConsumer;
import org.lwjgl.util.shaderc.SPVOptimizer;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.function.Function;

/** SDL exposes integer images through read-only texture slots. Their GL sampler stays at its original binding. */
public final class IntegerSampledImages {
    private IntegerSampledImages() {}

    public static int bindings(ByteBuffer module) {
        IntBuffer words = module.asIntBuffer();
        boolean[] integer = new boolean[words.get(3)];
        boolean[] combined = new boolean[integer.length];
        int[] binding = new int[integer.length];
        int mask = 0;
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            switch (words.get(o) & 0xffff) {
                case Spv.SpvOpDecorate -> {
                    if (words.get(o + 2) == Spv.SpvDecorationBinding) binding[words.get(o + 1)] = words.get(o + 3);
                }
                case Spv.SpvOpTypeInt -> integer[words.get(o + 1)] = true;
                case Spv.SpvOpTypeImage -> integer[words.get(o + 1)] = words.get(o + 7) == 1 && integer[words.get(o + 2)];
                case Spv.SpvOpTypeSampledImage -> combined[words.get(o + 1)] = integer[words.get(o + 2)];
                case Spv.SpvOpTypeArray, Spv.SpvOpTypeRuntimeArray -> combined[words.get(o + 1)] = combined[words.get(o + 2)];
                case Spv.SpvOpTypePointer -> combined[words.get(o + 1)] = combined[words.get(o + 3)];
                case Spv.SpvOpVariable -> {
                    if (words.get(o + 3) == Spv.SpvStorageClassUniformConstant && combined[words.get(o + 1)]) {
                        int slot = binding[words.get(o + 2)];
                        if (slot < Integer.SIZE) mask |= 1 << slot;
                    }
                }
            }
        }
        return mask;
    }

    public static int signedBindings(ByteBuffer module) {
        IntBuffer words = module.asIntBuffer();
        boolean[] integer = new boolean[words.get(3)];
        boolean[] signed = new boolean[integer.length];
        boolean[] combined = new boolean[integer.length];
        boolean[] combinedSigned = new boolean[integer.length];
        int[] binding = new int[integer.length];
        int mask = 0;
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            switch (words.get(o) & 0xffff) {
                case Spv.SpvOpDecorate -> {
                    if (words.get(o + 2) == Spv.SpvDecorationBinding) binding[words.get(o + 1)] = words.get(o + 3);
                }
                case Spv.SpvOpTypeInt -> {
                    integer[words.get(o + 1)] = true;
                    signed[words.get(o + 1)] = words.get(o + 3) != 0;
                }
                case Spv.SpvOpTypeImage -> {
                    int id = words.get(o + 1);
                    int sampled = words.get(o + 2);
                    integer[id] = words.get(o + 7) == 1 && integer[sampled];
                    signed[id] = signed[sampled];
                }
                case Spv.SpvOpTypeSampledImage -> {
                    int id = words.get(o + 1);
                    int image = words.get(o + 2);
                    combined[id] = integer[image];
                    combinedSigned[id] = signed[image];
                }
                case Spv.SpvOpTypeArray, Spv.SpvOpTypeRuntimeArray -> {
                    int id = words.get(o + 1);
                    int element = words.get(o + 2);
                    combined[id] = combined[element];
                    combinedSigned[id] = combinedSigned[element];
                }
                case Spv.SpvOpTypePointer -> {
                    int id = words.get(o + 1);
                    int pointee = words.get(o + 3);
                    combined[id] = combined[pointee];
                    combinedSigned[id] = combinedSigned[pointee];
                }
                case Spv.SpvOpVariable -> {
                    int id = words.get(o + 2);
                    if (words.get(o + 3) == Spv.SpvStorageClassUniformConstant && combined[words.get(o + 1)]) {
                        int slot = binding[id];
                        if (slot < Integer.SIZE && combinedSigned[words.get(o + 1)]) mask |= 1 << slot;
                    }
                }
            }
        }
        return mask;
    }

    /** Only filtered integer operations need advanced D3D texture instructions. Loads and size queries use SM 5.1. */
    public static boolean requiresAdvancedSampling(ByteBuffer module) {
        IntBuffer words = module.asIntBuffer();
        boolean[] integer = new boolean[words.get(3)];
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            int op = words.get(o) & 0xffff;
            if (op == Spv.SpvOpTypeInt) integer[words.get(o + 1)] = true;
            if (op == Spv.SpvOpTypeVector) integer[words.get(o + 1)] = integer[words.get(o + 2)];
            if (op >= Spv.SpvOpImageSampleImplicitLod && op <= Spv.SpvOpImageSampleProjDrefExplicitLod
                && integer[words.get(o + 1)]) return true;
        }
        return false;
    }

    static ByteBuffer split(ByteBuffer module, int mask, int resourceSet, int firstStorageBinding) {
        if (mask == 0) return module;
        return transform(module.asIntBuffer(), true, words -> {
            ByteBuffer copy = MemoryUtilities.memAlloc(words.remaining() * Integer.BYTES);
            IntBuffer output = copy.asIntBuffer();
            copyWithResourceTypesFirst(words, output);
            moveImages(output, mask, resourceSet, firstStorageBinding);
            return copy;
        }, "--split-combined-image-sampler");
    }

    static ByteBuffer transform(IntBuffer input, boolean validateInput, Function<IntBuffer, ByteBuffer> emit, String... passes) {
        long optimizer = SPVOptimizer.spvOptimizerCreate(optimizerEnvironment(input));
        long options = SPV.spvOptimizerOptionsCreate();
        var errors = new StringBuilder();
        try (MemoryStack stack = MemoryStack.stackPush();
             var consumer = SPVMessageConsumer.create((level, source, position, message) -> {
                 if (message != 0L) {
                     if (!errors.isEmpty()) errors.append('\n');
                     errors.append(MemoryUtilities.memUTF8(message));
                 }
             })) {
            SPVOptimizer.spvOptimizerSetMessageConsumer(optimizer, consumer);
            SPV.spvOptimizerOptionsSetRunValidator(options, validateInput);
            for (String pass : passes) {
                if (!SPVOptimizer.spvOptimizerRegisterPassFromFlag(optimizer, pass))
                    throw new IllegalStateException("SPIRV-Tools cannot register " + pass);
            }
            var result = stack.callocPointer(1);
            int status = SPVOptimizer.spvOptimizerRun(optimizer, input, result, options);
            if (status != SPV.SPV_SUCCESS) {
                throw new IllegalArgumentException("SPIRV-Tools failed to apply " + String.join(" ", passes) + " (" + status + "): " + errors);
            }
            var binary = SPVBinary.create(result.get(0));
            try {
                return emit.apply(binary.code());
            } finally {
                SPV.spvBinaryDestroy(binary);
            }
        } finally {
            SPV.spvOptimizerOptionsDestroy(options);
            SPVOptimizer.spvOptimizerDestroy(optimizer);
        }
    }

    static int optimizerEnvironment(IntBuffer module) {
        int version = module.get(1);
        if ((version & 0x00ff0000) != 0x00010000) {
            throw new IllegalArgumentException("Unsupported SPIR-V version 0x" + Integer.toHexString(version));
        }
        int minor = version >>> 8 & 0xff;
        return switch (minor) {
            case 0 -> SPV.SPV_ENV_VULKAN_1_0;
            case 1, 2, 3 -> SPV.SPV_ENV_VULKAN_1_1;
            case 4 -> SPV.SPV_ENV_VULKAN_1_1_SPIRV_1_4;
            case 5 -> SPV.SPV_ENV_VULKAN_1_2;
            case 6 -> SPV.SPV_ENV_VULKAN_1_3;
            default -> throw new IllegalArgumentException("Unsupported SPIR-V version 1." + minor);
        };
    }

    /** The split pass can reuse a pointer declared after the combined sampler it replaces. */
    private static void copyWithResourceTypesFirst(IntBuffer words, IntBuffer output) {
        int firstFunction = 5;
        while ((words.get(firstFunction) & 0xffff) != Spv.SpvOpFunction) {
            firstFunction += words.get(firstFunction) >>> 16;
        }
        output.put(words.slice(0, 5));
        for (boolean resources : new boolean[]{false, true}) {
            for (int offset = 5; offset < firstFunction; ) {
                int instruction = words.get(offset);
                int length = instruction >>> 16;
                boolean resource = (instruction & 0xffff) == Spv.SpvOpVariable
                    && words.get(offset + 3) == Spv.SpvStorageClassUniformConstant;
                if (resource == resources) output.put(words.slice(offset, length));
                offset += length;
            }
        }
        output.put(words.slice(firstFunction, words.limit() - firstFunction));
        output.flip();
    }

    private static void moveImages(IntBuffer words, int mask, int resourceSet, int firstStorageBinding) {
        int count = words.get(3);
        int[] sets = new int[count];
        int[] bindings = new int[count];
        boolean[] image = new boolean[count];
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            switch (words.get(o) & 0xffff) {
                case Spv.SpvOpDecorate -> {
                    int id = words.get(o + 1);
                    if (words.get(o + 2) == Spv.SpvDecorationBinding) bindings[id] = o + 3;
                    if (words.get(o + 2) == Spv.SpvDecorationDescriptorSet) sets[id] = words.get(o + 3);
                }
                case Spv.SpvOpTypeImage -> image[words.get(o + 1)] = true;
                case Spv.SpvOpTypeArray, Spv.SpvOpTypeRuntimeArray -> image[words.get(o + 1)] = image[words.get(o + 2)];
                case Spv.SpvOpTypePointer -> image[words.get(o + 1)] = image[words.get(o + 3)];
                case Spv.SpvOpVariable -> {
                    int id = words.get(o + 2);
                    if (sets[id] != resourceSet || bindings[id] == 0) continue;
                    int slot = words.get(bindings[id]);
                    if (slot >= firstStorageBinding) {
                        words.put(bindings[id], slot + Integer.bitCount(mask));
                    } else if (image[words.get(o + 1)] && (mask & 1 << slot) != 0) {
                        words.put(bindings[id], firstStorageBinding + Integer.bitCount(mask & ((1 << slot) - 1)));
                    }
                }
            }
        }
    }
}
