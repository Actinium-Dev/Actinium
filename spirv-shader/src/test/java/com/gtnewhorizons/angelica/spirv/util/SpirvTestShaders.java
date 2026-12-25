package com.gtnewhorizons.angelica.spirv.util;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.fail;

public final class SpirvTestShaders {

    private SpirvTestShaders() {}

    /** Caller frees the result. */
    public static ByteBuffer compileOrFail(String source, int shaderKind) {
        return compileOrFail(source, shaderKind, SpirvCompiler.Options.vulkanForced460Core());
    }

    public static ByteBuffer compileOrFail(String source, int shaderKind, SpirvCompiler.Options options) {
        final SpirvCompiler.Result r = SpirvCompiler.compile(source, shaderKind, "test_shader", options, false);
        if (r.spirv() == null) fail("shader compilation failed: " + r.error() + "\nsource:\n" + source);
        return r.spirv();
    }
}
