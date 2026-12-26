package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.sdlgpu.resource.TextureSamplerState;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;

/** Resource uses in the remapped compute module. Set 1 begins with writable image descriptors. */
public final class ComputeImageAccess {
    public static final int READ = 1;
    public static final int WRITE = 2;
    private static final int READ_AFTER_WRITE = 4;
    private static final int GROUP_BARRIER = 8;
    private static final int IMAGE_STORE = 16;
    private static final int NON_FINAL_STORE = 32;

    /** Image bindings that must use one storage descriptor for this dispatch. */
    public sealed interface Alias permits ReadAlias, SliceWrite {}

    /** A texel fetch and a storage descriptor refer to the same GL texture. */
    public record ReadAlias(int readBinding, int writeBinding, int writeMip) implements Alias {}

    /** A 2D store addresses one plane of an image3D bound to the same mip. */
    public record SliceWrite(int sliceBinding, int volumeBinding, int layer) implements Alias {}

    private final int[] access;
    private final int[] writeVariables;
    private final int[] imageTypes;
    private final int[] root;
    private final Int2IntOpenHashMap readBindings = new Int2IntOpenHashMap();
    private final Int2IntOpenHashMap constants = new Int2IntOpenHashMap();
    private final boolean readsDispatchInputInOneGroup;
    private final boolean samplesBeforeFinalStores;
    private boolean liveReadCompatible = true;
    private final IntOpenHashSet fetchedMips = new IntOpenHashSet();
    private final IntOpenHashSet explicitLods = new IntOpenHashSet();
    private boolean dynamicFetch;
    private boolean dynamicFilter;

