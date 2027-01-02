package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.BlockReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.lwjgl.util.spvc.Spvc;

import java.util.List;
import java.util.Set;

import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_COUNT;

public final class ProgramLinker {
    private static final ShaderType[] PIPELINE_ORDER = {
        ShaderType.VERTEX, ShaderType.TESSELATION_CONTROL, ShaderType.TESSELATION_EVAL, ShaderType.GEOMETRY, ShaderType.FRAGMENT
    };
    private static final int PRE_RASTER_STAGE_COUNT = PIPELINE_ORDER.length - 1;

    private ProgramLinker() {}

    public static void linkVaryings(LinkedProgram prog) {
        StageProgram producer = null;
        for (ShaderType type : PIPELINE_ORDER) {
            final StageProgram consumer = prog.stages[type.ordinal()];
            if (consumer.spirv == null) continue;
            if (producer != null) SpirvPatcher.applyVaryingMatch(consumer.spirv, producer.reflection, consumer.reflection);
            producer = consumer;
        }
    }

    public static StageProgram lastPreRasterStage(LinkedProgram prog) {
        for (int i = PRE_RASTER_STAGE_COUNT - 1; i >= 0; i--) {
            final StageProgram stage = prog.stages[PIPELINE_ORDER[i].ordinal()];
            if (stage.spirv != null) return stage;
        }
        throw new IllegalStateException("Program has no vertex, tessellation or geometry stage");
    }

    public static void applyStageImages(LinkedProgram prog, StageReflection stage, ShaderType type) {
        for (String name : stage.samplerNames()) {
            if (stage.activeOpaque(name)) prog.allSamplerNames.add(name);
        }
        final List<String> reflected = stage.storageImageNames();
        final List<String> names = new ObjectArrayList<>(reflected.size());
        final boolean[] moved = new boolean[reflected.size()];
        final boolean[] read = new boolean[reflected.size()];
        for (int i = 0; i < reflected.size(); i++) {
            final String name = reflected.get(i);
            if (SamplerOverflow.isMoved(name)) {
                final String original = SamplerOverflow.originalName(name);
                names.add(original);
                moved[i] = true;
                read[i] = !stage.unusedOpaqueNames().contains(name);
                prog.hasReadMovedSamplers |= read[i];
                if (stage.activeOpaque(name)) prog.allSamplerNames.add(original);
            } else {
                names.add(name);
                if (stage.activeOpaque(name)) prog.allImageNames.add(name);
            }
        }
        final StageProgram target = prog.stages[type.ordinal()];
        target.imageNames = names;
        target.imageIsMovedSampler = moved;
        target.movedSamplerRead = read;
        if (type == ShaderType.VERTEX) {
            prog.vertexImageNames = names;
            prog.vertexImageIsMovedSampler = moved;
            prog.vertexMovedSamplerRead = read;
        } else if (type == ShaderType.FRAGMENT || type == ShaderType.COMPUTE) {
            prog.fragmentImageNames = names;
            prog.fragmentImageIsMovedSampler = moved;
            prog.fragmentMovedSamplerRead = read;
        }
    }

    public static final class UniformDeclarationConflict extends RuntimeException {
        private UniformDeclarationConflict(String name, UniformMemberInfo previous, UboMember member) {
            super("Uniform '" + GlslVulkanPreprocess.sourceName(name) + "' has conflicting declarations: "
                + describe(previous.baseType(), previous.vectorSize(), previous.columns(),
                    previous.arrayStride() > 0 ? previous.arrayLen() : 0)
                + " versus " + describe(member.baseType(), member.vectorSize(), member.columns(),
                    member.arrayStride() > 0 ? member.arrayLen() : 0));
        }

        private static String describe(int baseType, int rows, int columns, int arrayLen) {
            return "base type " + baseType + ", " + rows + "x" + columns
                + (arrayLen > 0 ? " array[" + arrayLen + "]" : " non-array");
        }
    }

    public static void applyUboMembers(LinkedProgram prog, StageReflection refl, ShaderType type) {
        applyUboMembers(prog, refl, type, null, Set.of());
    }

    /** Returns the byte offset of a backend-owned uniform without exposing it through the GL program API. */
    public static int applyUboMembers(LinkedProgram prog, StageReflection refl, ShaderType type, String privateName,
                                      Set<String> boolUniforms) {
        final StageProgram stage = prog.stages[type.ordinal()];
        stage.uboSize = refl.uboSize();
        if (type == ShaderType.VERTEX) prog.vertexUboSize = stage.uboSize;
        if (type == ShaderType.FRAGMENT || type == ShaderType.COMPUTE) prog.fragmentUboSize = stage.uboSize;
        int privateOffset = -1;
        for (UboMember member : refl.uboMembers()) {
            if (member.name().equals(privateName)) {
                privateOffset = member.offset();
                continue;
            }
            final UboMember m = declaredMember(member, boolUniforms);
            final int loc = ensureLocation(prog, m);
            putUboMember(prog, stage, loc, m);
        }
        return privateOffset;
    }

    public static void putUboMember(LinkedProgram program, StageProgram stage, int location, UboMember member) {
        final UniformMemberInfo info = new UniformMemberInfo(member.offset(), member.size(), member.arrayStride(),
            stage.type == ShaderType.VERTEX, member.vectorSize(), member.columns(), member.baseType(), member.arrayLen());
        program.locationToMemberInfo.put(location, info);
        stage.memberInfo.put(location, info);
    }

