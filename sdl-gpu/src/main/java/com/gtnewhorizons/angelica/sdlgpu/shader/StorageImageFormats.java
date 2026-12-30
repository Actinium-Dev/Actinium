package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.spirv.reflect.SpvImageFormatMap;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.SPV;
import org.lwjgl.util.shaderc.SPVDiagnostic;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/** Resolves compute image parameters to concrete formats and stores RGB10_A2UI in SDL's RGBA16_UINT. */
final class StorageImageFormats {
    private static final int GLSL_STD_450_U_MIN = 38;

    private StorageImageFormats() {}

    record AliasType(int pointer, int components, int zero, int one) {
        int next() {
            return components == 4 ? pointer + 1 : one + 1;
        }

        // SPIRV-Cross replicates the final channel of a narrow HLSL RWTexture. GL supplies zero RGB and unit alpha.
        int read(IntArrayList out, IntBuffer words, int fetch, int image) {
            int type = words.get(fetch + 1);
            int result = words.get(fetch + 2);
            int next = image + 1;
            int value = components == 4 ? result : next++;
            out.addElements(out.size(), new int[]{5 << 16 | Spv.SpvOpImageRead, type, value, image, words.get(fetch + 4)});
            for (int c = components; c < 4; c++) {
                int id = c == 3 ? result : next++;
                out.addElements(out.size(), new int[]{6 << 16 | Spv.SpvOpCompositeInsert, type, id, c == 3 ? one : zero, value, c});
                value = id;
            }
            return next;
        }
    }

    /** Multiple storage variables can share one Unknown type while using different bound formats. */
    static AliasType declareAlias(IntBuffer words, IntArrayList out, int type, int format, int id) {
        int start = out.size();
        int end = SpirvWords.next(words, type);
        for (int i = type; i < end; i++) out.add(words.get(i));
        out.set(start + 1, id);
        out.set(start + 8, format);
        out.add(4 << 16 | Spv.SpvOpTypePointer);
        out.add(id + 1);
        out.add(Spv.SpvStorageClassUniformConstant);
        out.add(id);
        int components = SpvImageFormatMap.components(format);
        if (components == 4) return new AliasType(id + 1, components, 0, 0);
        int scalar = words.get(type + 2);
        int one = format < Spv.SpvImageFormatRgba32i ? Float.floatToIntBits(1f) : 1;
        out.addElements(out.size(), new int[]{3 << 16 | Spv.SpvOpConstantNull, scalar, id + 2,
            4 << 16 | Spv.SpvOpConstant, scalar, id + 3, one});
        return new AliasType(id + 1, components, id + 2, id + 3);
    }

    static ByteBuffer resolveAliases(IntBuffer words, int[] formats) {
        boolean packed = false;
        for (int format : formats) packed |= format == Spv.SpvImageFormatRgb10a2ui;
        return IntegerSampledImages.transform(words, false,
            packed ? StorageImageFormats::rewritePacked : StorageImageFormats::validatedCopy,
            "--merge-return", "--inline-entry-points-exhaustive", "--eliminate-dead-functions",
            "--fix-storage-class", "--remove-duplicates");
    }

    static ByteBuffer lower(ByteBuffer module, int[] formats) {
        if (formats.length == 0) return module;
        boolean packed = false;
        for (int format : formats) {
            if (format == GL33.GL_RGB10_A2UI) {
                packed = true;
                break;
            }
        }
        var words = module.asIntBuffer();
        if (hasFormatlessImageParameter(words)) {
            // glslang gives writeonly parameters an Unknown format. After inlining, fix-storage-class
            // rebuilds each OpAccessChain and OpLoad type from the concrete image at that call site.
            return IntegerSampledImages.transform(words, false,
                packed ? StorageImageFormats::rewritePacked : StorageImageFormats::validatedCopy,
                "--merge-return", "--inline-entry-points-exhaustive", "--eliminate-dead-functions", "--fix-storage-class");
        }
        return packed ? rewritePacked(words) : module;
    }

    private static boolean hasFormatlessImageParameter(IntBuffer words) {
        boolean[] formatless = null;
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            switch (SpirvWords.opcode(words, i)) {
                case Spv.SpvOpTypeImage -> {
                    if (words.get(i + 7) != 2 || words.get(i + 8) != Spv.SpvImageFormatUnknown) continue;
                    if (formatless == null) formatless = new boolean[words.get(SpirvWords.BOUND_WORD)];
                    formatless[words.get(i + 1)] = true;
                }
                case Spv.SpvOpTypePointer -> {
                    if (formatless != null) formatless[words.get(i + 1)] = formatless[words.get(i + 3)];
                }
                case Spv.SpvOpTypeArray, Spv.SpvOpTypeRuntimeArray -> {
                    if (formatless != null) formatless[words.get(i + 1)] = formatless[words.get(i + 2)];
                }
                case Spv.SpvOpTypeFunction -> {
                    if (formatless == null) continue;
                    int end = SpirvWords.next(words, i);
                    for (int param = i + 3; param < end; ++param) {
                        if (formatless[words.get(param)]) return true;
                    }
                }
                case Spv.SpvOpFunction -> { return false; }
            }
        }
        return false;
    }

    private static ByteBuffer rewritePacked(IntBuffer words) {
        int bound = words.get(SpirvWords.BOUND_WORD);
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
                case Spv.SpvOpTypeImage -> packed[words.get(i + 1)] = words.get(i + 8) == Spv.SpvImageFormatRgb10a2ui;
                case Spv.SpvOpLoad, Spv.SpvOpCopyObject -> packed[words.get(i + 2)] = packed[words.get(i + 1)];
                case Spv.SpvOpImageWrite -> {
                    if (packed[words.get(i + 1)]) stores++;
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
                boolean clamp = op == Spv.SpvOpImageWrite && packed[words.get(i + 1)];
                if (clamp) {
                    out.put(7 << 16 | Spv.SpvOpExtInst).put(uint4).put(next++).put(glsl).put(GLSL_STD_450_U_MIN)
                        .put(words.get(i + 3)).put(limit);
                }
                int offset = out.position();
                out.put(words.slice(i, SpirvWords.length(words.get(i))));
                if (clamp) out.put(offset + 3, next - 1);
                if (op == Spv.SpvOpTypeImage && packed[words.get(i + 1)]) out.put(offset + 8, Spv.SpvImageFormatRgba16ui);
            }
            out.put(SpirvWords.BOUND_WORD, next);
            // RGB10_A2UI and RGBA16UI can now declare the same non-aggregate type.
            return IntegerSampledImages.transform(out.flip(), false, StorageImageFormats::validatedCopy, "--remove-duplicates");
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
                    throw new IllegalArgumentException("Invalid compute image formats: "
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
