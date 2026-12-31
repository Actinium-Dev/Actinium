package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureBuffer;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker;
import com.gtnewhorizons.angelica.spirv.transform.BufferSamplers;
import org.lwjgl.opengl.GL31;

import java.util.regex.Pattern;

/** Connects a lowered storage block to the sampler uniform selected by the application. */
public record BufferSampler(int unitLocation, int parameters, int initialUnit) {
    private static final Pattern PARAMETER = Pattern.compile(BufferSamplers.PREFIX + "(VERTEX|FRAGMENT|COMPUTE)_([0-9]{1,2})_([0-9]{1,2})_(.+)");
    public static void link(ShaderManager.ProgramObject program) {
        int count = program.nextUniformLocation;
        for (int location = 0; location < count; location++) {
            String key = program.locationToName.get(location);
            if (key == null || !key.startsWith(BufferSamplers.PREFIX)) continue;
            var match = PARAMETER.matcher(key);
            if (!match.matches()) continue;
            int slot = Integer.parseInt(match.group(2)) - BufferSamplers.FIRST_BINDING;
            if (slot < 0 || slot >= ContextState.MAX_STORAGE_BUFFERS_PER_STAGE) continue;
            String name = match.group(4);
            program.allSamplerNames.add(name);
            int unit = ProgramLinker.ensureLocation(program, name);
            boolean fragment = match.group(1).equals("FRAGMENT");
            if (program.bufferSamplers == null) program.bufferSamplers = new BufferSampler[2][ContextState.MAX_STORAGE_BUFFERS_PER_STAGE];
            program.bufferSamplers[fragment ? 1 : 0][slot] = new BufferSampler(unit, location, Integer.parseInt(match.group(3)));
        }
    }

    public static int resolve(ContextState state, ResourceManager resources, boolean fragment, int slot) {
        var program = state.boundProgramObj;
        int index = slot - BufferSamplers.FIRST_BINDING;
        if (program.bufferSamplers == null || index < 0 || index >= ContextState.MAX_STORAGE_BUFFERS_PER_STAGE) {
            throw new IllegalArgumentException("Invalid texture buffer slot " + slot);
        }
        var sampler = program.bufferSamplers[fragment ? 1 : 0][index];
        if (sampler == null) throw new IllegalArgumentException("Missing texture buffer uniform at slot " + slot);
        int unit = program.locationSamplerUnit[sampler.unitLocation];
        if (unit < 0) unit = sampler.initialUnit;
        int texture = state.boundTexture(unit, GL31.GL_TEXTURE_BUFFER);
        TextureBuffer view = resources.textureBuffer(texture);
        var staging = state.uniformStaging(program);
        if (view == null) {
            staging.setTextureBuffer(program, sampler.parameters, null, 0);
            return 0;
        }
        staging.setTextureBuffer(program, sampler.parameters, view, resources.getBufferSize(view.buffer()));
        return view.buffer();
    }
}
