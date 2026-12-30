package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.reflect.ResourceCounts;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

import java.nio.ByteBuffer;
import java.util.List;

public final class StageProgram {
    public final ShaderType type;
    public ByteBuffer spirv;
    public StageReflection reflection = StageReflection.EMPTY;
    public ResourceCounts resources = ResourceCounts.EMPTY;
    public List<String> samplerNames = List.of();
    public List<String> imageNames = List.of();
    public boolean[] imageIsMovedSampler = LinkedProgram.NO_FLAGS;
    public boolean[] movedSamplerRead = LinkedProgram.NO_FLAGS;
    public final Int2ObjectOpenHashMap<UniformMemberInfo> memberInfo = new Int2ObjectOpenHashMap<>();
    public UniformMemberInfo[] infoBySlot = LinkedProgram.EMPTY_INFO;
    public int uboSize;

    StageProgram(ShaderType type) {
        this.type = type;
    }

    public void applyReflection(StageReflection stageReflection) {
        reflection = stageReflection;
        resources = stageReflection.counts();
        samplerNames = stageReflection.samplerNames();
    }
}
