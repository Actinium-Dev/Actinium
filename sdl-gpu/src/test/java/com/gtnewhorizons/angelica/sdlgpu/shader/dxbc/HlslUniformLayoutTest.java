package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.SPV;
import org.lwjgl.util.shaderc.SPVBinary;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memByteBuffer;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;

class HlslUniformLayoutTest {
    @Test
    void uniformAndLocalConstructorsCanShareOneStructType() {
        // GLSL front ends may emit separate types for the uniform and local values.
        String shader = """
            OpCapability Shader
            OpMemoryModel Logical GLSL450
            OpEntryPoint Fragment %main "main" %color
            OpExecutionMode %main OriginUpperLeft
            OpDecorate %color Location 0
            OpDecorate %settings DescriptorSet 3
            OpDecorate %settings Binding 0
            OpDecorate %Block Block
            OpMemberDecorate %Block 0 Offset 0
            OpMemberDecorate %Tap 0 Offset 0
            OpMemberDecorate %Tap 1 Offset 8
            OpDecorate %scale SpecId 0
            %void = OpTypeVoid
            %fn = OpTypeFunction %void
            %float = OpTypeFloat 32
            %vec2 = OpTypeVector %float 2
            %vec4 = OpTypeVector %float 4
            %Tap = OpTypeStruct %float %vec2
            %Block = OpTypeStruct %Tap
            %int = OpTypeInt 32 1
            %zero = OpConstant %int 0
            %uniform = OpTypePointer Uniform %Block
            %tapPtr = OpTypePointer Uniform %Tap
            %output = OpTypePointer Output %vec4
            %settings = OpVariable %uniform Uniform
            %color = OpVariable %output Output
            %one = OpConstant %float 1
            %scale = OpSpecConstant %float 2
            %uv = OpConstantComposite %vec2 %one %one
            %fixed = OpConstantComposite %Tap %one %uv
            %special = OpSpecConstantComposite %Tap %scale %uv
            %w = OpSpecConstantOp %float CompositeExtract %special 1 1
            %main = OpFunction %void None %fn
            %entry = OpLabel
            %addr = OpAccessChain %tapPtr %settings %zero
            %input = OpLoad %Tap %addr
            %coords = OpCompositeExtract %vec2 %input 1
            %dynamic = OpCompositeConstruct %Tap %scale %coords
            %x = OpCompositeExtract %float %dynamic 1 0
            %y = OpCompositeExtract %float %fixed 1 1
            %z = OpCompositeExtract %float %special 1 0
            %pixel = OpCompositeConstruct %vec4 %x %y %z %w
            OpStore %color %pixel
            OpReturn
            OpFunctionEnd
            """;
        long context = SPV.spvContextCreate(SPV.SPV_ENV_VULKAN_1_0);
        try (var stack = MemoryStack.stackPush()) {
            var result = stack.mallocPointer(1);
            assertEquals(SPV.SPV_SUCCESS, SPV.spvTextToBinary(context, shader, result, null));
            var binary = SPVBinary.create(result.get(0));
            try {
                var input = binary.code();
                assertEquals(SPV.SPV_SUCCESS, SPV.spvValidateBinary(context, input, null));
                var padded = HlslUniformLayout.pad(input);
                try {
                    assertEquals(SPV.SPV_SUCCESS, SPV.spvValidateBinary(context, padded, null));
                } finally {
                    if (padded != input) memFree(padded);
                }
                DxbcCrossCompile.compileToHlsl(memByteBuffer(input), GL20.GL_FRAGMENT_SHADER);
            } finally {
                SPV.spvBinaryDestroy(binary);
            }
        } finally {
            SPV.spvContextDestroy(context);
        }
    }
}