    ComputeImageAccess(ByteBuffer module, int readers, int writers) {
        final IntBuffer words = module.asIntBuffer();
        final int count = words.get(3);
        access = new int[writers];
        writeVariables = new int[writers];
        imageTypes = new int[writers];
        root = new int[count];
        final Int2IntOpenHashMap sets = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap bindings = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap writable = new Int2IntOpenHashMap();
        writable.defaultReturnValue(-1);
        readBindings.defaultReturnValue(-1);
        constants.defaultReturnValue(-1);
        final int[] pointee = new int[count];
        final Int2IntOpenHashMap prohibitedAccess = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap functions = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap labels = new Int2IntOpenHashMap();
        int entry = 0;
        boolean unorderedStores = true;
        boolean oneLocalInvocation = false;
        boolean extended = false;
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            final int n = words.get(o) >>> 16;
            final int op = words.get(o) & 0xffff;
            if (op == Spv.SpvOpImageFetch) {
                if (n == 7 && words.get(o + 5) == Spv.SpvImageOperandsLodMask && constants.containsKey(words.get(o + 6)))
                    fetchedMips.add(constants.get(words.get(o + 6)));
                else dynamicFetch = true;
            } else if (op >= Spv.SpvOpImageSampleImplicitLod && op <= Spv.SpvOpImageDrefGather) {
                if (op == Spv.SpvOpImageSampleExplicitLod && n == 7 && words.get(o + 5) == Spv.SpvImageOperandsLodMask
                    && constants.containsKey(words.get(o + 6))) explicitLods.add(constants.get(words.get(o + 6)));
                else dynamicFilter = true;
            } else if (readsTexels(op) && op != Spv.SpvOpImageRead) {
                dynamicFetch = true;
                if (op == 88 || op != Spv.SpvOpImageFetch || n != 7 || words.get(o + 5) != Spv.SpvImageOperandsLodMask
                    || !constants.containsKey(words.get(o + 6))) {
                    liveReadCompatible = false;
                }
            }
            switch (op) {
                case Spv.SpvOpEntryPoint -> entry = words.get(o + 2);
                case Spv.SpvOpExecutionMode -> {
                    if (words.get(o + 2) == Spv.SpvExecutionModeLocalSize)
                        oneLocalInvocation = words.get(o + 3) == 1 && words.get(o + 4) == 1 && words.get(o + 5) == 1;
                }
                case Spv.SpvOpExtension -> extended = true;
                case Spv.SpvOpFunction -> functions.put(words.get(o + 2), o);
                case Spv.SpvOpMemoryBarrier, Spv.SpvOpControlBarrier, Spv.SpvOpImageTexelPointer -> {
                    unorderedStores = false;
                    if (op == Spv.SpvOpImageTexelPointer) note(writable, words.get(o + 3), READ | WRITE);
                }
                case Spv.SpvOpLabel -> labels.put(words.get(o + 1), o);
                case Spv.SpvOpDecorate -> {
                    int id = words.get(o + 1);
                    switch (words.get(o + 2)) {
                        case Spv.SpvDecorationDescriptorSet -> sets.put(id, words.get(o + 3));
                        case Spv.SpvDecorationBinding -> bindings.put(id, words.get(o + 3));
                        case Spv.SpvDecorationNonReadable -> prohibitedAccess.put(id, prohibitedAccess.get(id) | READ);
                        case Spv.SpvDecorationNonWritable -> prohibitedAccess.put(id, prohibitedAccess.get(id) | WRITE);
                        case Spv.SpvDecorationCoherent, Spv.SpvDecorationVolatile -> unorderedStores = false;
                    }
                }
                case Spv.SpvOpConstant -> {
                    if (n == 4) constants.put(words.get(o + 2), words.get(o + 3));
                }
                case Spv.SpvOpTypePointer -> pointee[words.get(o + 1)] = words.get(o + 3);
                case Spv.SpvOpVariable -> {
                    final int id = words.get(o + 2);
                    if (!bindings.containsKey(id) || words.get(o + 3) != Spv.SpvStorageClassUniformConstant) break;
                    final int binding = bindings.get(id);
                    root[id] = id;
                    if (sets.get(id) == 1 && binding < writers) {
                        writable.put(id, binding);
                        writeVariables[binding] = id;
                        imageTypes[binding] = pointee[words.get(o + 1)];
                    }
                    if (sets.get(id) == 0 && binding < readers) readBindings.put(id, binding);
                }
                case Spv.SpvOpLoad, Spv.SpvOpImage, Spv.SpvOpCopyObject, Spv.SpvOpAccessChain ->
                    root[words.get(o + 2)] = root[words.get(o + 3)];
                case Spv.SpvOpImageRead -> note(writable, words.get(o + 3), READ);
                case Spv.SpvOpImageWrite -> {
                    note(writable, words.get(o + 1), WRITE);
                    if (n != 4) unorderedStores = false;
                }
                case Spv.SpvOpFunctionCall -> {
                    for (int i = 4; i < n; i++) {
                        int argument = words.get(o + i);
                        note(writable, argument, (READ | WRITE) & ~prohibitedAccess.get(root[argument]));
                    }
                }
                default -> { }
            }
        }
        dynamicFetch |= extended;
        int effects = writers == 0 || extended ? READ_AFTER_WRITE
            : functionEffects(words, entry, functions, labels, new Int2IntOpenHashMap());
        samplesBeforeFinalStores = unorderedStores && (effects & (IMAGE_STORE | NON_FINAL_STORE)) == IMAGE_STORE;
        readsDispatchInputInOneGroup = readers != 0 && ((effects & GROUP_BARRIER) != 0
            || oneLocalInvocation && (effects & READ_AFTER_WRITE) == 0);
    }

    /** Unordered final stores can publish to a separate image after all invocations sample the dispatch input. */
    public boolean samplesDispatchInput(boolean oneGroup) {
        return samplesBeforeFinalStores || oneGroup && readsDispatchInputInOneGroup;
    }

    /** Returns true when sampler reads can be replaced by direct reads from the writable image view. */
    public boolean supportsLiveImageRead() {
        return liveReadCompatible;
    }

    private static boolean returnsImmediately(IntBuffer words, int offset, Int2IntOpenHashMap labels) {
        while (offset < words.limit()) {
            int header = words.get(offset);
            switch (header & 0xffff) {
                case Spv.SpvOpReturn, Spv.SpvOpReturnValue -> { return true; }
                case Spv.SpvOpLabel, Spv.SpvOpLine, Spv.SpvOpNoLine, Spv.SpvOpNop -> offset += header >>> 16;
                case Spv.SpvOpBranch -> {
                    int target = labels.get(words.get(offset + 1));
                    if (target <= offset) return false;
                    offset = target;
                }
                default -> { return false; }
            }
        }
        return false;
    }

    /** Includes sampler parameters in callees whose actual descriptor can vary between calls. */
    public boolean maySampleMip(int relativeMip, int lastMip, TextureSamplerState sampler) {
        if (dynamicFetch || fetchedMips.contains(relativeMip)) return true;
        if (!dynamicFilter && explicitLods.isEmpty()) return false;
        if (sampler == null) return true;
        if (sampler.minFilter == GL11.GL_LINEAR || sampler.minFilter == GL11.GL_NEAREST) return relativeMip == 0;
        if (dynamicFilter || sampler.lodBias != 0 || sampler.maxAnisotropy > 1 || !(sampler.minLod <= sampler.maxLod)) return true;
        for (int bits : explicitLods) {
            float lod = Float.intBitsToFloat(bits);
            if (!Float.isFinite(lod)) return true;
            float level = Math.clamp(Math.clamp(lod, sampler.minLod, sampler.maxLod), 0f, (float) lastMip);
            if (relativeMip >= Math.floor(level) && relativeMip <= Math.ceil(level)) return true;
        }
        return false;
    }

    private static boolean readsTexels(int op) {
        return op >= Spv.SpvOpImageSampleImplicitLod && op <= Spv.SpvOpImageRead
            || op >= Spv.SpvOpImageSparseSampleImplicitLod && op <= Spv.SpvOpImageSparseDrefGather
            || op == Spv.SpvOpImageSparseRead;
    }

    private static int appendEffects(int before, int after) {
        int effects = (before | after) & ~GROUP_BARRIER;
        if ((before & WRITE) != 0 && (after & READ) != 0) effects |= READ_AFTER_WRITE;
        if ((before & GROUP_BARRIER) != 0 && (after & READ) == 0
            || (after & GROUP_BARRIER) != 0 && (before & WRITE) == 0) effects |= GROUP_BARRIER;
        return effects;
    }

    // Only an entry-block barrier is unconditional. A back edge can reorder accesses across iterations.
    private int functionEffects(IntBuffer words, int id, Int2IntOpenHashMap functions, Int2IntOpenHashMap labelOffsets,
                                Int2IntOpenHashMap memo) {
        if (memo.containsKey(id)) return memo.get(id);
        int prefix = 0;
        int tail = 0;
        int labels = 0;
        boolean forward = true;
        boolean orderedImageAccess = false;
        for (int o = functions.get(id); ; o += words.get(o) >>> 16) {
            int op = words.get(o) & 0xffff;
            int effect = 0;
            if (op == Spv.SpvOpFunctionEnd) break;
            if (op == Spv.SpvOpLabel) labels++;
            if (op == Spv.SpvOpFunctionCall) {
                effect = functionEffects(words, words.get(o + 3), functions, labelOffsets, memo);
            } else if (op == Spv.SpvOpControlBarrier && constants.get(words.get(o + 1)) == Spv.SpvScopeWorkgroup
                && (orderedImageAccess || ordersWorkgroupImages(words, o + 2))) {
                effect = GROUP_BARRIER;
            } else if (readsTexels(op)) {
                effect = READ;
            } else if (op == Spv.SpvOpImageWrite) {
                effect = WRITE | IMAGE_STORE;
            } else if (op == Spv.SpvOpImageTexelPointer
                || op >= Spv.SpvOpAtomicLoad && op <= Spv.SpvOpAtomicXor
                || op == Spv.SpvOpAtomicFlagTestAndSet || op == Spv.SpvOpAtomicFlagClear) {
                effect = WRITE;
            }
            // A store is final only if every caller also returns immediately after the call.
            if ((effect & IMAGE_STORE) != 0 && !returnsImmediately(words, o + (words.get(o) >>> 16), labelOffsets))
                effect |= NON_FINAL_STORE;
            if (labels <= 1) prefix = appendEffects(prefix, effect);
            else tail = appendEffects(tail, effect & ~GROUP_BARRIER);
            if (op != Spv.SpvOpLine && op != Spv.SpvOpNoLine)
                orderedImageAccess = op == Spv.SpvOpMemoryBarrier && ordersWorkgroupImages(words, o + 1);
            if (op == Spv.SpvOpSwitch || op == Spv.SpvOpBranch && labelOffsets.get(words.get(o + 1)) < o
                || op == Spv.SpvOpBranchConditional && (labelOffsets.get(words.get(o + 2)) < o || labelOffsets.get(words.get(o + 3)) < o))
                forward = false;
        }
        if (!forward && (tail & (READ | WRITE)) == (READ | WRITE)) tail |= READ_AFTER_WRITE;
        int effects = appendEffects(prefix, tail);
        memo.put(id, effects);
        return effects;
    }

    private boolean ordersWorkgroupImages(IntBuffer words, int scopeOperand) {
        int scope = constants.get(words.get(scopeOperand));
        int semantics = constants.get(words.get(scopeOperand + 1));
        return (scope == Spv.SpvScopeWorkgroup || scope == Spv.SpvScopeDevice) && semantics >= 0
            && (semantics & Spv.SpvMemorySemanticsImageMemoryMask) != 0
            && (semantics & (Spv.SpvMemorySemanticsAcquireReleaseMask | Spv.SpvMemorySemanticsSequentiallyConsistentMask)) != 0;
    }

    private void note(Int2IntOpenHashMap writable, int value, int flags) {
        final int slot = writable.get(root[value]);
        if (slot >= 0) access[slot] |= flags;
    }

    public int access(int writeBinding) {
        return access[writeBinding];
    }

    /** Route aliased reads and stores through the live writable image. */
    ByteBuffer specialize(ByteBuffer module, List<Alias> aliases) {
        final List<ReadAlias> reads = new ArrayList<>();
        final var slices = new Int2ObjectOpenHashMap<SliceWrite>();
        for (Alias alias : aliases) {
            if (alias instanceof ReadAlias read) reads.add(read);
            if (alias instanceof SliceWrite slice) slices.put(writeVariables[slice.sliceBinding()], slice);
        }
        final Int2IntOpenHashMap layerIds = new Int2IntOpenHashMap();
        int intType = 0;
        int coordType = 0;
        final IntBuffer w = module.asIntBuffer();
        final IntArrayList out = new IntArrayList(w.limit());
        for (int i = 0; i < 5; i++) out.add(w.get(i));
        int next = w.get(3);
        for (int o = 5; o < w.limit(); o += w.get(o) >>> 16) {
            final int op = w.get(o) & 0xffff;
            final int n = w.get(o) >>> 16;
            if (!slices.isEmpty()) {
                if (op == Spv.SpvOpTypeInt && w.get(o + 2) == 32 && w.get(o + 3) == 1) intType = w.get(o + 1);
                if (op == Spv.SpvOpTypeVector && w.get(o + 2) == intType && w.get(o + 3) == 3) coordType = w.get(o + 1);
                if (op == Spv.SpvOpFunction && layerIds.isEmpty()) {
                    if (coordType == 0) throw new IllegalArgumentException("Shared volume stores require ivec3 coordinates");
                    for (SliceWrite slice : slices.values()) {
                        if (layerIds.containsKey(slice.layer())) continue;
                        layerIds.put(slice.layer(), next);
                        out.add(4 << 16 | Spv.SpvOpConstant);
                        out.add(intType);
                        out.add(next++);
                        out.add(slice.layer());
                    }
                }
                if (op == Spv.SpvOpImageWrite) {
                    final SliceWrite slice = slices.get(root[w.get(o + 1)]);
                    if (slice != null) {
                        final int volume = next++;
                        final int coord = next++;
                        out.add(4 << 16 | Spv.SpvOpLoad);
                        out.add(imageTypes[slice.volumeBinding()]);
                        out.add(volume);
                        out.add(writeVariables[slice.volumeBinding()]);
                        out.add(5 << 16 | Spv.SpvOpCompositeConstruct);
                        out.add(coordType);
                        out.add(coord);
                        out.add(w.get(o + 2));
                        out.add(layerIds.get(slice.layer()));
                        out.add(w.get(o));
                        out.add(volume);
                        out.add(coord);
                        for (int i = 3; i < n; i++) out.add(w.get(o + i));
                        continue;
                    }
                }
            }
            if (op == Spv.SpvOpDecorate && w.get(o + 2) == Spv.SpvDecorationNonReadable) {
                final int id = w.get(o + 1);
                if (reads.stream().anyMatch(a -> writeVariables[a.writeBinding()] == id)) continue;
            }
            if (op == Spv.SpvOpFunctionCall) {
                for (int i = 4; i < n; i++) {
                    if (slices.containsKey(root[w.get(o + i)])) throw new IllegalArgumentException(
                        "Cannot redirect overlapping slice stores through an image function argument");
                    if (hasAlias(reads, w.get(o + i))) throw new IllegalArgumentException(
                        "Aliased sampler function argument may observe image writes during this dispatch; a live sampled view is required");
                }
            }
            if (readsTexels(op)) {
                final int source = w.get(o + 3);
                if (hasAlias(reads, source)) {
                    if (op != Spv.SpvOpImageFetch || n != 7 || w.get(o + 5) != Spv.SpvImageOperandsLodMask
                        || !constants.containsKey(w.get(o + 6))) {
                        throw new IllegalArgumentException("Aliased texture access (SPIR-V opcode " + op
                            + ") may observe image writes during this dispatch; only a direct constant-LOD texel fetch can read the live image");
                    }
                    final int binding = readBindings.get(root[source]);
                    final int mip = constants.get(w.get(o + 6));
                    boolean replaced = false;
                    for (var a : reads) {
                        if (a.readBinding() != binding || a.writeMip() != mip) continue;
                        out.add(4 << 16 | Spv.SpvOpLoad);
                        out.add(imageTypes[a.writeBinding()]);
                        out.add(next);
                        out.add(writeVariables[a.writeBinding()]);
                        out.add(5 << 16 | Spv.SpvOpImageRead);
                        out.add(w.get(o + 1));
                        out.add(w.get(o + 2));
                        out.add(next++);
                        out.add(w.get(o + 4));
                        replaced = true;
                        break;
                    }
                    if (replaced) continue;
                }
            }
            for (int i = 0; i < n; i++) out.add(w.get(o + i));
        }
        out.set(3, next);
        final ByteBuffer result = memAlloc(out.size() * Integer.BYTES);
        result.asIntBuffer().put(out.elements(), 0, out.size());
        return result;
    }

    private boolean hasAlias(List<ReadAlias> aliases, int value) {
        final int binding = readBindings.get(root[value]);
        for (var a : aliases) if (a.readBinding() == binding) return true;
        return false;
    }
}
