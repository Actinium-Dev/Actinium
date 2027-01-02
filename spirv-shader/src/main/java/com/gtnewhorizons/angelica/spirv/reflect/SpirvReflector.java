package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection.UniformDeclaration;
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
import org.lwjgl.util.spvc.SpvcBufferRange;
import org.lwjgl.util.spvc.SpvcReflectedResource;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.List;
import java.util.Set;

import static org.lwjgl.system.MemoryStack.stackPush;

public final class SpirvReflector {
    /** Shaderc assigns this block a variable binding when the source also declares named blocks. */
    public static final int GLSL_DEFAULT_UNIFORM_BLOCK = -1;
    public static final String GLSL_DEFAULT_BLOCK_NAME = "gl_DefaultUniformBlock";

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
        return hasBlockDecoration(compiler, varId, Spv.SpvDecorationNonWritable, stack);
    }

    public static boolean hasBlockDecoration(long compiler, int varId, int decoration, MemoryStack stack) {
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
            if (decs.get(i) == decoration) return true;
        }
        return false;
    }

    public static StageReflection reflect(ByteBuffer spirv, boolean isVertex, int defaultUboBinding) {
        return reflectStage(spirv, isVertex ? ShaderType.VERTEX : ShaderType.FRAGMENT, defaultUboBinding);
    }

    public static StageReflection reflect(ByteBuffer spirv, boolean isVertex, int defaultUboBinding, Set<String> explicitInputs) {
        return reflectStage(spirv, isVertex ? ShaderType.VERTEX : ShaderType.FRAGMENT, defaultUboBinding, explicitInputs);
    }

    public static StageReflection reflectStage(ByteBuffer spirv, ShaderType stage, int defaultUboBinding) {
        return reflectStage(spirv, stage, defaultUboBinding, Set.of());
    }

    public static StageReflection reflectStage(ByteBuffer spirv, ShaderType stage, int defaultUboBinding, Set<String> explicitInputs) {
        return reflectStage(spirv, stage, defaultUboBinding, explicitInputs, false);
    }

    public static StageReflection reflectStage(ByteBuffer spirv, ShaderType stage, int defaultUboBinding,
                                               Set<String> explicitInputs, boolean preserveDeclarations) {
        if (spirv == null) return StageReflection.EMPTY;
        final InterfaceLocations locations = InterfaceLocations.scan(spirv, stage);
        return withSpvc(spirv, StageReflection.EMPTY,
            (compiler, resources, stack) -> reflectStageImpl(compiler, resources, stack, stage, defaultUboBinding, explicitInputs, locations, spirv, preserveDeclarations));
    }

    private static StageReflection reflectStageImpl(long compiler, long resources, MemoryStack stack, ShaderType stage,
                                                     int defaultUboBinding, Set<String> explicitInputs, InterfaceLocations locations,
                                                     ByteBuffer spirv, boolean preserveDeclarations) {
        final int numUBOs = countResources(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack);
        final int[] roRwBuf = countStorageBuffersSplit(resources, compiler, stack);
        final int[] roRwImg = countStorageImagesSplit(resources, compiler, stack);
        final int numStorageBuffers = roRwBuf[0] + roRwBuf[1];
        final int numStorageTextures = roRwImg[0] + roRwImg[1];

        final List<UniformDeclaration> declarations = new ObjectArrayList<>();
        final long active = activeResources(compiler, stack);
        final var activeImages = resourceIds(active, stack, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,
            Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE);
        final List<String> unused = new ObjectArrayList<>();
        final List<String> samplerNames = sortedResourceNames(resources, compiler, stack, declarations,
            activeImages, unused, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE);
        final List<String> storageImageNames = sortedResourceNames(resources, compiler, stack, declarations,
            activeImages, unused, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE);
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
                if (defaultUboBinding == GLSL_DEFAULT_UNIFORM_BLOCK) {
                    if (!GLSL_DEFAULT_BLOCK_NAME.equals(Spvc.spvc_compiler_get_name(compiler, ubo.base_type_id()))) continue;
                } else if (Spvc.spvc_compiler_get_decoration(compiler, ubo.id(), Spv.SpvDecorationBinding) != defaultUboBinding) {
                    continue;
                }
                final long baseTypeHandle = Spvc.spvc_compiler_get_type_handle(compiler, ubo.base_type_id());
                if (Spvc.spvc_compiler_get_declared_struct_size(compiler, baseTypeHandle, pSize) == Spvc.SPVC_SUCCESS) {
                    uboSize = (int) pSize.get(0);
                }
                new UniformFields(compiler, pOffset, pStride, pSize, uboMembers, declarations)
                    .collect(spirv, ubo, baseTypeHandle, stack, preserveDeclarations);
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

        final List<StageVariable> inputs = new ObjectArrayList<>();
        final List<StageVariable> outputs = new ObjectArrayList<>();
        final int[] maxOutputLocation = { -1 };
        final IntBuffer binaryOffset = stack.ints(0);
        if (stage != ShaderType.COMPUTE) {
            final IntOpenHashSet activeInputs = resourceIds(active, stack, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT);
            forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, stack, (i, resource) -> {
                final StageVariable input = stageVariable(compiler, resource, binaryOffset, locations, true,
                    activeInputs.contains(resource.id()), explicitInputs);
                if (input != null) inputs.add(input);
            });
            forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, stack, (i, resource) -> {
                final StageVariable output = stageVariable(compiler, resource, binaryOffset, locations, false, true, Set.of());
                if (output == null) return;
                outputs.add(output);
                if (stage == ShaderType.FRAGMENT) {
                    maxOutputLocation[0] = Math.max(maxOutputLocation[0], output.location() + output.locationCount() - 1);
                }
            });
        }

        return new StageReflection(
            new ResourceCounts(samplerNames.size(), numUBOs, numStorageBuffers, numStorageTextures),
            samplerNames,
            unused,
            extraNames,
            storageImageNames,
            uboSize,
            uboMembers,
            inputs,
            outputs,
            maxOutputLocation[0],
            roRwBuf[0], roRwBuf[1],
            roRwImg[0], roRwImg[1],
            blocks,
            locations.hasFlatInputs(), declarations);
    }

    private static StageVariable stageVariable(long compiler, SpvcReflectedResource resource, IntBuffer binaryOffset,
                                               InterfaceLocations locations, boolean input, boolean active, Set<String> explicitInputs) {
        final String name = resource.nameString();
        final int id = resource.id();
        if (name == null || name.isEmpty() || !Spvc.spvc_compiler_has_decoration(compiler, id, Spv.SpvDecorationLocation)) return null;
        final boolean hasOffset = Spvc.spvc_compiler_get_binary_offset_for_decoration(compiler, id, Spv.SpvDecorationLocation, binaryOffset);
        if (input && !hasOffset) return null;
        final int location = Spvc.spvc_compiler_get_decoration(compiler, id, Spv.SpvDecorationLocation);
        final long type = Spvc.spvc_compiler_get_type_handle(compiler, resource.type_id());
        return new StageVariable(name, location, locations.count(id), hasOffset ? binaryOffset.get(0) : StageVariable.NO_BINARY_OFFSET,
            Spvc.spvc_compiler_has_decoration(compiler, id, Spv.SpvDecorationPatch), Spvc.spvc_type_get_vector_size(type),
            Spvc.spvc_type_get_basetype(type), explicitInputs.contains(name), active);
    }

    public static IntOpenHashSet activeStageInputs(long compiler, MemoryStack stack) {
        return resourceIds(activeResources(compiler, stack), stack, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT);
    }

    public static long activeResources(long compiler, MemoryStack stack) {
        final PointerBuffer active = stack.mallocPointer(1);
        final PointerBuffer resources = stack.mallocPointer(1);
        if (Spvc.spvc_compiler_get_active_interface_variables(compiler, active) != Spvc.SPVC_SUCCESS
            || Spvc.spvc_compiler_create_shader_resources_for_active_variables(compiler, resources, active.get(0)) != Spvc.SPVC_SUCCESS) {
            throw new IllegalStateException("Could not reflect active shader resources");
        }
        return resources.get(0);
    }

    private static IntOpenHashSet resourceIds(long resources, MemoryStack stack, int... types) {
        var ids = new IntOpenHashSet();
        for (int type : types) forEachResource(resources, type, stack, (index, resource) -> ids.add(resource.id()));
        return ids;
    }

    private static void collectBlockMembers(long compiler, SpvcReflectedResource block, long baseTypeHandle, IntBuffer pOffset, IntBuffer pStride, PointerBuffer pSize, List<UboMember> out) {
        final int memberCount = Spvc.spvc_type_get_num_member_types(Spvc.spvc_compiler_get_type_handle(compiler, block.type_id()));
        for (int m = 0; m < memberCount; m++) {
            final UboMember member = reflectMember(compiler, block.base_type_id(), baseTypeHandle, m, pOffset, pStride, pSize);
            if (member != null) out.add(member);
        }
    }

    private record UniformFields(long compiler, IntBuffer offset, IntBuffer stride, PointerBuffer size,
                                 List<UboMember> out, List<UniformDeclaration> declarations) {
        private boolean[] activeMembers(SpvcReflectedResource block, int count, MemoryStack stack) {
            // Named blocks keep the complete schema, including unused members at shared byte offsets.
            if (!GLSL_DEFAULT_BLOCK_NAME.equals(Spvc.spvc_compiler_get_name(compiler, block.base_type_id()))) return null;
            boolean[] active = new boolean[count];
            var data = stack.pointers(0);
            var length = stack.pointers(0);
            if (Spvc.spvc_compiler_get_active_buffer_ranges(compiler, block.id(), data, length) != Spvc.SPVC_SUCCESS)
                throw new IllegalStateException("Could not determine active default uniforms");
            if (length.get(0) > 0) {
                var ranges = SpvcBufferRange.create(data.get(0), Math.toIntExact(length.get(0)));
                for (int i = 0; i < ranges.limit(); i++) active[ranges.get(i).index()] = true;
            }
            return active;
        }

        void collect(ByteBuffer spirv, SpvcReflectedResource block, long type, MemoryStack stack, boolean preserveDeclarations) {
            UniformAccess access = preserveDeclarations ? UniformAccess.WHOLE_VALUE : null;
            int count = Spvc.spvc_type_get_num_member_types(type);
            boolean[] active = activeMembers(block, count, stack);
            for (int i = 0; i < count; i++) {
                var member = reflectMember(compiler, block.base_type_id(), type, i, offset, stride, size);
                if (member == null) continue;
                long field = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(type, i));
                int dimensions = Spvc.spvc_type_get_num_array_dimensions(field);
                if (active != null && member.baseType() == Spvc.SPVC_BASETYPE_STRUCT) {
                    var layout = new StringBuilder();
                    appendType(layout, field);
                    declarations.add(new UniformDeclaration(member.name(), layout.toString(), true, false));
                }
                if (!preserveDeclarations && active != null && !active[i]) continue;
                if (member.baseType() != Spvc.SPVC_BASETYPE_STRUCT && dimensions <= 1) {
                    out.add(member);
                    continue;
                }
                if (access == null) access = UniformAccess.scan(spirv, block.id());
                var reads = access.child(i);
                if (reads != null) expand(field, dimensions, member.name(), member.offset(), member.size(), reads);
            }
        }

        // The outer UBO offsets vary per stage. Only the source structure and its array dimensions must agree.
        private void appendType(StringBuilder layout, long type) {
            int base = Spvc.spvc_type_get_basetype(type);
            if (base == Spvc.SPVC_BASETYPE_STRUCT) {
                int id = Spvc.spvc_type_get_base_type_id(type);
                layout.append(Spvc.spvc_compiler_get_name(compiler, id)).append('{');
                for (int i = 0; i < Spvc.spvc_type_get_num_member_types(type); i++) {
                    layout.append(Spvc.spvc_compiler_get_member_name(compiler, id, i)).append(':');
                    appendType(layout, Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(type, i)));
                    layout.append(';');
                }
                layout.append('}');
            } else {
                layout.append(base).append('x').append(Spvc.spvc_type_get_vector_size(type))
                    .append('x').append(Spvc.spvc_type_get_columns(type));
            }
            for (int i = Spvc.spvc_type_get_num_array_dimensions(type) - 1; i >= 0; i--)
                layout.append('[').append(Spvc.spvc_type_get_array_dimension(type, i)).append(']');
        }

        private void expand(long type, int dimensions, String name, int start, int bytes, UniformAccess reads) {
            boolean structure = Spvc.spvc_type_get_basetype(type) == Spvc.SPVC_BASETYPE_STRUCT;
            // SPIRV-Cross numbers array dimensions from the innermost dimension.
            int length = dimensions == 0 ? 1 : Spvc.spvc_type_get_array_dimension(type, dimensions - 1);
            if (dimensions != 0 && (!Spvc.spvc_type_array_dimension_is_literal(type, dimensions - 1)
                || length <= 0 || bytes % length != 0)) {
                throw new IllegalArgumentException("Invalid default uniform array layout for " + name);
            }
            int elementSize = bytes / length;
            if (dimensions > 1 || (structure && dimensions > 0)) {
                for (int i = 0; i < length; i++) {
                    var element = reads.child(i);
                    if (element != null) expand(type, dimensions - 1, name + "[" + i + "]", start + i * elementSize, elementSize, element);
                }
            } else if (structure) {
                int baseId = Spvc.spvc_type_get_base_type_id(type);
                long base = Spvc.spvc_compiler_get_type_handle(compiler, baseId);
                int count = Spvc.spvc_type_get_num_member_types(base);
                for (int i = 0; i < count; i++) {
                    var fieldReads = reads.child(i);
                    if (fieldReads == null) continue;
                    var member = reflectMember(compiler, baseId, base, i, offset, stride, size);
                    // glslang leaves an integer slot for each extracted descriptor when passing a whole structure.
                    if (member == null || member.name().startsWith("/*")) continue;
                    long field = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(base, i));
                    expand(field, Spvc.spvc_type_get_num_array_dimensions(field), name + "." + member.name(),
                        start + member.offset(), member.size(), fieldReads);
                }
            } else {
                out.add(new UboMember(name, start, bytes, dimensions == 0 ? 0 : elementSize,
                    Spvc.spvc_type_get_vector_size(type), Spvc.spvc_type_get_columns(type),
                    Spvc.spvc_type_get_basetype(type), length));
            }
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

    private static String imageType(long compiler, long image, boolean sampler) {
        long sampled = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_image_sampled_type(image));
        String prefix = switch (Spvc.spvc_type_get_basetype(sampled)) {
            case Spvc.SPVC_BASETYPE_UINT32 -> "u";
            case Spvc.SPVC_BASETYPE_INT32 -> "i";
            default -> "";
        };
        String dimension = switch (Spvc.spvc_type_get_image_dimension(image)) {
            case Spv.SpvDim1D -> "1D";
            case Spv.SpvDim2D -> "2D";
            case Spv.SpvDim3D -> "3D";
            case Spv.SpvDimCube -> "Cube";
            case Spv.SpvDimBuffer -> "Buffer";
            case Spv.SpvDimRect -> "2DRect";
            default -> Integer.toString(Spvc.spvc_type_get_image_dimension(image));
        };
        return prefix + (sampler ? "sampler" : "image") + dimension
            + (Spvc.spvc_type_get_image_multisampled(image) ? "MS" : "")
            + (Spvc.spvc_type_get_image_arrayed(image) ? "Array" : "")
            + (Spvc.spvc_type_get_image_is_depth(image) ? "Shadow" : "");
    }

    private static List<String> sortedResourceNames(long resources, long compiler, MemoryStack stack,
                                                     List<UniformDeclaration> declarations,
                                                     IntOpenHashSet active, List<String> unused, int... types) {
        final IntArrayList bindings = new IntArrayList();
        final List<String> names = new ObjectArrayList<>();
        for (int type : types) {
            forEachResource(resources, type, stack, (i, resource) -> {
                String name = Spvc.spvc_compiler_get_name(compiler, resource.id());
                if (name == null) name = "sampler_" + i;
                names.add(name);
                if (active.contains(resource.id())) {
                    long image = Spvc.spvc_compiler_get_type_handle(compiler, resource.base_type_id());
                    boolean sampler = type == Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE || SamplerOverflow.isMoved(name);
                    long declared = Spvc.spvc_compiler_get_type_handle(compiler, resource.type_id());
                    boolean singleElementArray = Spvc.spvc_type_get_num_array_dimensions(declared) == 1
                        && Spvc.spvc_type_array_dimension_is_literal(declared, 0) && Spvc.spvc_type_get_array_dimension(declared, 0) == 1;
                    declarations.add(new UniformDeclaration(SamplerOverflow.originalName(name),
                        imageType(compiler, image, sampler), false, singleElementArray));
                } else {
                    unused.add(name);
                }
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
