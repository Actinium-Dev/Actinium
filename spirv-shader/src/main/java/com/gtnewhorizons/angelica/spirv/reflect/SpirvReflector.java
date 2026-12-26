package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import it.unimi.dsi.fastutil.ints.AbstractIntComparator;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntArrays;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcReflectedResource;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.List;
import java.util.Set;

import static org.lwjgl.system.MemoryStack.stackPush;

public final class SpirvReflector {

    private static final Logger LOG = LogManager.getLogger("Actinium-SPIRV");

    private SpirvReflector() {}

    /** Inspects a module while its SPIRV-Cross context is alive. */
    @FunctionalInterface
    public interface SpvcBody<T> {
        /** Returns the inspection result before the native handles are released. */
        T run(long compiler, long resources, MemoryStack stack);
    }

    public static <T> T withSpvc(ByteBuffer spirv, T onError, SpvcBody<T> body) {
        try (var stack = stackPush()) {
            final PointerBuffer pContext = stack.pointers(0);
            if (Spvc.spvc_context_create(pContext) != Spvc.SPVC_SUCCESS) {
                LOG.error("SPIRV-Cross: spvc_context_create failed");
                return onError;
            }
            final long ctx = pContext.get(0);
            try {
                final IntBuffer spirvWords = spirv.asIntBuffer();
                final PointerBuffer pParsedIR = stack.pointers(0);
                if (Spvc.spvc_context_parse_spirv(ctx, spirvWords, spirvWords.remaining(), pParsedIR) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: parse_spirv failed");
                    return onError;
                }
                final PointerBuffer pCompiler = stack.pointers(0);
                if (Spvc.spvc_context_create_compiler(ctx, Spvc.SPVC_BACKEND_GLSL, pParsedIR.get(0), Spvc.SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, pCompiler) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: create_compiler failed");
                    return onError;
                }
                final long compiler = pCompiler.get(0);
                final PointerBuffer pResources = stack.pointers(0);
                if (Spvc.spvc_compiler_create_shader_resources(compiler, pResources) != Spvc.SPVC_SUCCESS) {
                    LOG.error("SPIRV-Cross: create_shader_resources failed");
                    return onError;
                }
                return body.run(compiler, pResources.get(0), stack);
            } finally {
                Spvc.spvc_context_destroy(ctx);
            }
        }
    }

    /** Receives resources in SPIRV-Cross declaration order. */
    @FunctionalInterface
    public interface ResourceConsumer {
        /** Processes a resource whose native storage belongs to the current context. */
        void accept(int index, SpvcReflectedResource res);
    }

    public static void forEachResource(long resources, int type, MemoryStack stack, ResourceConsumer body) {
        final PointerBuffer pList = stack.pointers(0);
        final int count = resourceList(resources, type, pList, stack);
        if (count == 0) return;
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        for (int j = 0; j < count; j++) body.accept(j, list.get(j));
    }

    public static int countResources(long resources, int resourceType, MemoryStack stack) {
        return resourceList(resources, resourceType, stack.pointers(0), stack);
    }

    private static int resourceList(long resources, int type, PointerBuffer list, MemoryStack stack) {
        final PointerBuffer count = stack.pointers(0);
        final int result = Spvc.spvc_resources_get_resource_list_for_type(resources, type, list, count);
        if (result != Spvc.SPVC_SUCCESS) {
            LOG.error("SPIRV-Cross resource query for type {} failed with status {}", type, result);
            throw new IllegalStateException("Could not inspect SPIR-V resources of type " + type);
        }
        return (int) count.get(0);
    }

    public static int[] countStorageImagesSplit(long resources, long compiler, MemoryStack stack) {
        int ro = countResources(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack);
        int rw = 0;
        final PointerBuffer pList = stack.pointers(0);
        final int count = resourceList(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, pList, stack);
        if (count == 0) return new int[] { ro, rw };
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        for (int i = 0; i < count; i++) {
            if (Spvc.spvc_compiler_has_decoration(compiler, list.get(i).id(), Spv.SpvDecorationNonWritable)) ro++;
            else rw++;
        }
        return new int[] { ro, rw };
    }

