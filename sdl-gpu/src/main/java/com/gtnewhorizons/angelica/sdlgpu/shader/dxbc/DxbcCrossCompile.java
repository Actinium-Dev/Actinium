package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.sdlgpu.shader.IntegerSampledImages;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileCache;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileCache.Output;
import com.gtnewhorizons.angelica.sdlgpu.shader.cross.CrossCompileUtil;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcHLSLResourceBinding;
import org.lwjgl.util.spvc.SpvcReflectedResource;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.BitSet;
import java.util.HashMap;
import java.util.regex.Pattern;

import static org.lwjgl.system.MemoryStack.stackPush;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memByteBufferNT1;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memUTF8;

public final class DxbcCrossCompile {

    private static final Logger LOG = LogManager.getLogger("Actinium-SDLGPU");
    private static final String BACKEND = "DXBC";

    private static final CrossCompileCache CACHE = new CrossCompileCache("dxbc-v7", () -> CrossCompileUtil.spvcId() + '|' + D3DCompiler.LIBRARY_ID, DxbcCrossCompile::crossCompileUncached);

    private static final CrossCompileCache DXIL = new CrossCompileCache("dxil-texture-v7", () ->
        CrossCompileUtil.spvcId() + '|' + DxilCompiler.LIBRARY_ID, DxbcCrossCompile::compileDxilUncached);

    private DxbcCrossCompile() {}

    public static boolean requiresAdvancedTextures(ByteBuffer spirv) {
        try (var lod = new ComparisonLod(spirv)) {
            return lod.requiresDxil() || IntegerSampledImages.requiresAdvancedSampling(spirv);
        }
    }

    public static Output compileAdvancedTextures(ByteBuffer spirv, int stage) {
        try {
            return DXIL.compile(spirv, stage);
        } catch (LinkageError error) {
            throw new IllegalStateException("Advanced D3D12 texture sampling requires dxcompiler.dll with Shader Model 6.7 support", error);
        }
    }

    private static Output compileDxilUncached(ByteBuffer spirv, int stage) {
        try (var lod = new ComparisonLod(spirv)) {
            String hlsl = compileToHlsl(lod.module(spirv), stage, lod);
            String target = targetFor(stage).replace("5_1", "6_7");
            return new Output(DxilCompiler.compile(hlsl, target), "main");
        }
    }

    public static Output compile(ByteBuffer spirv, int glShaderType) {
        return CACHE.compile(spirv, glShaderType);
    }

    private static String targetFor(int glShaderType) {
        if (glShaderType == GL20.GL_VERTEX_SHADER) return "vs_5_1";
        if (glShaderType == GL20.GL_FRAGMENT_SHADER) return "ps_5_1";
        if (glShaderType == GL43.GL_COMPUTE_SHADER) return "cs_5_1";
        throw new UnsupportedOperationException("Unsupported shader type for DXBC cross-compile: 0x" + Integer.toHexString(glShaderType));
    }

    private static Output crossCompileUncached(ByteBuffer spirv, int glShaderType) {
        final String target = targetFor(glShaderType);
        final int dumpId = SystemProperties.dumpShaders() ? CrossCompileUtil.SHADER_DUMP_COUNTER.getAndIncrement() : -1;
        if (dumpId >= 0) CrossCompileUtil.dumpSpirv(spirv, dumpId, glShaderType);

        final String hlsl = compileToHlsl(spirv, glShaderType);
        if (dumpId >= 0) CrossCompileUtil.dumpText(hlsl, dumpId, glShaderType, "hlsl");

        final ByteBuffer hlslNative = memUTF8(hlsl, false);
        try {
            final ByteBuffer dxbc = D3DCompiler.compile(memAddress(hlslNative), hlslNative.remaining(), "main", target, D3DCompiler.D3DCOMPILE_OPTIMIZATION_LEVEL3 | D3DCompiler.D3DCOMPILE_ENABLE_STRICTNESS, 0);
            if (dumpId >= 0) CrossCompileUtil.dumpBytes(dxbc, dumpId, glShaderType, "dxbc");
            return new Output(dxbc, "main");
        } finally {
            MemoryUtilities.memFree(hlslNative);
        }
    }

