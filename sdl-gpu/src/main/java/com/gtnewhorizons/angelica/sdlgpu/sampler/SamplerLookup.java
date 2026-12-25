package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import it.unimi.dsi.fastutil.objects.Object2IntMap;

import java.util.List;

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
        final int[] bindings = (fragment ? prog.fragmentGraphicsBindingMap : prog.vertexGraphicsBindingMap).roStorageTextureGlSlots();
        return prog.imageTextureUnits.getOrDefault(name, slot < bindings.length ? bindings[slot] : 0);
    }

    public static int imageSlotTexture(ContextState st, ShaderManager.ProgramObject prog, boolean fragment, int slot) {
        final int unit = imageSlotUnit(prog, fragment, slot);
        if ((fragment ? prog.fragmentImageIsMovedSampler : prog.vertexImageIsMovedSampler)[slot]) return st.boundTexture(unit);
        return unit >= 0 && unit < ContextState.MAX_IMAGE_UNITS ? st.boundStorageTextureByUnit[unit] : 0;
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