    public static int[] countStorageBuffersSplit(long resources, long compiler, MemoryStack stack) {
        final PointerBuffer pList = stack.pointers(0);
        final int count = resourceList(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, pList, stack);
        if (count == 0) return new int[] { 0, 0 };
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        int ro = 0, rw = 0;
        for (int i = 0; i < count; i++) {
            if (isStorageBufferReadOnly(compiler, list.get(i).id(), stack)) ro++;
            else rw++;
        }
        return new int[] { ro, rw };
    }

    public static boolean isStorageBufferReadOnly(long compiler, int varId, MemoryStack stack) {
        final PointerBuffer pDecorations = stack.pointers(0);
        final PointerBuffer pNumDecorations = stack.pointers(0);
        final int result = Spvc.spvc_compiler_get_buffer_block_decorations(compiler, varId, pDecorations, pNumDecorations);
        if (result != Spvc.SPVC_SUCCESS) {
            LOG.error("SPIRV-Cross buffer decorations query for id {} failed with status {}", varId, result);
            throw new IllegalStateException("Could not inspect SPIR-V buffer " + varId);
        }
        final long n = pNumDecorations.get(0);
        if (n <= 0) return false;
        final long ptr = pDecorations.get(0);
        final IntBuffer decs = MemoryUtilities.memIntBuffer(ptr, (int) n);
        for (int i = 0; i < n; i++) {
            if (decs.get(i) == Spv.SpvDecorationNonWritable) return true;
        }
        return false;
    }

    public static StageReflection reflect(ByteBuffer spirv, boolean isVertex, int defaultUboBinding) {
        return reflect(spirv, isVertex, defaultUboBinding, Set.of());
    }

    public static StageReflection reflect(ByteBuffer spirv, boolean isVertex, int defaultUboBinding, Set<String> explicitInputs) {
        if (spirv == null) return StageReflection.EMPTY;
        return withSpvc(spirv, StageReflection.EMPTY,
            (compiler, resources, stack) -> reflectStageImpl(compiler, resources, stack, isVertex, defaultUboBinding, explicitInputs));
    }

    private static StageReflection reflectStageImpl(long compiler, long resources, MemoryStack stack, boolean isVertex,
                                                     int defaultUboBinding, Set<String> explicitInputs) {
        final int numUBOs = countResources(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack);
        final int[] roRwBuf = countStorageBuffersSplit(resources, compiler, stack);
        final int[] roRwImg = countStorageImagesSplit(resources, compiler, stack);
        final int numStorageBuffers = roRwBuf[0] + roRwBuf[1];
        final int numStorageTextures = roRwImg[0] + roRwImg[1];

        final List<String> samplerNames = sortedResourceNames(resources, compiler, stack, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE);
        final List<String> storageImageNames = sortedResourceNames(resources, compiler, stack,
            Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE);
        final List<String> extraNames = new ObjectArrayList<>();
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS, stack, (i, resource) -> {
            final String name = resource.nameString();
            if (name != null && !name.isEmpty()) extraNames.add(name);
        });

        int uboSize = 0;
        final List<UboMember> uboMembers = new ObjectArrayList<>();
        final IntBuffer pOffset = stack.ints(0);
        final IntBuffer pStride = stack.ints(0);
        final PointerBuffer pSize = stack.pointers(0);
        final PointerBuffer pUboList = stack.pointers(0);
        final int uboCount = resourceList(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, pUboList, stack);
        if (uboCount > 0) {
            final SpvcReflectedResource.Buffer ubos = SpvcReflectedResource.create(pUboList.get(0), uboCount);
            for (int i = 0; i < uboCount; i++) {
                final SpvcReflectedResource ubo = ubos.get(i);
                final int uboBinding = Spvc.spvc_compiler_get_decoration(compiler, ubo.id(), Spv.SpvDecorationBinding);
                if (uboBinding != defaultUboBinding) continue;
                final long baseTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, ubo.base_type_id());
                if (Spvc.spvc_compiler_get_declared_struct_size(compiler, baseTypeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                    uboSize = (int) pSize.get(0);
                }
                collectBlockMembers(compiler, ubo, baseTypeHandle, pOffset, pStride, pSize, uboMembers);
            }
        }

