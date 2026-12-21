package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

/** Keeps the comparison LOD in a typed function parameter across SPIRV-Cross's LevelZero lowering. */
final class ComparisonLod implements AutoCloseable {
    private record Types(int result, int image, int coord) {}
    private record Operation(Types types, int opcode, int offset) {}
    private record Helper(int function, int lod) {}
    private final Map<Operation, Helper> helpers = new HashMap<>();
    private final Map<Types, Integer> signatures = new HashMap<>();
    private final IntArrayList declarations = new IntArrayList();
    private final IntArrayList functions = new IntArrayList();
    private final Map<Integer, Helper> calls = new HashMap<>();
    private int next;
    private ByteBuffer transformed;

    ComparisonLod(ByteBuffer spirv) {
        IntBuffer w = spirv.asIntBuffer();
        next = w.get(3);
        int[] type = new int[next];
        boolean[] types = new boolean[next];
        boolean[] zero = new boolean[next];
        int firstFunction = -1;
        for (int o = 5; o < w.limit(); o += w.get(o) >>> 16) {
            int op = w.get(o) & 0xffff;
            int n = w.get(o) >>> 16;
            if (op >= Spv.SpvOpTypeVoid && op <= Spv.SpvOpTypeForwardPointer) {
                int id = w.get(o + 1);
                types[id] = true;
                if (op == Spv.SpvOpTypeFunction && n == 7 && w.get(o + 2) == w.get(o + 5) && w.get(o + 2) == w.get(o + 6))
                    signatures.put(new Types(w.get(o + 2), w.get(o + 3), w.get(o + 4)), id);
                continue;
            }
            if (n >= 3 && w.get(o + 1) > 0 && w.get(o + 1) < types.length && types[w.get(o + 1)]
                && w.get(o + 2) > 0 && w.get(o + 2) < type.length) type[w.get(o + 2)] = w.get(o + 1);
            if (op == Spv.SpvOpConstantNull || op == Spv.SpvOpConstant && n == 4 && w.get(o + 3) == 0)
                zero[w.get(o + 2)] = true;
            if (op == Spv.SpvOpFunction && firstFunction < 0) firstFunction = o;
            if (op != Spv.SpvOpImageSampleDrefExplicitLod && op != Spv.SpvOpImageSampleProjDrefExplicitLod) continue;
            int flags = w.get(o + 6);
            if ((flags & Spv.SpvImageOperandsLodMask) == 0 || zero[w.get(o + 7)]) continue;
            if ((flags & ~(Spv.SpvImageOperandsLodMask | Spv.SpvImageOperandsConstOffsetMask)) != 0)
                throw new IllegalArgumentException("Unsupported comparison LOD image operands 0x" + Integer.toHexString(flags));
            Types signature = new Types(w.get(o + 1), type[w.get(o + 3)], type[w.get(o + 4)]);
            Operation shape = new Operation(signature, op, n > 8 ? w.get(o + 8) : 0);
            calls.put(o, helpers.computeIfAbsent(shape, this::addHelper));
        }
        if (calls.isEmpty()) return;
        IntArrayList out = new IntArrayList(w.limit() + declarations.size() + functions.size());
        for (int i = 0; i < 5; i++) out.add(w.get(i));
        for (int o = 5; o < w.limit(); o += w.get(o) >>> 16) {
            if (o == firstFunction) out.addAll(declarations);
            Helper helper = calls.get(o);
            if (helper == null) {
                int end = o + (w.get(o) >>> 16);
                for (int i = o; i < end; i++) out.add(w.get(i));
            } else {
                emit(out, Spv.SpvOpFunctionCall, w.get(o + 1), w.get(o + 2), helper.function, w.get(o + 3),
                    w.get(o + 4), w.get(o + 5), w.get(o + 7));
            }
        }
        out.addAll(functions);
        out.set(3, next);
        transformed = MemoryUtilities.memAlloc(out.size() * Integer.BYTES);
        transformed.asIntBuffer().put(out.elements(), 0, out.size());
    }

    private Helper addHelper(Operation shape) {
        Types t = shape.types;
        int signature = signatures.computeIfAbsent(t, key -> {
            int id = next++;
            emit(declarations, Spv.SpvOpTypeFunction, id, t.result, t.image, t.coord, t.result, t.result);
            return id;
        });
        int fn = next++, image = next++, coord = next++, ref = next++, lod = next++, label = next++, value = next++;
        emit(functions, Spv.SpvOpFunction, t.result, fn, 0, signature);
        emit(functions, Spv.SpvOpFunctionParameter, t.image, image);
        emit(functions, Spv.SpvOpFunctionParameter, t.coord, coord);
        emit(functions, Spv.SpvOpFunctionParameter, t.result, ref);
        emit(functions, Spv.SpvOpFunctionParameter, t.result, lod);
        emit(functions, Spv.SpvOpLabel, label);
        if (shape.offset == 0) {
            emit(functions, shape.opcode, t.result, value, image, coord, ref, Spv.SpvImageOperandsLodMask, lod);
        } else {
            emit(functions, shape.opcode, t.result, value, image, coord, ref,
                Spv.SpvImageOperandsLodMask | Spv.SpvImageOperandsConstOffsetMask, lod, shape.offset);
        }
        emit(functions, Spv.SpvOpReturnValue, value);
        emit(functions, Spv.SpvOpFunctionEnd);
        return new Helper(fn, lod);
    }

    private static void emit(IntArrayList out, int op, int... operands) {
        out.add((operands.length + 1) << 16 | op);
        out.addElements(out.size(), operands);
    }

    boolean requiresDxil() { return !helpers.isEmpty(); }
    ByteBuffer module(ByteBuffer original) { return transformed == null ? original : transformed; }

    void nameHelpers(long compiler) {
        for (Helper helper : helpers.values()) {
            Spvc.spvc_compiler_set_name(compiler, helper.function, "actiniumCmpLod" + helper.function);
            Spvc.spvc_compiler_set_name(compiler, helper.lod, "actiniumLevel" + helper.lod);
        }
    }

    String restoreLod(long compiler, String hlsl) {
        for (Helper helper : helpers.values()) {
            String function = Spvc.spvc_compiler_get_name(compiler, helper.function);
            String level = Spvc.spvc_compiler_get_name(compiler, helper.lod);
            int begin = hlsl.indexOf("float " + function + "(");
            int body = hlsl.indexOf('{', begin);
            int end = hlsl.indexOf('}', body);
            String method = ".SampleCmpLevelZero(";
            int call = hlsl.indexOf(method, body);
            if (begin < 0 || call < 0 || call >= end)
                throw new IllegalStateException("Missing comparison instruction in generated HLSL function " + function);
            int insert = call + method.length();
            int nesting = 0, separators = 0;
            for (; insert < end; insert++) {
                char c = hlsl.charAt(insert);
                if (c == '(') nesting++;
                if (c == ')' && nesting-- == 0) break;
                if (c == ',' && nesting == 0 && ++separators == 3) break;
            }
            if (insert >= end || separators < 2) throw new IllegalStateException("Malformed comparison instruction in " + function);
            hlsl = hlsl.substring(0, call) + ".SampleCmpLevel(" + hlsl.substring(call + method.length(), insert)
                + ", " + level + hlsl.substring(insert);
        }
        return hlsl;
    }

    @Override public void close() {
        if (transformed != null) MemoryUtilities.memFree(transformed);
    }
}
