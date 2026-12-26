package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.spirv.patch.SpirvPatcher;
import com.gtnewhorizons.angelica.spirv.reflect.BlockReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.UboMember;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

import java.util.List;
import java.util.Set;

import static com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector.BLOCK_COUNT;

public final class ProgramLinker {
    private ProgramLinker() {}

    public static void applyStageImages(LinkedProgram prog, StageReflection stage, boolean vertex) {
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
                read[i] = !stage.unusedSamplerNames().contains(name);
                prog.hasReadMovedSamplers |= read[i];
                prog.allSamplerNames.add(original);
            } else {
                names.add(name);
                prog.allImageNames.add(name);
            }
        }
        if (vertex) {
            prog.vertexImageNames = names;
            prog.vertexImageIsMovedSampler = moved;
            prog.vertexMovedSamplerRead = read;
        } else {
            prog.fragmentImageNames = names;
            prog.fragmentImageIsMovedSampler = moved;
            prog.fragmentMovedSamplerRead = read;
        }
    }

    public static void registerMovedSamplerLocations(LinkedProgram prog, List<String> imageNames, boolean[] read) {
        for (int i = 0; i < read.length; i++) {
            if (read[i]) ensureLocation(prog, imageNames.get(i));
        }
    }

    public static final class UniformDeclarationConflict extends RuntimeException {
        private UniformDeclarationConflict(String name, UniformMemberInfo previous, UboMember member) {
            super("Uniform '" + name + "' has conflicting declarations: "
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

    public static void applyUboMembers(LinkedProgram prog, StageReflection refl, boolean isVertex) {
        if (refl.uboSize() > 0) {
            if (isVertex) prog.vertexUboSize = refl.uboSize();
            else prog.fragmentUboSize = refl.uboSize();
        }
        for (UboMember m : refl.uboMembers()) {
            final int loc = ensureLocation(prog, m);
            final UniformMemberInfo info = new UniformMemberInfo(
                m.offset(), m.size(), m.arrayStride(), isVertex,
                m.vectorSize(), m.columns(), m.baseType(), m.arrayLen()
            );
            prog.locationToMemberInfo.put(loc, info);
            if (isVertex) prog.vertexMemberInfo.put(loc, info);
            else prog.fragmentMemberInfo.put(loc, info);
        }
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
        final int existing = prog.nameToLocation.getInt(name);
        return existing == -1 ? allocateLocations(prog, name, 0) : existing;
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

    public static void registerSamplerLocations(LinkedProgram prog, StageReflection... stages) {
        final Set<String> read = new ObjectOpenHashSet<>();
        for (StageReflection stage : stages) {
            for (String name : stage.samplerNames()) {
                if (!stage.unusedSamplerNames().contains(name)) read.add(name);
            }
        }
        for (String name : prog.allSamplerNames) {
            if (read.contains(name)) ensureLocation(prog, name);
        }
    }

    public static void applyAttribLocationsAndInputMask(LinkedProgram prog, StageReflection vs) {
        prog.resolvedAttribLocations.clear();
        prog.activeAttribNames = null;
        prog.vertexInputMask = SpirvPatcher.patchAttribLocations(prog.vertexSpirv, vs, prog.attribLocationBindings,
            prog.vertexInputVecSize, prog.vertexInputBaseType, prog.vertexInputName, prog.resolvedAttribLocations);
    }

    public static void linkCompute(LinkedProgram prog, StageReflection refl, Set<String> boolUniforms) {
        prog.vertexSamplerNames = List.of();
        prog.fragmentSamplerNames = refl.samplerNames();
        prog.allSamplerNames.clear();
        prog.allSamplerNames.addAll(refl.samplerNames());
        prog.vertexImageNames = List.of();
        prog.vertexImageIsMovedSampler = LinkedProgram.NO_FLAGS;
        prog.vertexMovedSamplerRead = LinkedProgram.NO_FLAGS;
        prog.allImageNames.clear();
        prog.hasReadMovedSamplers = false;
        applyStageImages(prog, refl, false);
        prog.imageTextureUnits.clear();
        prog.boolUniforms.clear();
        prog.boolUniforms.addAll(boolUniforms);

        applyUboMembers(prog, refl, false);
        registerExtraNames(prog, refl);
        registerSamplerLocations(prog, refl);
        registerMovedSamplerLocations(prog, prog.fragmentImageNames, prog.fragmentMovedSamplerRead);
        for (final String name : prog.allImageNames) ensureLocation(prog, name);
        prog.buildUniformSlotArrays();
    }
}
