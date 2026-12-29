package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.shaderpack.texture.TextureStage;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class NullInitializerTest {
    @Test
    void computeKeepsArrayAndStructInitializersAndEmptyControlBlocks() {
        RenderSystem.initializeGlslCapabilityForTesting(460);
        String source = """
            #version 450 core
            #extension GL_EXT_null_initializer : require
            layout(local_size_x=8) in;
            struct Cell { vec4 color; int index[2]; };
            struct Row { Cell cells[8]; };
            shared Row block = { };
            Cell globalCell = { /* zero */ };
            layout(std430, binding=0) buffer Output { vec4 result; };
            vec4 lookup(int slot) {
                Cell temp[2] = {};
                if (slot == 0) { {} }
                return temp[slot].color;
            }
            void main() {
                block.cells[gl_LocalInvocationIndex].color.x += 0.25;
                barrier();
                if (gl_LocalInvocationIndex == 0) result = block.cells[7].color + globalCell.color + lookup(1);
            }
            """;
        String transformed = TransformPatcher.patchCompute("setup", source, TextureStage.SETUP, null);
        SdlShaderTransformsTest.assertCompiles(transformed, GL43.GL_COMPUTE_SHADER);
    }

    @Test
    void fragmentStorageReplayKeepsTheExtensionAndAggregateDeclarations() {
        String source = """
            #version 450 core
            #extension GL_EXT_null_initializer : enable
            layout(rgba32f) uniform image2D marks;
            layout(location=0) out vec4 outputColor;
            vec4 offset = {}, extra[2] = {};
            void main() {
                vec4 value = {};
                value += extra[0] + offset + vec4(0.25);
                imageStore(marks, ivec2(gl_FragCoord.xy), value);
                outputColor = value;
            }
            """;
        var result = RwImageStoreExtractor.tryExtract(source, PatchShaderType.FRAGMENT, "composite");
        assertNotNull(result);
        SdlShaderTransformsTest.assertCompiles(result.strippedSource(), GL20.GL_FRAGMENT_SHADER);
        SdlShaderTransformsTest.assertCompiles(result.computeSource(), GL43.GL_COMPUTE_SHADER);
    }
}