        final BlockReflection[] blocks = BlockReflection.emptyBlocks();
        final PointerBuffer pSsboList = stack.pointers(0);
        final int ssboCount = resourceList(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, pSsboList, stack);
        if (ssboCount > 0) {
            final SpvcReflectedResource.Buffer ssbos = SpvcReflectedResource.create(pSsboList.get(0), ssboCount);
            for (int i = 0; i < ssboCount; i++) {
                final SpvcReflectedResource ssbo = ssbos.get(i);
                final String blockName = Spvc.spvc_compiler_get_name(compiler, ssbo.base_type_id());
                final int b = PerFrameBlockInjector.blockIndexForName(blockName);
                if (b < 0) continue;
                int blockSize = 0;
                final long baseTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, ssbo.base_type_id());
                if (Spvc.spvc_compiler_get_declared_struct_size(compiler, baseTypeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                    blockSize = (int) pSize.get(0);
                }
                final int blockBinding = Spvc.spvc_compiler_get_decoration(compiler, ssbo.id(), Spv.SpvDecorationBinding);
                final boolean readOnly = isStorageBufferReadOnly(compiler, ssbo.id(), stack);
                final List<UboMember> blockMembers = new ObjectArrayList<>();
                collectBlockMembers(compiler, ssbo, baseTypeHandle, pOffset, pStride, pSize, blockMembers);
                blocks[b] = new BlockReflection(blockSize, blockBinding, blockMembers, readOnly);
            }
        }

        final List<VsInput> vsInputs = new ObjectArrayList<>();
        final List<VsOutput> vsOutputs = new ObjectArrayList<>();
        final List<FsInput> fsInputs = new ObjectArrayList<>();
        int maxOutputLocation = -1;
        final IntBuffer pBinaryOffset = stack.ints(0);

