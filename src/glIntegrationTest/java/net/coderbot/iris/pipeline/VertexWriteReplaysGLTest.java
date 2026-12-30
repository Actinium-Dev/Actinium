package net.coderbot.iris.pipeline;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;

import java.util.Arrays;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class VertexWriteReplaysGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void explicitFieldOverridesTheDefaultTextureForReplayOnlySamplerArrays() {
        assumeTrue(GL.getCapabilities().OpenGL46);
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var source = RwImageStoreExtractor.tryExtractVertexReplay("""
            #version 460 core
            uniform sampler2D detail[1];
            struct Material { sampler2D mask[2]; };
            uniform Material paint[2];
            layout(rgba32f) writeonly uniform image2D result;
            void main() {
                gl_Position = vec4(1);
                imageStore(result, ivec2(0), texelFetch(detail[0], ivec2(0), 0)
                    + texelFetch(paint[0].mask[0], ivec2(0), 0)
                    + texelFetch(paint[0].mask[1], ivec2(0), 0)
                    + texelFetch(paint[1].mask[1], ivec2(0), 0));
            }
            """);
        var replays = new VertexWriteReplays();
        IntSupplier world = () -> 1;
        IntSupplier override = () -> 2;
        try (var pending = replays.prepare("vertex_replay", source.computeSource(), (samplers, images) -> {
            images.addTextureImage(() -> 3, InternalTextureFormat.RGBA32F, "result");
            samplers.addDefaultSampler(world, "gtexture");
            assertTrue(samplers.hasSampler("paint[0].mask[1]"));
            assertTrue(samplers.addDynamicSampler(override, "paint[0].mask", "paint[1].mask[1]"));
        })) {
            var setup = pending.link.setup();
            var names = Arrays.asList(setup.samplerNames());
            assertSame(world, setup.samplerTextures()[names.indexOf("detail[0]")]);
            assertSame(override, setup.samplerTextures()[names.indexOf("paint[0].mask[0]")]);
            assertSame(world, setup.samplerTextures()[names.indexOf("paint[0].mask[1]")]);
            assertSame(override, setup.samplerTextures()[names.indexOf("paint[1].mask[1]")]);
        }
    }
}