    static String compileToHlsl(ByteBuffer spirv, int glShaderType) {
        return compileToHlsl(spirv, glShaderType, null);
    }

    private static String compileToHlsl(ByteBuffer spirv, int glShaderType, ComparisonLod lod) {
        final ByteBuffer module = HlslBufferAtomics.lower(spirv, glShaderType);
        try (MemoryStack stack = stackPush()) {
            final PointerBuffer pContext = stack.pointers(0);
            if (Spvc.spvc_context_create(pContext) != Spvc.SPVC_SUCCESS) {
                throw new RuntimeException("DXBC cross-compile failed: spvc_context_create");
            }
            final long ctx = pContext.get(0);
            try {
                final IntBuffer spirvWords = module.asIntBuffer();
                final PointerBuffer pParsedIR = stack.pointers(0);
                if (Spvc.spvc_context_parse_spirv(ctx, spirvWords, spirvWords.remaining(), pParsedIR) != Spvc.SPVC_SUCCESS) {
                    throw CrossCompileUtil.spvcError(ctx, BACKEND, "parse_spirv");
                }

                final PointerBuffer pCompiler = stack.pointers(0);
                if (Spvc.spvc_context_create_compiler(ctx, Spvc.SPVC_BACKEND_HLSL, pParsedIR.get(0), Spvc.SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, pCompiler) != Spvc.SPVC_SUCCESS) {
                    throw CrossCompileUtil.spvcError(ctx, BACKEND, "create_compiler(HLSL)");
                }
                final long compiler = pCompiler.get(0);
                if (glShaderType == GL20.GL_VERTEX_SHADER || glShaderType == GL20.GL_FRAGMENT_SHADER) {
                    final PointerBuffer active = stack.mallocPointer(1);
                    if (Spvc.spvc_compiler_get_active_interface_variables(compiler, active) != Spvc.SPVC_SUCCESS
                        || Spvc.spvc_compiler_set_enabled_interface_variables(compiler, active.get(0)) != Spvc.SPVC_SUCCESS) {
                        throw CrossCompileUtil.spvcError(ctx, BACKEND, "select active graphics interface");
                    }
                }
                if (lod != null) lod.nameHelpers(compiler);

                final PointerBuffer pOpts = stack.pointers(0);
                if (Spvc.spvc_compiler_create_compiler_options(compiler, pOpts) != Spvc.SPVC_SUCCESS) {
                    throw CrossCompileUtil.spvcError(ctx, BACKEND, "create_compiler_options");
                }
                final long opts = pOpts.get(0);
                Spvc.spvc_compiler_options_set_uint(opts, Spvc.SPVC_COMPILER_OPTION_HLSL_SHADER_MODEL, lod == null ? 51 : 67);
                Spvc.spvc_compiler_options_set_uint(opts, Spvc.SPVC_COMPILER_OPTION_HLSL_POINT_COORD_COMPAT, 1);
                Spvc.spvc_compiler_options_set_uint(opts, Spvc.SPVC_COMPILER_OPTION_HLSL_POINT_SIZE_COMPAT, 1);
                Spvc.spvc_compiler_options_set_uint(opts, Spvc.SPVC_COMPILER_OPTION_HLSL_USE_ENTRY_POINT_NAME, 1);
                Spvc.spvc_compiler_options_set_uint(opts, Spvc.SPVC_COMPILER_OPTION_HLSL_NONWRITABLE_UAV_TEXTURE_AS_SRV, 1);
                if (Spvc.spvc_compiler_install_compiler_options(compiler, opts) != Spvc.SPVC_SUCCESS) {
                    throw CrossCompileUtil.spvcError(ctx, BACKEND, "install_compiler_options");
                }

                final int groups = glShaderType == GL43.GL_COMPUTE_SHADER
                    ? Spvc.spvc_compiler_hlsl_remap_num_workgroups_builtin(compiler) : 0;
                final PointerBuffer pResources = stack.pointers(0);
                if (Spvc.spvc_compiler_create_shader_resources(compiler, pResources) != Spvc.SPVC_SUCCESS) {
                    throw CrossCompileUtil.spvcError(ctx, BACKEND, "create_shader_resources");
                }
                final long resources = pResources.get(0);

                if (glShaderType != GL43.GL_COMPUTE_SHADER) markReadOnlyGraphicsBuffers(compiler, resources, spirvWords, stack);
                int commandSlot = groups == 0 ? 0 : bindGroupCount(compiler, resources, groups, stack);
                var layout = layoutFor(glShaderType);
                addStageBindings(compiler, resources, layout, stack);
                var uniforms = new HlslUniformBlocks(compiler, resources, layout.uboSpace(), stack);

                if (glShaderType == GL43.GL_COMPUTE_SHADER) WriteOnlyImageHelpers.nameFunctions(compiler, spirvWords);
                final PointerBuffer pSrc = stack.pointers(0);
                if (Spvc.spvc_compiler_compile(compiler, pSrc) != Spvc.SPVC_SUCCESS) {
                    throw CrossCompileUtil.spvcError(ctx, BACKEND, "compile");
                }
                String source = mergeStorageAliases(memUTF8(memByteBufferNT1(pSrc.get(0))));
                source = uniforms.restore(compiler, source);
                if (source.contains("mulExtended(")) source = addExtendedProducts(compiler, spirvWords, source);
                if (groups != 0) source = selectGroupCount(source, groups, commandSlot);
                if (glShaderType == GL43.GL_COMPUTE_SHADER && source.contains("writeonly RWTexture"))
                    source = WriteOnlyImageHelpers.specialize(compiler, spirvWords, source);
                return lod == null ? source : lod.restoreLod(compiler, source);
            } finally {
                Spvc.spvc_context_destroy(ctx);
            }
        } finally {
            if (module != spirv) MemoryUtilities.memFree(module);
        }
    }

