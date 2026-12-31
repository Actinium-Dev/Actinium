package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

/** SDL allocates one descriptor per binding. GL block instance arrays occupy consecutive buffer slots. */
final class StorageBufferArrays {
    private record Blocks(int[] variables, int[] dimensions) {}
    private record Access(Blocks blocks, int pointerType, int selector, IntArrayList path) {}
    private record Operation(Blocks blocks, int pointerType, int opcode, IntArrayList signature,
                             IntArrayList path, IntArrayList operands) {}

    private final IntBuffer words;
    private final int[] definitions;
    private final int[] types;
    private final BitSet storageBlocks = new BitSet();
    private final Int2ObjectOpenHashMap<Blocks> arrays = new Int2ObjectOpenHashMap<>();
    private final Int2IntOpenHashMap scalarPointers = new Int2IntOpenHashMap();
    private final Int2IntOpenHashMap directBlocks = new Int2IntOpenHashMap();
    private final Int2IntOpenHashMap nullValues = new Int2IntOpenHashMap();
    private final Int2ObjectOpenHashMap<Access> accesses = new Int2ObjectOpenHashMap<>();
    private final Map<IntArrayList, Integer> signatures = new HashMap<>();
    private final Map<Operation, Integer> functions = new HashMap<>();
    private final IntArrayList declarations = new IntArrayList();
    private final IntArrayList helpers = new IntArrayList();
    private final IntArrayList body = new IntArrayList();
    private int next;
    private int voidType;
    private int firstFunction;

    private StorageBufferArrays(IntBuffer words) {
        this.words = words;
        next = words.get(SpirvWords.BOUND_WORD);
        definitions = new int[next];
        types = new int[next];
    }

    /** Consumes the compiler-owned module and preserves the original allocation for ordinary blocks. */
    static SpirvCompiler.Result lower(SpirvCompiler.Result input) {
        if (input.spirv() == null) return input;
        IntBuffer words = input.spirv().asIntBuffer();
        if (!hasBlockArrays(words)) return input;
        ByteBuffer lowered;
        try {
            var module = new StorageBufferArrays(words);
            module.index();
            if (module.arrays.isEmpty()) return input;
            lowered = module.rewrite();
        } catch (IllegalArgumentException error) {
            MemoryUtilities.memFree(input.spirv());
            return new SpirvCompiler.Result(null, "SSBO array: " + error.getMessage(), input.dumpPath());
        } catch (RuntimeException | Error error) {
            MemoryUtilities.memFree(input.spirv());
            throw error;
        }
        MemoryUtilities.memFree(input.spirv());
        return new SpirvCompiler.Result(lowered, null, input.dumpPath());
    }

