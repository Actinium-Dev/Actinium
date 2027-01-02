package com.gtnewhorizons.angelica.spirv.patch;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.spirv.link.BindingAssignment;
import com.gtnewhorizons.angelica.spirv.link.BindingPolicy;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

public final class SpirvPatcher {

    private static final Logger LOG = LogManager.getLogger("Actinium-SPIRV");

    private static final int NO_LOCATION = Integer.MIN_VALUE;

    private SpirvPatcher() {}

    public static <M> M remap(ByteBuffer spirv, BindingPolicy<M> policy, int glShaderType) {
        policy.prepareModule(spirv);
        final BindingAssignment<M> assignment = SpirvReflector.withSpvc(spirv, null, (compiler, resources, stack) -> {
            if (glShaderType == GL20.GL_FRAGMENT_SHADER && !policy.preserveDeclarations()) {
                final IntOpenHashSet inactive = new IntOpenHashSet();
                SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, stack, (index, input) -> inactive.add(input.id()));
                if (!inactive.isEmpty()) {
                    inactive.removeAll(SpirvReflector.activeStageInputs(compiler, stack));
                    if (!inactive.isEmpty()) removeInactiveInputs(spirv, Spv.SpvExecutionModelFragment, inactive);
                }
            }
            return policy.assign(compiler, resources, stack, glShaderType);
        });
        if (assignment == null) return policy.emptyMap();
        if (!assignment.newSet().isEmpty()) {
            patchBindings(spirv, assignment.newSet(), assignment.newBinding());
        }
        return assignment.map();
    }

    /** Vulkan forbids locations on opaque uniforms and on blocks whose members already specify them. */
    public static void dropForbiddenLocations(ByteBuffer spirv) {
        final IntBuffer words = spirv.asIntBuffer();
        final IntOpenHashSet located = new IntOpenHashSet();
        final Int2IntOpenHashMap pointees = new Int2IntOpenHashMap();
        final IntOpenHashSet variables = new IntOpenHashSet();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            switch (SpirvWords.opcode(words, i)) {
                case Spv.SpvOpMemberDecorate -> {
                    if (words.get(i + 3) == Spv.SpvDecorationLocation) located.add(words.get(i + 1));
                }
                case Spv.SpvOpTypeArray -> pointees.put(words.get(i + 1), words.get(i + 2));
                case Spv.SpvOpTypePointer -> pointees.put(words.get(i + 1), words.get(i + 3));
                case Spv.SpvOpVariable -> {
                    int type = words.get(i + 1);
                    while (pointees.containsKey(type)) type = pointees.get(type);
                    if (words.get(i + 3) == Spv.SpvStorageClassUniformConstant || located.contains(type)) variables.add(words.get(i + 2));
                }
                default -> {}
            }
        }
        int end = SpirvWords.HEADER_WORDS;
        for (int i = SpirvWords.HEADER_WORDS, next; i < words.limit(); i = next) {
            next = SpirvWords.next(words, i);
            if (SpirvWords.opcode(words, i) == Spv.SpvOpDecorate && words.get(i + 2) == Spv.SpvDecorationLocation && variables.contains(words.get(i + 1))) continue;
            for (int w = i; w < next; w++) words.put(end++, words.get(w));
        }
        spirv.limit(end * Integer.BYTES);
        keepFunctionSignaturesInNames(spirv.asIntBuffer());
    }

    // Keep overloaded functions named bias or level distinct from Metal sampling parameters.
    private static void keepFunctionSignaturesInNames(IntBuffer words) {
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            if (SpirvWords.opcode(words, i) != Spv.SpvOpName) continue;
            for (int w = i + 2; w < SpirvWords.next(words, i); w++) {
                int chars = words.get(w);
                for (int shift = 0; shift < Integer.SIZE; shift += Byte.SIZE) {
                    if ((chars >>> shift & 0xFF) == '(') chars ^= ('(' ^ '_') << shift;
                }
                words.put(w, chars);
            }
        }
    }

    public static void patchBindings(ByteBuffer spirv, Int2IntOpenHashMap idToNewSet, Int2IntOpenHashMap idToNewBinding) {
        final IntBuffer words = spirv.asIntBuffer();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            if (SpirvWords.opcode(words, i) == Spv.SpvOpDecorate && SpirvWords.length(words.get(i)) >= 4) {
                final int targetId = words.get(i + 1);
                final int decoration = words.get(i + 2);
                if (decoration == Spv.SpvDecorationBinding && idToNewBinding.containsKey(targetId)) {
                    words.put(i + 3, idToNewBinding.get(targetId));
                } else if (decoration == Spv.SpvDecorationDescriptorSet && idToNewSet.containsKey(targetId)) {
                    words.put(i + 3, idToNewSet.get(targetId));
                }
            }
        }
    }

    public static void applyVaryingMatch(ByteBuffer consumerSpirv, StageReflection producer, StageReflection consumer) {
        if (producer.outputs().isEmpty() || consumer.inputs().isEmpty() || consumerSpirv == null) return;
        final Object2IntOpenHashMap<String> producerLocs = newLocationMap(producer.outputs().size());
        final Object2IntOpenHashMap<String> producerPatchLocs = newLocationMap(producer.outputs().size());
        int usedEnd = 0;
        for (StageVariable o : producer.outputs()) {
            (o.patch() ? producerPatchLocs : producerLocs).put(o.name(), o.location());
            usedEnd = Math.max(usedEnd, o.location() + o.locationCount());
        }
        final List<StageVariable> inputs = consumer.inputs();
        final int count = inputs.size();
        final int[] finalLoc = new int[count];
        final BitSet matched = new BitSet();
        for (int i = 0; i < count; i++) {
            final StageVariable in = inputs.get(i);
            finalLoc[i] = (in.patch() ? producerPatchLocs : producerLocs).getInt(in.name());
            if (finalLoc[i] != NO_LOCATION) {
                matched.set(finalLoc[i], finalLoc[i] + in.locationCount());
                usedEnd = Math.max(usedEnd, finalLoc[i] + in.locationCount());
            }
            usedEnd = Math.max(usedEnd, in.location() + in.locationCount());
        }
        int nextFree = usedEnd;
        for (int i = 0; i < count; i++) {
            if (finalLoc[i] != NO_LOCATION) continue;
            final StageVariable in = inputs.get(i);
            final int next = matched.nextSetBit(in.location());
            if (next >= 0 && next < in.location() + in.locationCount()) {
                finalLoc[i] = nextFree;
                nextFree += in.locationCount();
            } else {
                finalLoc[i] = in.location();
            }
        }
        final IntBuffer buf = consumerSpirv.asIntBuffer();
        for (int i = 0; i < count; i++) {
            final StageVariable in = inputs.get(i);
            if (finalLoc[i] == in.location()) continue;
            if (buf.get(in.binaryOffset()) != in.location()) {
                LOG.error("applyVaryingMatch: SPIR-V binary offset sanity check failed for '{}' (expected {}, got {})", in.name(), in.location(), buf.get(in.binaryOffset()));
                continue;
            }
            buf.put(in.binaryOffset(), finalLoc[i]);
        }
    }

    private static Object2IntOpenHashMap<String> newLocationMap(int expected) {
        final Object2IntOpenHashMap<String> m = new Object2IntOpenHashMap<>(expected);
        m.defaultReturnValue(NO_LOCATION);
        return m;
    }

    public static int patchAttribLocations(ByteBuffer spirv, StageReflection vs, Object2IntMap<String> bindings,
                                           int[] vecSizes, int[] baseTypes, String[] names, Object2IntMap<String> resolved) {
        final List<StageVariable> inputs = vs.inputs();
        final int[] locations = new int[inputs.size()];
        final IntArrayList unbound = new IntArrayList();
        final IntOpenHashSet inactive = new IntOpenHashSet();
        final IntBuffer words = spirv.asIntBuffer();
        int occupied = 0;
        long required = 0;
        for (StageVariable input : inputs) required += input.attributeSlots();
        for (int i = 0; i < inputs.size(); i++) {
            final StageVariable input = inputs.get(i);
            if (input.attributeSlots() == 0) {
                inactive.add(words.get(input.binaryOffset() - 2));
                continue;
            }
            final int location = input.explicit() ? input.location() : bindings.getOrDefault(GlslVulkanPreprocess.sourceName(input.name()), -1);
            if (location == -1) {
                unbound.add(i);
                continue;
            }
            final int mask = slotMask(location, input.attributeSlots(), vecSizes.length);
            if (mask == 0 || (occupied & mask) != 0) throw vertexLayoutError(inputs, bindings, required, vecSizes.length);
            occupied |= mask;
            locations[i] = location;
        }
        if (required > vecSizes.length || !unbound.isEmpty()
            && !placeVertexInputs(inputs, unbound, 0, occupied, vecSizes.length, locations, new IntOpenHashSet())) {
            throw vertexLayoutError(inputs, bindings, required, vecSizes.length);
        }

        Arrays.fill(vecSizes, 0);
        Arrays.fill(baseTypes, 0);
        if (names != null) Arrays.fill(names, null);
        int mask = 0;
        for (int i = 0; i < inputs.size(); i++) {
            final StageVariable input = inputs.get(i);
            if (input.attributeSlots() == 0) continue;
            final int location = locations[i];
            final int end = location + input.attributeSlots();
            words.put(input.binaryOffset(), location);
            if (resolved != null) resolved.put(GlslVulkanPreprocess.sourceName(input.name()), location);
            mask |= slotMask(location, input.attributeSlots(), vecSizes.length);
            Arrays.fill(vecSizes, location, end, input.vecSize());
            Arrays.fill(baseTypes, location, end, input.baseType());
            if (names != null) Arrays.fill(names, location, end, input.name());
        }
        if (!inactive.isEmpty()) removeInactiveInputs(spirv, Spv.SpvExecutionModelVertex, inactive);
        return mask;
    }

    private static int slotMask(int location, int slots, int limit) {
        return location < 0 || slots > limit - location ? 0 : ((1 << slots) - 1) << location;
    }

    private static boolean placeVertexInputs(List<StageVariable> inputs, IntArrayList unbound, int next, int occupied,
                                             int limit, int[] locations, IntOpenHashSet visited) {
        if (next == unbound.size()) return true;
        if (!visited.add(occupied)) return false;
        final int index = unbound.getInt(next);
        final StageVariable input = inputs.get(index);
        for (int candidate = -1; candidate <= limit - input.attributeSlots(); candidate++) {
            final int location = candidate < 0 ? input.location() : candidate;
            if (candidate >= 0 && location == input.location()) continue;
            final int mask = slotMask(location, input.attributeSlots(), limit);
            if (mask == 0 || (occupied & mask) != 0) continue;
            locations[index] = location;
            if (placeVertexInputs(inputs, unbound, next + 1, occupied | mask, limit, locations, visited)) return true;
        }
        return false;
    }

    private static IllegalArgumentException vertexLayoutError(List<StageVariable> inputs, Object2IntMap<String> bindings, long required, int limit) {
        final List<String> active = new ArrayList<>();
        for (StageVariable input : inputs) {
            if (input.attributeSlots() == 0) continue;
            final String name = GlslVulkanPreprocess.sourceName(input.name());
            final int location = input.explicit() ? input.location() : bindings.getOrDefault(name, -1);
            active.add(name + "[" + input.attributeSlots() + "]" + (location < 0 ? "" : " at " + location));
        }
        return new IllegalArgumentException("Cannot place active vertex inputs " + active + " (" + required + " slots required, " + limit + " available)");
    }

    // Inactive names can claim a live varying's location. SPIRV-Cross also emits HLSL inputs
    // for declarations outside OpEntryPoint, shifting TEXCOORD and SV_Position registers.
    private static void removeInactiveInputs(ByteBuffer spirv, int executionModel, IntOpenHashSet inactive) {
        final IntBuffer words = spirv.asIntBuffer();
        int offset = SpirvWords.HEADER_WORDS;
        while (offset < words.limit()) {
            if (SpirvWords.opcode(words, offset) == Spv.SpvOpEntryPoint && words.get(offset + 1) == executionModel) break;
            offset = SpirvWords.next(words, offset);
        }
        if (offset == words.limit()) throw new IllegalArgumentException("Missing SPIR-V entry point for execution model " + executionModel);

        int end = SpirvWords.next(words, offset);
        int nameEnd = offset + 3;
        while ((words.get(nameEnd) & 0xff000000) != 0) nameEnd++;
        int dest = nameEnd + 1;
        for (int i = dest; i < end; i++) {
            final int id = words.get(i);
            if (!inactive.contains(id)) words.put(dest++, id);
        }
        words.put(offset, ((dest - offset) << 16) | Spv.SpvOpEntryPoint);

        offset = end;
        while (offset < words.limit()) {
            int op = SpirvWords.opcode(words, offset);
            if (op == Spv.SpvOpFunction) break;
            end = SpirvWords.next(words, offset);
            boolean remove = switch (op) {
                case Spv.SpvOpName, Spv.SpvOpDecorate, Spv.SpvOpDecorateId, Spv.SpvOpDecorateString ->
                    inactive.contains(words.get(offset + 1));
                case Spv.SpvOpVariable -> inactive.contains(words.get(offset + 2));
                default -> false;
            };
            if (!remove) {
                for (int i = offset; i < end; i++) words.put(dest++, words.get(i));
            }
            offset = end;
        }
        words.position(dest).put(words.slice(offset, words.limit() - offset));
        spirv.limit(spirv.position() + words.position() * Integer.BYTES);
    }


    public static boolean usesImageAtomics(ByteBuffer spirv) {
        final IntBuffer w = spirv.asIntBuffer();
        for (int i = SpirvWords.HEADER_WORDS; i < w.limit(); i = SpirvWords.next(w, i)) {
            if (SpirvWords.opcode(w, i) == Spv.SpvOpImageTexelPointer) return true;
        }
        return false;
    }

    public static int[] parseLocalSize(ByteBuffer spirv) {
        final IntBuffer w = spirv.asIntBuffer();
        int lx = 1, ly = 1, lz = 1;
        boolean foundLiteral = false;
        boolean sawExecutionModeId = false;
        for (int i = SpirvWords.HEADER_WORDS; i < w.limit(); i = SpirvWords.next(w, i)) {
            final int word0 = w.get(i);
            final int opcode = word0 & 0xFFFF;
            final int instrLen = word0 >>> 16;
            if (opcode == Spv.SpvOpExecutionMode && instrLen >= 6) {
                final int mode = w.get(i + 2);
                if (mode == Spv.SpvExecutionModeLocalSize) {
                    lx = w.get(i + 3);
                    ly = w.get(i + 4);
                    lz = w.get(i + 5);
                    foundLiteral = true;
                }
            } else if (opcode == Spv.SpvOpExecutionModeId) {
                sawExecutionModeId = true;
            }
        }
        if (!foundLiteral && sawExecutionModeId) {
            LOG.warn("SPIR-V uses OpExecutionModeId (spec-constant LocalSizeId); falling back to {{1,1,1}} - not supported by parseLocalSize");
        }
        return new int[] { lx, ly, lz };
    }
}
