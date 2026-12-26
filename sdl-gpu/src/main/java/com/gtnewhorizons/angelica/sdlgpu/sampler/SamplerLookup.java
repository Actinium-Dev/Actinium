package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ComputeBindingMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class SamplerLookup {
    private static final int[] EMPTY_UNITS = new int[0];
    private SamplerLookup() {}

    public static int[] resolvedUnits(ShaderManager.ProgramObject prog, boolean fragment) {
        refresh(prog);
        return fragment ? prog.fragmentSamplerUnits : prog.vertexSamplerUnits;
    }

    public static int[] movedSamplerUnits(ShaderManager.ProgramObject prog, boolean fragment) {
        refresh(prog);
        return fragment ? prog.fragmentMovedSamplerUnits : prog.vertexMovedSamplerUnits;
    }

    static int imageSlotUnit(ShaderManager.ProgramObject prog, boolean fragment, int slot) {
        if ((fragment ? prog.fragmentImageIsMovedSampler : prog.vertexImageIsMovedSampler)[slot]) {
            return movedSamplerUnits(prog, fragment)[slot];
        }
        final String name = (fragment ? prog.fragmentImageNames : prog.vertexImageNames).get(slot);
        return prog.imageTextureUnits.getOrDefault(name, 0);
    }

    public static int imageSlotTexture(ContextState st, ShaderManager.ProgramObject prog, boolean fragment, int slot) {
        final int unit = imageSlotUnit(prog, fragment, slot);
        if ((fragment ? prog.fragmentImageIsMovedSampler : prog.vertexImageIsMovedSampler)[slot]) return st.boundTexture(unit, GL11.GL_TEXTURE_2D);
        return unit >= 0 && unit < ContextState.MAX_IMAGE_UNITS ? st.boundStorageTextureByUnit[unit] : 0;
    }

    private record Targets(int[] vertex, int[] fragment) {
        private Targets(ShaderManager.ProgramObject program) {
            this(samplerTargets(program.vertex.spirv), samplerTargets(program.fragment.spirv));
        }
    }

    private static final Map<ShaderManager.ProgramObject, Targets> TARGETS = new WeakHashMap<>();
    private static final int[] DEFAULT_TARGETS = new int[ContextState.MAX_SAMPLERS];

    public static int[] resolvedTargets(ContextState state, ShaderManager.ProgramObject program, boolean fragment) {
        if (state.samplerTargetProgram != program) {
            final Targets targets;
            synchronized (TARGETS) {
                targets = TARGETS.computeIfAbsent(program, Targets::new);
            }
            state.vertexSamplerTargets = targets.vertex();
            state.fragmentSamplerTargets = targets.fragment();
            state.samplerTargetProgram = program;
        }
        return fragment ? state.fragmentSamplerTargets : state.vertexSamplerTargets;
    }

    public static int computeUnit(ShaderManager.ProgramObject program, ComputeBindingMap map, int slot) {
        return program.samplerTextureUnits.getOrDefault(map.samplerNames()[slot], map.samplerGlSlots()[slot]);
    }

    public static int[] samplerTargets(ByteBuffer module) {
        if (module == null) return DEFAULT_TARGETS;
        final IntBuffer words = module.asIntBuffer();
        final int[] imageTargets = new int[words.get(3)];
        final int[] samplerTypes = new int[imageTargets.length];
        final int[] bindings = new int[imageTargets.length];
        final int[] targets = new int[ContextState.MAX_SAMPLERS];
        Arrays.fill(bindings, -1);
        for (int offset = 5; offset < words.limit(); offset += words.get(offset) >>> 16) {
            switch (words.get(offset) & 0xFFFF) {
                case Spv.SpvOpDecorate -> {
                    if (words.get(offset + 2) == Spv.SpvDecorationBinding) bindings[words.get(offset + 1)] = words.get(offset + 3);
                }
                case Spv.SpvOpTypeImage -> imageTargets[words.get(offset + 1)] = TextureTargets.index(textureTarget(
                    words.get(offset + 3), words.get(offset + 5) != 0, words.get(offset + 6) != 0));
                case Spv.SpvOpTypeSampledImage -> samplerTypes[words.get(offset + 1)] = imageTargets[words.get(offset + 2)] + 1;
                case Spv.SpvOpTypeArray, Spv.SpvOpTypeRuntimeArray -> samplerTypes[words.get(offset + 1)] = samplerTypes[words.get(offset + 2)];
                case Spv.SpvOpTypePointer -> samplerTypes[words.get(offset + 1)] = samplerTypes[words.get(offset + 3)];
                case Spv.SpvOpVariable -> {
                    final int slot = bindings[words.get(offset + 2)];
                    final int target = samplerTypes[words.get(offset + 1)];
                    if (slot >= 0 && slot < targets.length && target > 0) targets[slot] = target - 1;
                }
            }
        }
        return targets;
    }

    private static int textureTarget(int dimension, boolean arrayed, boolean multisample) {
        return switch (dimension) {
            case Spv.SpvDim1D -> arrayed ? GL30.GL_TEXTURE_1D_ARRAY : GL11.GL_TEXTURE_1D;
            case Spv.SpvDim2D -> multisample
                ? arrayed ? GL32.GL_TEXTURE_2D_MULTISAMPLE_ARRAY : GL32.GL_TEXTURE_2D_MULTISAMPLE
                : arrayed ? GL30.GL_TEXTURE_2D_ARRAY : GL11.GL_TEXTURE_2D;
            case Spv.SpvDim3D -> GL12.GL_TEXTURE_3D;
            case Spv.SpvDimCube -> arrayed ? GL40.GL_TEXTURE_CUBE_MAP_ARRAY : GL13.GL_TEXTURE_CUBE_MAP;
            case Spv.SpvDimRect -> GL31.GL_TEXTURE_RECTANGLE;
            case Spv.SpvDimBuffer -> GL31.GL_TEXTURE_BUFFER;
            default -> 0;
        };
    }

    private static void refresh(ShaderManager.ProgramObject prog) {
        if (!prog.samplerUnitsDirty) return;
        prog.vertexSamplerUnits = resolveStage(prog.vertexSamplerNames, prog.samplerTextureUnits, prog.vertexResources.numSamplers());
        prog.fragmentSamplerUnits = resolveStage(prog.fragmentSamplerNames, prog.samplerTextureUnits, prog.fragmentResources.numSamplers());
        prog.vertexMovedSamplerUnits = resolveMoved(prog.vertexImageNames, prog.vertexMovedSamplerRead, prog.samplerTextureUnits);
        prog.fragmentMovedSamplerUnits = resolveMoved(prog.fragmentImageNames, prog.fragmentMovedSamplerRead, prog.samplerTextureUnits);
        prog.samplerUnitsDirty = false;
        prog.samplerUnitsGeneration++;
    }

    private static int[] resolveStage(List<String> samplerNames, Object2IntMap<String> textureUnits, int samplerCount) {
        if (samplerCount <= 0) return EMPTY_UNITS;
        final int[] units = new int[samplerCount];
        for (int i = 0; i < samplerCount; i++) {
            units[i] = getSamplerTextureUnit(samplerNames, textureUnits, i);
        }
        return units;
    }

    private static int[] resolveMoved(List<String> imageNames, boolean[] read, Object2IntMap<String> textureUnits) {
        if (read.length == 0) return EMPTY_UNITS;
        final int[] units = new int[read.length];
        for (int i = 0; i < units.length; i++) {
            units[i] = read[i] ? getSamplerTextureUnit(imageNames, textureUnits, i) : -1;
        }
        return units;
    }

    public static int getSamplerTextureUnit(List<String> samplerNames, Object2IntMap<String> textureUnits, int bindingIndex) {
        if (bindingIndex >= samplerNames.size()) return 0;
        final String name = samplerNames.get(bindingIndex);
        final int unit = textureUnits.getInt(name);
        return unit != -1 ? unit : 0;
    }
}