    private static boolean hasBlockArrays(IntBuffer words) {
        BitSet blocks = null;
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            switch (SpirvWords.opcode(words, i)) {
                case Spv.SpvOpDecorate -> {
                    if (words.get(i + 2) != Spv.SpvDecorationBufferBlock) continue;
                    if (blocks == null) blocks = new BitSet();
                    blocks.set(words.get(i + 1));
                }
                case Spv.SpvOpTypeArray, Spv.SpvOpTypeRuntimeArray -> {
                    if (blocks != null && blocks.get(words.get(i + 2))) return true;
                }
                case Spv.SpvOpTypePointer -> {
                    if (words.get(i + 2) == Spv.SpvStorageClassStorageBuffer) return true;
                }
                case Spv.SpvOpFunction -> { return false; }
            }
        }
        return false;
    }

    private void index() {
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            int op = SpirvWords.opcode(words, i);
            if (op >= Spv.SpvOpTypeVoid && op <= Spv.SpvOpTypeForwardPointer) {
                int id = words.get(i + 1);
                definitions[id] = i;
                if (op == Spv.SpvOpTypeVoid) voidType = id;
                if (op == Spv.SpvOpTypeFunction) signatures.put(slice(i + 2, SpirvWords.next(words, i)), id);
            } else if (op == Spv.SpvOpDecorate && words.get(i + 2) == Spv.SpvDecorationBufferBlock) {
                storageBlocks.set(words.get(i + 1));
            } else if (op == Spv.SpvOpVariable) {
                int storage = words.get(i + 3);
                if (storage == Spv.SpvStorageClassUniform || storage == Spv.SpvStorageClassStorageBuffer)
                    declare(words.get(i + 1), words.get(i + 2), storage);
            } else if (op == Spv.SpvOpFunction) {
                firstFunction = i;
                return;
            } else if (op >= Spv.SpvOpConstantTrue && op <= Spv.SpvOpSpecConstantOp) {
                int id = words.get(i + 2);
                definitions[id] = i;
                types[id] = words.get(i + 1);
            }
        }
        throw new IllegalArgumentException("missing entry point");
    }

    private void declare(int pointer, int variable, int storage) {
        int block = words.get(definitions[pointer] + 3);
        var dimensions = new IntArrayList();
        while (SpirvWords.opcode(words, definitions[block]) == Spv.SpvOpTypeArray) {
            dimensions.add(words.get(definitions[block] + 3));
            block = words.get(definitions[block] + 2);
        }
        boolean runtime = SpirvWords.opcode(words, definitions[block]) == Spv.SpvOpTypeRuntimeArray;
        if (runtime) block = words.get(definitions[block] + 2);
        if (storage != Spv.SpvStorageClassStorageBuffer && !storageBlocks.get(block)) return;
        if (runtime) throw new IllegalArgumentException("block instances need a fixed array size");
        if (dimensions.isEmpty()) return;
        int count = 1;
        for (int dimension : dimensions) {
            int size = constant(dimension);
            if (size <= 0 || size > ContextState.MAX_INDEXED_BUFFERS / count)
                throw new IllegalArgumentException("block instance count must fit in " + ContextState.MAX_INDEXED_BUFFERS + " GL slots");
            count *= size;
        }
        int[] variables = new int[count];
        variables[0] = variable;
        for (int i = 1; i < count; i++) variables[i] = next++;
        arrays.put(variable, new Blocks(variables, dimensions.toIntArray()));
        scalarPointers.put(pointer, block);
    }

    private ByteBuffer rewrite() {
        for (int i = firstFunction; i < words.limit(); i = SpirvWords.next(words, i)) {
            int op = SpirvWords.opcode(words, i);
            int end = SpirvWords.next(words, i);
            if (end - i >= 3) {
                int type = words.get(i + 1);
                if (type > 0 && type < definitions.length && definitions[type] != 0
                    && SpirvWords.opcode(words, definitions[type]) >= Spv.SpvOpTypeVoid
                    && SpirvWords.opcode(words, definitions[type]) <= Spv.SpvOpTypeForwardPointer) {
                    types[words.get(i + 2)] = type;
                }
            }
            if (op == Spv.SpvOpAccessChain || op == Spv.SpvOpInBoundsAccessChain) {
                Blocks blocks = arrays.get(words.get(i + 3));
                if (blocks != null) {
                    access(i, end, blocks);
                    continue;
                }
            }
            if (op == Spv.SpvOpLoad || op == Spv.SpvOpStore || op == Spv.SpvOpArrayLength || atomic(op)) {
                int pointer = i + (hasResult(op) ? 3 : 1);
                int id = words.get(pointer);
                if (directBlocks.containsKey(id)) {
                    append(body, i, pointer);
                    body.add(directBlocks.get(id));
                    append(body, pointer + 1, end);
                    continue;
                }
                Access access = accesses.get(id);
                if (access != null) {
                    call(i, pointer, end, op, access);
                    continue;
                }
            }
            append(body, i, end);
        }
        var globals = new IntArrayList();
        append(globals, 0, SpirvWords.HEADER_WORDS);
        for (int i = SpirvWords.HEADER_WORDS; i < firstFunction; i = SpirvWords.next(words, i)) {
            int op = SpirvWords.opcode(words, i);
            int end = SpirvWords.next(words, i);
            if (op == Spv.SpvOpName || op == Spv.SpvOpDecorate) {
                int id = words.get(i + 1);
                if (directBlocks.containsKey(id) || accesses.containsKey(id)) continue;
            }
            if (op == Spv.SpvOpTypePointer && scalarPointers.containsKey(words.get(i + 1))) {
                append(globals, i, i + 3);
                globals.add(scalarPointers.get(words.get(i + 1)));
                continue;
            }
            if (op == Spv.SpvOpVariable || op == Spv.SpvOpDecorate) {
                int target = op == Spv.SpvOpVariable ? 2 : 1;
                Blocks blocks = arrays.get(words.get(i + target));
                if (blocks != null) {
                    for (int j = 0; j < blocks.variables.length; j++) {
                        int start = globals.size();
                        append(globals, i, end);
                        globals.set(start + target, blocks.variables[j]);
                        if (op == Spv.SpvOpDecorate && words.get(i + 2) == Spv.SpvDecorationBinding) {
                            int binding = words.get(i + 3);
                            if (binding < 0 || binding > ContextState.MAX_INDEXED_BUFFERS - blocks.variables.length)
                                throw new IllegalArgumentException("binding " + binding + " with " + blocks.variables.length
                                    + " instances exceeds " + ContextState.MAX_INDEXED_BUFFERS + " GL slots");
                            globals.set(start + 3, binding + j);
                        }
                    }
                    continue;
                }
            }
            append(globals, i, end);
        }
        globals.set(SpirvWords.BOUND_WORD, next);
        int size = globals.size() + declarations.size() + body.size() + helpers.size();
        ByteBuffer module = MemoryUtilities.memAlloc(Math.multiplyExact(size, Integer.BYTES));
        var out = module.asIntBuffer();
        out.put(globals.elements(), 0, globals.size()).put(declarations.elements(), 0, declarations.size())
            .put(body.elements(), 0, body.size()).put(helpers.elements(), 0, helpers.size());
        return module;
    }

    private void access(int i, int end, Blocks blocks) {
        int type = words.get(i + 1), id = words.get(i + 2);
        int path = i + 4 + blocks.dimensions.length;
        if (path > end) throw new IllegalArgumentException("incomplete block instance index");
        int fixed = 0;
        for (int j = 0; j < blocks.dimensions.length; j++) {
            int value = constant(words.get(i + 4 + j));
            if (value < 0) {
                fixed = blocks.variables.length == 1 ? 0 : -1;
                break;
            }
            int size = constant(blocks.dimensions[j]);
            if (value >= size) throw new IllegalArgumentException("index " + value + " exceeds dimension " + size);
            fixed = fixed * size + value;
        }
        if (fixed >= 0) {
            if (path == end) {
                directBlocks.put(id, blocks.variables[fixed]);
            } else {
                body.add((4 + end - path) << 16 | SpirvWords.opcode(words, i));
                body.add(type);
                body.add(id);
                body.add(blocks.variables[fixed]);
                append(body, path, end);
            }
            return;
        }
        // Flatten in GLSL order using shaderc's SSA values, including indices with side effects.
        int uint = types[blocks.dimensions[0]], selector = 0;
        for (int j = 0; j < blocks.dimensions.length; j++) {
            int index = words.get(i + 4 + j);
            int indexType = typeOf(index);
            if (indexType != uint) {
                int convert = words.get(definitions[indexType] + 2) == 32 ? Spv.SpvOpBitcast : Spv.SpvOpUConvert;
                emit(body, convert, uint, next, index);
                index = next++;
            }
            if (j == 0) selector = index;
            else {
                int product = next++;
                emit(body, Spv.SpvOpIMul, uint, product, selector, blocks.dimensions[j]);
                selector = next++;
                emit(body, Spv.SpvOpIAdd, uint, selector, product, index);
            }
        }
        accesses.put(id, new Access(blocks, type, selector, slice(path, end)));
    }

    private void call(int i, int pointer, int end, int op, Access access) {
        int result = hasResult(op) ? words.get(i + 1) : voidType;
        var signature = new IntArrayList();
        signature.add(result);
        signature.add(types[access.blocks.dimensions[0]]);
        var arguments = new IntArrayList();
        arguments.add(access.selector);
        var path = access.path.clone();
        for (int j = 0; j < path.size(); j++) {
            int index = path.getInt(j);
            if (constant(index) < 0) path.set(j, parameter(index, signature, arguments));
        }
        var operands = slice(pointer + 1, end);
        // ArrayLength's member number and memory operands are literals. Atomic scopes and semantics stay constant IDs.
        if (op == Spv.SpvOpStore) {
            operands.set(0, parameter(operands.getInt(0), signature, arguments));
        } else if (atomic(op)) {
            int first = op == Spv.SpvOpAtomicCompareExchange || op == Spv.SpvOpAtomicCompareExchangeWeak ? 3 : 2;
            for (int j = first; j < operands.size(); j++)
                operands.set(j, parameter(operands.getInt(j), signature, arguments));
        }
        var operation = new Operation(access.blocks, access.pointerType, op, signature, path, operands);
        int function = functions.computeIfAbsent(operation, this::helper);
        body.add((4 + arguments.size()) << 16 | Spv.SpvOpFunctionCall);
        body.add(result);
        body.add(hasResult(op) ? words.get(i + 2) : next++);
        body.add(function);
        body.addAll(arguments);
    }

    private int parameter(int id, IntArrayList signature, IntArrayList arguments) {
        signature.add(typeOf(id));
        arguments.add(id);
        return -arguments.size();
    }

    /** A helper keeps the caller's loop headers and Phi predecessors intact. */
    private int helper(Operation op) {
        int signature = signatures.computeIfAbsent(op.signature, types -> {
            int id = next++;
            declarations.add((2 + types.size()) << 16 | Spv.SpvOpTypeFunction);
            declarations.add(id);
            declarations.addAll(types);
            return id;
        });
        int function = next++, result = op.signature.getInt(0);
        emit(helpers, Spv.SpvOpFunction, result, function, 0, signature);
        int firstParameter = next;
        for (int i = 1; i < op.signature.size(); i++)
            emit(helpers, Spv.SpvOpFunctionParameter, op.signature.getInt(i), next++);
        emit(helpers, Spv.SpvOpLabel, next++);
        int merge = next++;
        int[] variables = op.blocks.variables;
        emit(helpers, Spv.SpvOpSelectionMerge, merge, 0);
        helpers.add((3 + variables.length * 2) << 16 | Spv.SpvOpSwitch);
        helpers.add(firstParameter);
        helpers.add(merge);
        int firstLabel = next;
        for (int j = 0; j < variables.length; j++) {
            helpers.add(j);
            helpers.add(next++);
        }
        for (int j = 0; j < variables.length; j++) {
            emit(helpers, Spv.SpvOpLabel, firstLabel + j);
            int pointer = variables[j];
            if (!op.path.isEmpty()) {
                pointer = next++;
                helpers.add((4 + op.path.size()) << 16 | Spv.SpvOpAccessChain);
                helpers.add(op.pointerType);
                helpers.add(pointer);
                helpers.add(variables[j]);
                arguments(op.path, firstParameter);
            }
            int value = next;
            helpers.add(((hasResult(op.opcode) ? 4 : 2) + op.operands.size()) << 16 | op.opcode);
            if (hasResult(op.opcode)) {
                helpers.add(result);
                helpers.add(next++);
            }
            helpers.add(pointer);
            arguments(op.operands, firstParameter);
            if (hasResult(op.opcode)) emit(helpers, Spv.SpvOpReturnValue, value);
            else emit(helpers, Spv.SpvOpReturn);
        }
        emit(helpers, Spv.SpvOpLabel, merge);
        // HLSL requires a return even when the GL descriptor index is out of bounds.
        if (hasResult(op.opcode)) {
            int zero = nullValues.computeIfAbsent(result, type -> {
                int id = next++;
                emit(declarations, Spv.SpvOpConstantNull, type, id);
                return id;
            });
            emit(helpers, Spv.SpvOpReturnValue, zero);
        } else emit(helpers, Spv.SpvOpReturn);
        emit(helpers, Spv.SpvOpFunctionEnd);
        return function;
    }

    private void arguments(IntArrayList values, int firstParameter) {
        for (int value : values) helpers.add(value < 0 ? firstParameter - value - 1 : value);
    }

    private int typeOf(int id) {
        if (types[id] == 0) throw new IllegalArgumentException("unknown operand type for ID " + id);
        return types[id];
    }

    private int constant(int id) {
        int pos = definitions[id];
        if (pos == 0) return -1;
        if (SpirvWords.opcode(words, pos) == Spv.SpvOpConstantNull) return 0;
        return SpirvWords.opcode(words, pos) == Spv.SpvOpConstant && SpirvWords.length(words.get(pos)) == 4
            ? words.get(pos + 3) : -1;
    }

    private static boolean hasResult(int op) {
        return op != Spv.SpvOpStore && op != Spv.SpvOpAtomicStore && op != Spv.SpvOpAtomicFlagClear;
    }

    private static boolean atomic(int op) {
        return op >= Spv.SpvOpAtomicLoad && op <= Spv.SpvOpAtomicXor
            || op == Spv.SpvOpAtomicFlagTestAndSet || op == Spv.SpvOpAtomicFlagClear || op == Spv.SpvOpAtomicFAddEXT
            || op == Spv.SpvOpAtomicFMinEXT || op == Spv.SpvOpAtomicFMaxEXT;
    }

    private IntArrayList slice(int from, int end) {
        var list = new IntArrayList(end - from);
        append(list, from, end);
        return list;
    }

    private void append(IntArrayList list, int from, int end) {
        for (int j = from; j < end; j++) list.add(words.get(j));
    }

    private static void emit(IntArrayList list, int opcode, int... operands) {
        list.add((operands.length + 1) << 16 | opcode);
        list.addElements(list.size(), operands);
    }
}