        final PointerBuffer pInList = stack.pointers(0);
        if (isVertex) {
            final int inputCount = resourceList(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, pInList, stack);
            if (inputCount > 0) {
                final IntOpenHashSet activeIds = activeStageInputs(compiler, stack);
                final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pInList.get(0), inputCount);
                for (int i = 0; i < inputCount; i++) {
                    final SpvcReflectedResource it = items.get(i);
                    final String name = it.nameString();
                    if (name == null || name.isEmpty()) continue;
                    final int loc = Spvc.spvc_compiler_get_decoration(compiler, it.id(), Spv.SpvDecorationLocation);
                    final long typeHandle = Spvc.spvc_compiler_get_type_handle(compiler, it.type_id());
                    final int vecSize = Spvc.spvc_type_get_vector_size(typeHandle);
                    final int baseType = Spvc.spvc_type_get_basetype(typeHandle);
                    if (!Spvc.spvc_compiler_get_binary_offset_for_decoration(compiler, it.id(), Spv.SpvDecorationLocation, pBinaryOffset))
                        continue;
                    int slots = 0;
                    if (activeIds.contains(it.id())) {
                        slots = Spvc.spvc_type_get_columns(typeHandle) * ((vecSize * Spvc.spvc_type_get_bit_width(typeHandle) + 127) / 128);
                        for (int dim = 0; dim < Spvc.spvc_type_get_num_array_dimensions(typeHandle); dim++) {
                            final long elements = Integer.toUnsignedLong(Spvc.spvc_type_get_array_dimension(typeHandle, dim));
                            slots = (int) Math.min(Integer.MAX_VALUE, slots * elements);
                        }
                    }
                    vsInputs.add(new VsInput(name, pBinaryOffset.get(0), loc, vecSize, baseType, slots, explicitInputs.contains(name)));
                }
            }
            final PointerBuffer pOutList = stack.pointers(0);
            final int outputCount = resourceList(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, pOutList, stack);
            if (outputCount > 0) {
                final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pOutList.get(0), outputCount);
                for (int i = 0; i < outputCount; i++) {
                    final SpvcReflectedResource it = items.get(i);
                    final String name = it.nameString();
                    if (name == null || name.isEmpty()) continue;
                    final int loc = Spvc.spvc_compiler_get_decoration(compiler, it.id(), Spv.SpvDecorationLocation);
                    vsOutputs.add(new VsOutput(name, loc));
                }
            }
        } else {
            final int inputCount = resourceList(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, pInList, stack);
            if (inputCount > 0) {
                final IntOpenHashSet activeIds = activeStageInputs(compiler, stack);
                final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pInList.get(0), inputCount);
                for (int i = 0; i < inputCount; i++) {
                    final SpvcReflectedResource it = items.get(i);
                    if (!activeIds.contains(it.id())) continue;
                    final String name = it.nameString();
                    if (name == null || name.isEmpty()) continue;
                    final int loc = Spvc.spvc_compiler_get_decoration(compiler, it.id(), Spv.SpvDecorationLocation);
                    if (!Spvc.spvc_compiler_get_binary_offset_for_decoration(compiler, it.id(), Spv.SpvDecorationLocation, pBinaryOffset))
                        continue;
                    fsInputs.add(new FsInput(name, pBinaryOffset.get(0), loc));
                }
            }
            final PointerBuffer pFsOutList = stack.pointers(0);
            final int outputCount = resourceList(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, pFsOutList, stack);
            if (outputCount > 0) {
                final SpvcReflectedResource.Buffer items = SpvcReflectedResource.create(pFsOutList.get(0), outputCount);
                for (int i = 0; i < outputCount; i++) {
                    maxOutputLocation = Math.max(maxOutputLocation,
                        Spvc.spvc_compiler_get_decoration(compiler, items.get(i).id(), Spv.SpvDecorationLocation));
                }
            }
        }

        return new StageReflection(
            new ResourceCounts(samplerNames.size(), numUBOs, numStorageBuffers, numStorageTextures),
            samplerNames,
            unusedSamplerNames(compiler, resources, stack),
            extraNames,
            storageImageNames,
            uboSize,
            uboMembers,
            vsInputs,
            vsOutputs,
            fsInputs,
            maxOutputLocation,
            roRwBuf[0], roRwBuf[1],
            roRwImg[0], roRwImg[1],
            blocks);
    }

    public static IntOpenHashSet activeStageInputs(long compiler, MemoryStack stack) {
        final PointerBuffer active = stack.mallocPointer(1);
        final PointerBuffer resources = stack.mallocPointer(1);
        if (Spvc.spvc_compiler_get_active_interface_variables(compiler, active) != Spvc.SPVC_SUCCESS
            || Spvc.spvc_compiler_create_shader_resources_for_active_variables(compiler, resources, active.get(0)) != Spvc.SPVC_SUCCESS) {
            throw new IllegalStateException("Could not reflect active shader inputs");
        }
        final IntOpenHashSet ids = new IntOpenHashSet();
        forEachResource(resources.get(0), Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, stack, (index, input) -> ids.add(input.id()));
        return ids;
    }

    private static List<String> unusedSamplerNames(long compiler, long resources, MemoryStack stack) {
        final PointerBuffer pActive = stack.mallocPointer(1);
        final PointerBuffer pActiveResources = stack.mallocPointer(1);
        if (Spvc.spvc_compiler_get_active_interface_variables(compiler, pActive) != Spvc.SPVC_SUCCESS
            || Spvc.spvc_compiler_create_shader_resources_for_active_variables(compiler, pActiveResources, pActive.get(0)) != Spvc.SPVC_SUCCESS) {
            LOG.warn("SPIRV-Cross could not determine unused samplers. Treating all samplers as active.");
            return List.of();
        }
        final IntOpenHashSet active = new IntOpenHashSet();
        forEachResource(pActiveResources.get(0), Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (i, r) -> active.add(r.id()));
        forEachResource(pActiveResources.get(0), Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (i, r) -> active.add(r.id()));
        final List<String> unused = new ObjectArrayList<>();
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, (i, r) -> {
            if (active.contains(r.id())) return;
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            if (name != null && !name.isEmpty()) unused.add(name);
        });
        forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, (i, r) -> {
            if (active.contains(r.id())) return;
            final String name = Spvc.spvc_compiler_get_name(compiler, r.id());
            if (name != null && SamplerOverflow.isMoved(name)) unused.add(name);
        });
        return unused;
    }

    private static void collectBlockMembers(long compiler, SpvcReflectedResource block, long baseTypeHandle, IntBuffer pOffset, IntBuffer pStride, PointerBuffer pSize, List<UboMember> out) {
        final int memberCount = Spvc.spvc_type_get_num_member_types(Spvc.spvc_compiler_get_type_handle(compiler, block.type_id()));
        for (int m = 0; m < memberCount; m++) {
            final UboMember member = reflectMember(compiler, block.base_type_id(), baseTypeHandle, m, pOffset, pStride, pSize);
            if (member != null) out.add(member);
        }
    }

    private static UboMember reflectMember(long compiler, int baseTypeId, long baseTypeHandle, int m, IntBuffer pOffset, IntBuffer pStride, PointerBuffer pSize) {
        final String memberName = Spvc.spvc_compiler_get_member_name(compiler, baseTypeId, m);
        if (memberName == null || memberName.isEmpty()) return null;
        int memberOffset = 0;
        if (Spvc.spvc_compiler_type_struct_member_offset(compiler, baseTypeHandle, m, pOffset) == Spvc.SPVC_SUCCESS) {
            memberOffset = pOffset.get(0);
        }
        int memberSize = 0;
        if (Spvc.spvc_compiler_get_declared_struct_member_size(compiler, baseTypeHandle, m, pSize) == Spvc.SPVC_SUCCESS) {
            memberSize = (int) pSize.get(0);
        }
        final long memberTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(baseTypeHandle, m));
        int memberArrayStride = 0;
        if (Spvc.spvc_type_get_num_array_dimensions(memberTypeHandle) > 0
            && Spvc.spvc_compiler_type_struct_member_array_stride(compiler, baseTypeHandle, m, pStride) == Spvc.SPVC_SUCCESS) {
            memberArrayStride = pStride.get(0);
        }
        return new UboMember(memberName, memberOffset, memberSize, memberArrayStride,
            Spvc.spvc_type_get_vector_size(memberTypeHandle),
            Spvc.spvc_type_get_columns(memberTypeHandle),
            Spvc.spvc_type_get_basetype(memberTypeHandle),
            (memberArrayStride > 0) ? Math.max(1, memberSize / memberArrayStride) : 1);
    }

    private static List<String> sortedResourceNames(long resources, long compiler, MemoryStack stack, int... types) {
        final IntArrayList bindings = new IntArrayList();
        final List<String> names = new ObjectArrayList<>();
        for (int type : types) {
            forEachResource(resources, type, stack, (i, resource) -> {
                final String name = Spvc.spvc_compiler_get_name(compiler, resource.id());
                names.add(name != null ? name : "sampler_" + i);
                bindings.add(Spvc.spvc_compiler_get_decoration(compiler, resource.id(), Spv.SpvDecorationBinding));
            });
        }
        final int[] order = new int[bindings.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        IntArrays.quickSort(order, new AbstractIntComparator() {
            @Override
            public int compare(int a, int b) {
                return Integer.compare(bindings.getInt(a), bindings.getInt(b));
            }
        });
        final List<String> sorted = new ObjectArrayList<>(order.length);
        for (int index : order) sorted.add(names.get(index));
        return sorted;
    }
}
