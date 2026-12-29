package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.SPV;
import org.lwjgl.util.shaderc.SPVDiagnostic;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/** Stores RGB10_A2UI in SDL's RGBA16_UINT while preserving the integer range of every image write. */
final class PackedStorageImages {
    private static final int GLSL_STD_450_U_MIN = 38;

    private PackedStorageImages() {}

    static ByteBuffer lower(ByteBuffer module, int[] formats) {
        for (int format : formats) {
            if (format != GL33.GL_RGB10_A2UI) continue;
            var words = module.asIntBuffer();
            for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
                if (SpirvWords.opcode(words, i) == Spv.SpvOpFunction) break;
                // glslang leaves writeonly image parameters untyped even when their arguments have formats.
                // Inlining exposes the actual pointer for each call before we fix the load type and validate.
                if (SpirvWords.opcode(words, i) == Spv.SpvOpTypeImage && words.get(i + 7) == 2
                        && words.get(i + 8) == Spv.SpvImageFormatUnknown) {
                    return IntegerSampledImages.transform(words, false, PackedStorageImages::rewrite,
                        "--merge-return", "--inline-entry-points-exhaustive", "--eliminate-dead-functions");
                }
            }
            return rewrite(words);
        }
        return module;
    }

    private static ByteBuffer rewrite(IntBuffer words) {
        int bound = words.get(SpirvWords.BOUND_WORD);
        int[] image = new int[bound];
        boolean[] packed = new boolean[bound];
        int uint = 0, uint4 = 0, glsl = 0, stores = 0;
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            switch (SpirvWords.opcode(words, i)) {
                case Spv.SpvOpExtInstImport -> {
                    if ("GLSL.std.450".equals(MemoryUtilities.memUTF8(MemoryUtilities.memAddress(words, i + 2))))
                        glsl = words.get(i + 1);
                }
                case Spv.SpvOpTypeInt -> {
                    if (words.get(i + 2) == 32 && words.get(i + 3) == 0) uint = words.get(i + 1);
                }
                case Spv.SpvOpTypeVector -> {
                    if (words.get(i + 2) == uint && words.get(i + 3) == 4) uint4 = words.get(i + 1);
                }
                case Spv.SpvOpTypeImage -> {
                    int type = words.get(i + 1);
                    if (words.get(i + 7) == 2) image[type] = type;
                    packed[type] = words.get(i + 8) == Spv.SpvImageFormatRgb10a2ui;
                }
                case Spv.SpvOpTypePointer -> image[words.get(i + 1)] = image[words.get(i + 3)];
                case Spv.SpvOpVariable, Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain ->
                    image[words.get(i + 2)] = image[words.get(i + 1)];
                case Spv.SpvOpLoad, Spv.SpvOpCopyObject -> image[words.get(i + 2)] = image[words.get(i + 3)];
                case Spv.SpvOpImageWrite -> {
                    if (packed[image[words.get(i + 1)]]) stores++;
                }
            }
        }
        if (stores != 0 && (uint == 0 || uint4 == 0 || glsl == 0))
            throw new IllegalStateException("RGB10_A2UI image stores require uint, uvec4 and GLSL.std.450");

        // Two scalar constants, one composite constant and a UMin before each packed store.
        int constants = stores == 0 ? 0 : 15;
        var scratch = MemoryUtilities.memAlloc((words.limit() + constants + 7 * stores) * Integer.BYTES);
        try {
            var out = scratch.asIntBuffer();
            int next = bound;
            int limit = 0;
            out.put(words.slice(0, SpirvWords.HEADER_WORDS));
            for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
                int op = SpirvWords.opcode(words, i);
                if (op == Spv.SpvOpFunction && stores != 0 && limit == 0) {
                    int rgb = next++, alpha = next++;
                    limit = next++;
                    out.put(4 << 16 | Spv.SpvOpConstant).put(uint).put(rgb).put(1023);
                    out.put(4 << 16 | Spv.SpvOpConstant).put(uint).put(alpha).put(3);
                    out.put(7 << 16 | Spv.SpvOpConstantComposite).put(uint4).put(limit).put(rgb).put(rgb).put(rgb).put(alpha);
                }
                boolean clamp = op == Spv.SpvOpImageWrite && packed[image[words.get(i + 1)]];
                if (clamp) {
                    out.put(7 << 16 | Spv.SpvOpExtInst).put(uint4).put(next++).put(glsl).put(GLSL_STD_450_U_MIN)
                        .put(words.get(i + 3)).put(limit);
                }
                int offset = out.position();
                out.put(words.slice(i, SpirvWords.length(words.get(i))));
                if (clamp) out.put(offset + 3, next - 1);
                if (op == Spv.SpvOpTypeImage && packed[words.get(i + 1)]) out.put(offset + 8, Spv.SpvImageFormatRgba16ui);
                if (op == Spv.SpvOpLoad && image[words.get(i + 2)] != 0) out.put(offset + 1, image[words.get(i + 2)]);
            }
            out.put(SpirvWords.BOUND_WORD, next);
            // RGB10_A2UI and RGBA16UI can now declare the same non-aggregate type.
            return IntegerSampledImages.transform(out.flip(), false, PackedStorageImages::validatedCopy, "--remove-duplicates");
        } finally {
            MemoryUtilities.memFree(scratch);
        }
    }

    private static ByteBuffer validatedCopy(IntBuffer words) {
        long context = SPV.spvContextCreate(IntegerSampledImages.optimizerEnvironment(words));
        try (var stack = MemoryStack.stackPush()) {
            var message = stack.callocPointer(1);
            int status = SPV.spvValidateBinary(context, words, message);
            if (status != SPV.SPV_SUCCESS) {
                var diagnostic = SPVDiagnostic.createSafe(message.get(0));
                try {
                    throw new IllegalArgumentException("Invalid RGB10_A2UI compute module: "
                        + (diagnostic == null ? status : diagnostic.errorString()));
                } finally {
                    if (diagnostic != null) SPV.spvDiagnosticDestroy(diagnostic);
                }
            }
            ByteBuffer result = MemoryUtilities.memAlloc(words.remaining() * Integer.BYTES);
            result.asIntBuffer().put(words);
            return result;
        } finally {
            SPV.spvContextDestroy(context);
        }
    }
}
