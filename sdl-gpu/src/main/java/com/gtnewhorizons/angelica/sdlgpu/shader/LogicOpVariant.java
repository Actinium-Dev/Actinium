package com.gtnewhorizons.angelica.sdlgpu.shader;

import java.nio.ByteBuffer;

public final class LogicOpVariant {
    ByteBuffer spirv;
    public long sdlShader;
    public int numSamplers;
    public int baseSamplers;
    public byte[] dstLocation;
}