    private static UboMember declaredMember(UboMember member, Set<String> boolUniforms) {
        // Shaderc stores boolean block members as uint. Resolve the type before comparing stages.
        if (member.baseType() != Spvc.SPVC_BASETYPE_UINT32
            || !boolUniforms.contains(UniformNames.declaration(member.name()))) return member;
        return new UboMember(member.name(), member.offset(), member.size(), member.arrayStride(), member.vectorSize(),
            member.columns(), Spvc.SPVC_BASETYPE_BOOLEAN, member.arrayLen());
    }

    public static void applyBlockMembers(LinkedProgram prog, StageReflection refl) {
        for (int b = 0; b < BLOCK_COUNT; b++) {
            final BlockReflection block = refl.blocks()[b];
            if (block.members().isEmpty()) continue;
            prog.blockSize[b] = Math.max(prog.blockSize[b], block.size());
            prog.blockBinding[b] = block.binding();
            for (UboMember m : block.members()) {
                final int loc = ensureLocation(prog, m);
                if (prog.blockMemberInfo[b].containsKey(loc)) continue;
                prog.blockMemberInfo[b].put(loc, new UniformMemberInfo(
                    m.offset(), m.size(), m.arrayStride(), false,
                    m.vectorSize(), m.columns(), m.baseType(), m.arrayLen()));
            }
        }
    }

    public static void registerExtraNames(LinkedProgram prog, StageReflection refl) {
        for (String name : refl.extraUniformNames()) ensureLocation(prog, name);
    }

    public static int ensureLocation(LinkedProgram prog, String name) {
        return ensureLocation(prog, name, 0);
    }

    public static int ensureLocation(LinkedProgram prog, String name, int arrayLen) {
        final int existing = prog.nameToLocation.getInt(name);
        return existing == -1 ? allocateLocations(prog, name, arrayLen) : existing;
    }

    public static int ensureLocation(LinkedProgram prog, UboMember member) {
        final int arrayLen = member.arrayStride() > 0 ? member.arrayLen() : 0;
        final int existing = prog.nameToLocation.getInt(member.name());
        if (existing == -1) return allocateLocations(prog, member.name(), arrayLen);

        UniformMemberInfo previous = prog.locationToMemberInfo.get(existing);
        if (previous == null) previous = prog.anyBlockMemberInfo(existing);
        if (prog.arrayLenByLocation.get(existing) != arrayLen || previous.baseType() != member.baseType()
            || previous.vectorSize() != member.vectorSize() || previous.columns() != member.columns()) {
            throw new UniformDeclarationConflict(member.name(), previous, member);
        }
        return existing;
    }

    private static int allocateLocations(LinkedProgram prog, String name, int arrayLen) {
        final int loc = prog.nextUniformLocation;
        prog.nextUniformLocation += Math.max(1, arrayLen);
        prog.nameToLocation.put(name, loc);
        prog.locationToName.put(loc, name);
        for (int i = 1; i < arrayLen; i++) prog.locationToName.put(loc + i, name + "[" + i + "]");
        if (arrayLen > 0) prog.arrayLenByLocation.put(loc, arrayLen);
        return loc;
    }

    public static void registerOpaqueLocations(LinkedProgram prog) {
        registerOpaqueLocations(prog, prog.allSamplerNames);
        registerOpaqueLocations(prog, prog.allImageNames);
    }

    private static void registerOpaqueLocations(LinkedProgram prog, Set<String> names) {
        for (String name : names) {
            String base = LinkedProgram.splitOpaqueBase(name);
            if (base == null) {
                ensureLocation(prog, name);
            } else if (!prog.nameToLocation.containsKey(name)) {
                for (int i = 0; ; i++) {
                    String element = base + "[" + i + "]";
                    if (!names.contains(element)) break;
                    ensureLocation(prog, element);
                }
            }
        }
    }

    public static void applyAttribLocationsAndInputMask(LinkedProgram prog, StageReflection vs) {
        prog.resolvedAttribLocations.clear();
        prog.activeAttribNames = null;
        prog.vertexInputMask = SpirvPatcher.patchAttribLocations(prog.vertex.spirv, vs, prog.attribLocationBindings,
            prog.vertexInputVecSize, prog.vertexInputBaseType, prog.vertexInputName, prog.resolvedAttribLocations);
    }

    public static void linkCompute(LinkedProgram prog, StageReflection refl, Set<String> boolUniforms) {
        prog.compute.applyReflection(refl);
        prog.vertexSamplerNames = List.of();
        prog.fragmentSamplerNames = refl.samplerNames();
        prog.allSamplerNames.clear();
        prog.vertexImageNames = List.of();
        prog.vertexImageIsMovedSampler = LinkedProgram.NO_FLAGS;
        prog.vertexMovedSamplerRead = LinkedProgram.NO_FLAGS;
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        applyStageImages(prog, refl, ShaderType.COMPUTE);
        prog.imageTextureUnits.clear();

        applyUboMembers(prog, refl, ShaderType.COMPUTE, null, boolUniforms);
        registerExtraNames(prog, refl);
        registerOpaqueLocations(prog);
        prog.buildUniformSlotArrays();
    }
}