    /** SDL binds graphics SSBOs as SRVs. HLSL also requires SRV loads for implicit texture gradients. */
    static void markReadOnlyGraphicsBuffers(long compiler, long resources, IntBuffer words, MemoryStack stack) {
        var candidates = new BitSet();
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, (index, block) -> {
            if (!SpirvReflector.isStorageBufferReadOnly(compiler, block.id(), stack)) candidates.set(block.id());
        });
        if (candidates.isEmpty()) return;

        var reads = new BitSet();
        var otherUses = new BitSet();
        var chains = new IntArrayList();
        int bound = words.get(SpirvWords.BOUND_WORD);
        boolean inFunctions = false;
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            int op = SpirvWords.opcode(words, i);
            int end = SpirvWords.next(words, i);
            if (op == Spv.SpvOpVariable) {
                if (end > i + 4) otherUses.set(words.get(i + 4));
                continue;
            }
            if (op == Spv.SpvOpFunction) inFunctions = true;
            if (!inFunctions) continue;
            switch (op) {
                case Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain, Spv.SpvOpPtrAccessChain,
                    Spv.SpvOpInBoundsPtrAccessChain, Spv.SpvOpCopyObject -> chains.add(i);
                case Spv.SpvOpLoad, Spv.SpvOpAtomicLoad, Spv.SpvOpArrayLength -> reads.set(words.get(i + 3));
                case Spv.SpvOpCopyMemory, Spv.SpvOpCopyMemorySized -> {
                    otherUses.set(words.get(i + 1));
                    reads.set(words.get(i + 2));
                }
                case Spv.SpvOpStore -> {
                    otherUses.set(words.get(i + 1));
                    otherUses.set(words.get(i + 2));
                }
                case Spv.SpvOpCompositeInsert -> otherUses.set(words.get(i + 3));
                case Spv.SpvOpFunction, Spv.SpvOpLine, Spv.SpvOpCompositeExtract, Spv.SpvOpVectorShuffle,
                    Spv.SpvOpSwitch, Spv.SpvOpBranchConditional, Spv.SpvOpLoopMerge, Spv.SpvOpSelectionMerge -> { }
                default -> {
                    // Image operand masks and extended instruction numbers are literals, not pointer IDs.
                    if (op >= Spv.SpvOpImageSampleImplicitLod && op <= Spv.SpvOpImageWrite
                        || op >= Spv.SpvOpImageSparseSampleImplicitLod && op <= Spv.SpvOpImageSparseDrefGather
                        || op == Spv.SpvOpImageSparseRead) continue;
                    int first = op == Spv.SpvOpExtInst ? i + 5 : i + 1;
                    for (int j = first; j < end; j++) {
                        int id = words.get(j);
                        if (id > 0 && id < bound) otherUses.set(id);
                    }
                }
            }
        }
        // Propagate loads and potential writes back through aliases, including pointers used by a loop's OpPhi.
        for (int j = chains.size() - 1; j >= 0; j--) {
            int offset = chains.getInt(j);
            int pointer = words.get(offset + 2);
            int base = words.get(offset + 3);
            if (reads.get(pointer)) reads.set(base);
            if (otherUses.get(pointer)) otherUses.set(base);
        }
        candidates.and(reads);
        candidates.andNot(otherUses);
        for (int id = candidates.nextSetBit(0); id >= 0; id = candidates.nextSetBit(id + 1)) {
            Spvc.spvc_compiler_set_decoration(compiler, id, Spv.SpvDecorationNonWritable, 0);
        }
    }

    // SPIRV-Cross emits GLSL extended multiplies verbatim. Split each word so the two cross products retain their carries.
    private static String addExtendedProducts(long compiler, IntBuffer words, String source) {
        StringBuilder prelude = new StringBuilder();
        for (int offset = 5; offset < words.limit(); offset += words.get(offset) >>> 16) {
            int op = words.get(offset) & 0xffff;
            if (op != Spv.SpvOpUMulExtended && op != Spv.SpvOpSMulExtended) continue;
            int result = words.get(offset + 1);
            long pair = Spvc.spvc_compiler_get_type_handle(compiler, result);
            long part = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(pair, 0));
            if (Spvc.spvc_type_get_bit_width(part) != 32) continue;
            String base = op == Spv.SpvOpUMulExtended ? "uint" : "int";
            String function = base.charAt(0) + "mulExtended";
            int size = Spvc.spvc_type_get_vector_size(part);
            String type = size == 1 ? base : base + size;
            if (Spvc.spvc_compiler_has_decoration(compiler, result, Spv.SpvDecorationBufferBlock)
                || Spvc.spvc_compiler_has_decoration(compiler, result, Spv.SpvDecorationBlock)) {
                declareProductPair(compiler, result, type, prelude, source);
            }
            String declaration = "void " + function + "(" + type + " ";
            if (prelude.indexOf(declaration) >= 0 || source.contains(declaration)) continue;
            prelude.append("""
                void MUL(TYPE a, TYPE b, out TYPE high, out TYPE low) {
                    TYPE a0 = a & 65535, a1 = a >> 16;
                    TYPE b0 = b & 65535, b1 = b >> 16;
                    TYPE t = a1 * b0 + (asuint(a0 * b0) >> 16);
                    TYPE u = a0 * b1 + (t & 65535);
                    high = a1 * b1 + (t >> 16) + (u >> 16);
                    low = a * b;
                }
                """.replace("MUL", function).replace("TYPE", type));
        }
        return prelude.length() == 0 ? source : prelude.append(source).toString();
    }

    // Glslang can reuse a two-field storage block for the result. HLSL byte-address buffers omit its struct.
    private static void declareProductPair(long compiler, int result, String type, StringBuilder prelude, String source) {
        String name = Spvc.spvc_compiler_get_name(compiler, result);
        String declaration = "struct " + (name.isEmpty() ? "_" + result : name);
        if (prelude.indexOf(declaration + " ") >= 0 || source.contains(declaration + "\n")) return;
        String low = Spvc.spvc_compiler_get_member_name(compiler, result, 0);
        String high = Spvc.spvc_compiler_get_member_name(compiler, result, 1);
        prelude.append(declaration).append(" { ").append(type).append(' ').append(low.isEmpty() ? "_m0" : low)
            .append(", ").append(high.isEmpty() ? "_m1" : high).append("; };\n");
    }

    public static boolean usesWorkgroupCount(ByteBuffer module) {
        final IntBuffer words = module.asIntBuffer();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            int op = SpirvWords.opcode(words, i);
            if (op == Spv.SpvOpFunction) break;
            if (op == Spv.SpvOpDecorate && words.get(i + 2) == Spv.SpvDecorationBuiltIn
                && words.get(i + 3) == Spv.SpvBuiltInNumWorkgroups) return true;
        }
        return false;
    }

    private static int bindGroupCount(long compiler, long resources, int groups, MemoryStack stack) {
        int[] slots = new int[3];
        ResourceVisitor collect = (id, set, binding) -> {
            if (id != groups && (set == CS.srvSpace || set == CS.uboSpace))
                slots[set] = Math.max(slots[set], binding + 1);
        };
        forEachResource(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack, collect);
        forEachResource(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, stack, collect);
        forEachResource(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, stack, collect);
        forEachResource(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE, stack, collect);
        forEachResource(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, collect);
        Spvc.spvc_compiler_set_name(compiler, groups, "actiniumDispatch" + groups);
        Spvc.spvc_compiler_set_decoration(compiler, groups, Spv.SpvDecorationDescriptorSet, CS.uboSpace);
        Spvc.spvc_compiler_set_decoration(compiler, groups, Spv.SpvDecorationBinding, slots[CS.uboSpace]);
        return slots[CS.srvSpace];
    }

    // DispatchIndirect can consume commands written earlier on the GPU. Keep the byte offset beside the direct counts.
    private static String selectGroupCount(String hlsl, int groups, int commandSlot) {
        String name = "actiniumDispatch" + groups;
        var member = Pattern.compile("cbuffer " + name + " : register\\(b\\d+, space2\\)\\s*\\{\\s*uint3 (\\w+) : packoffset\\(c0\\);\\s*};").matcher(hlsl);
        if (!member.find()) throw new IllegalStateException("Missing SPIRV-Cross workgroup count block " + name);
        String count = member.group(1);
        String block = member.group().replace("uint3 " + count, "uint4 " + name + "Args");
        return hlsl.substring(0, member.start()) + block + "\nByteAddressBuffer " + name + "Buffer : register(t" + commandSlot + ", space0);\n"
            + "#define " + count + " (" + name + "Args.w == 0 ? " + name + "Args.xyz : " + name + "Buffer.Load3(" + name + "Args.w & ~1u))\n"
            + hlsl.substring(member.end());
    }

    private static final Pattern STORAGE_UAV = Pattern.compile(
        "(?m)^(globallycoherent )?RWByteAddressBuffer (\\w+) : register\\((u\\d+, space\\d+)\\);");

    /** HLSL needs one declaration per UAV register. All typed SSBO accesses already use byte offsets here. */
    private static String mergeStorageAliases(String source) {
        var matcher = STORAGE_UAV.matcher(source);
        var declarations = new HashMap<String, String>();
        boolean shared = false;
        while (matcher.find()) {
            String register = matcher.group(3);
            String previous = declarations.putIfAbsent(register, matcher.group(2));
            if (previous != null) {
                shared = true;
                if (matcher.group(1) != null) declarations.put(register, matcher.group(2));
            }
        }
        if (!shared) return source;
        return matcher.reset().replaceAll(m -> {
            String name = declarations.get(m.group(3));
            return name.equals(m.group(2)) ? m.group() : "#define " + m.group(2) + " " + name;
        });
    }

    private record StageBindingLayout(int execModel, int srvSpace, int uboSpace, int uavSpace) {}

    private static final StageBindingLayout VS = new StageBindingLayout(Spv.SpvExecutionModelVertex,    0, 1, -1);
    private static final StageBindingLayout FS = new StageBindingLayout(Spv.SpvExecutionModelFragment,  2, 3, -1);
    private static final StageBindingLayout CS = new StageBindingLayout(Spv.SpvExecutionModelGLCompute, 0, 2,  1);

    private static StageBindingLayout layoutFor(int glShaderType) {
        return switch (glShaderType) {
            case GL20.GL_VERTEX_SHADER   -> VS;
            case GL20.GL_FRAGMENT_SHADER -> FS;
            case GL43.GL_COMPUTE_SHADER  -> CS;
            default -> throw new UnsupportedOperationException("Unsupported shader type: 0x" + Integer.toHexString(glShaderType));
        };
    }

    private enum ResourceClass { SRV_WITH_SAMPLER, CBV }

    @FunctionalInterface
    private interface ReadOnlyClassifier {
        boolean isReadOnly(long compiler, int spvId, MemoryStack stack);
    }

    private static void addStageBindings(long compiler, long resources, StageBindingLayout layout, MemoryStack stack) {
        // Splitting integer samplers also splits float pairs. SPIRV-Cross replaces the entire remap for a shared set and binding.
        addBindingsForType(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE, layout, stack, ResourceClass.SRV_WITH_SAMPLER, layout.srvSpace);
        addBindingsForType(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS, layout, stack, ResourceClass.SRV_WITH_SAMPLER, layout.srvSpace);
        addBindingsForType(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE, layout, stack, ResourceClass.SRV_WITH_SAMPLER, layout.srvSpace);
        addBindingsForType(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, layout, stack, ResourceClass.CBV, layout.uboSpace);
        addStorageBindings(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE,  layout, stack, (c, id, st) -> Spvc.spvc_compiler_has_decoration(c, id, Spv.SpvDecorationNonWritable));
        addStorageBindings(compiler, resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, layout, stack, SpirvReflector::isStorageBufferReadOnly);
    }

    private static void addBindingsForType(long compiler, long resources, int resourceType, StageBindingLayout layout, MemoryStack stack, ResourceClass cls, int space) {
        forEachResource(compiler, resources, resourceType, stack, (spvId, set, binding) -> {
            final SpvcHLSLResourceBinding b = SpvcHLSLResourceBinding.calloc(stack);
            Spvc.spvc_hlsl_resource_binding_init(b);
            b.stage(layout.execModel).desc_set(set).binding(binding);
            switch (cls) {
                case SRV_WITH_SAMPLER -> {
                    b.srv().set(space, binding);
                    b.sampler().set(space, binding);
                }
                case CBV -> b.cbv().set(space, binding);
            }
            if (Spvc.spvc_compiler_hlsl_add_resource_binding(compiler, b) != Spvc.SPVC_SUCCESS) {
                LOG.warn("hlsl_add_resource_binding failed: stage=0x{} cls={} id={} set={} binding={}", Integer.toHexString(layout.execModel), cls, spvId, set, binding);
            }
        });
    }

    private static void addStorageBindings(long compiler, long resources, int resourceType, StageBindingLayout layout, MemoryStack stack, ReadOnlyClassifier classifier) {
        forEachResource(compiler, resources, resourceType, stack, (spvId, set, binding) -> {
            final boolean readOnly = classifier.isReadOnly(compiler, spvId, stack);
            final SpvcHLSLResourceBinding b = SpvcHLSLResourceBinding.calloc(stack);
            Spvc.spvc_hlsl_resource_binding_init(b);
            b.stage(layout.execModel).desc_set(set).binding(binding);
            if (readOnly || layout.uavSpace < 0) {
                b.srv().set(layout.srvSpace, binding);
            } else {
                b.uav().set(layout.uavSpace, binding);
            }
            if (Spvc.spvc_compiler_hlsl_add_resource_binding(compiler, b) != Spvc.SPVC_SUCCESS) {
                LOG.warn("hlsl_add_resource_binding (storage) failed: stage=0x{} type=0x{} id={} set={} binding={} ro={}", Integer.toHexString(layout.execModel), Integer.toHexString(resourceType), spvId, set, binding, readOnly);
            }
        });
    }

    @FunctionalInterface
    private interface ResourceVisitor { void accept(int spvId, int set, int binding); }

    private static void forEachResource(long compiler, long resources, int resourceType, MemoryStack stack, ResourceVisitor visitor) {
        final PointerBuffer pList = stack.pointers(0);
        final PointerBuffer pCount = stack.pointers(0);
        if (Spvc.spvc_resources_get_resource_list_for_type(resources, resourceType, pList, pCount) != Spvc.SPVC_SUCCESS) return;
        final int count = (int) pCount.get(0);
        if (count == 0) return;
        final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(pList.get(0), count);
        for (int i = 0; i < count; i++) {
            final int spvId = list.get(i).id();
            final int set     = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationDescriptorSet);
            final int binding = Spvc.spvc_compiler_get_decoration(compiler, spvId, Spv.SpvDecorationBinding);
            visitor.accept(spvId, set, binding);
        }
    }
}
