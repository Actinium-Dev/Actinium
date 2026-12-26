package net.coderbot.iris.gl.shader;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import org.junit.jupiter.api.Test;
import org.lwjgl.LWJGLUtil;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mockStatic;

class StandardMacrosBackendTest {
    private static final String SOURCE = """
        #if defined(MC_OS_MAC) && defined(IS_ANGELICA_SDLGPU)
        apple_with_backend
        #elif defined(MC_OS_MAC)
        apple_gl
        #elif defined(MC_OS_LINUX) && defined(IS_ANGELICA_SDLGPU) && defined(EXTRA_BACKEND_FEATURE)
        translated
        #elif defined(MC_OS_WINDOWS) && defined(IS_ANGELICA_SDLGPU)
        windows
        #endif
        """;

    @Test
    void backendDefinesAndMacOsOverrideReachPackConditionalsIndependently() {
        assertEquals("apple_gl", preprocess(LWJGLUtil.PLATFORM_MACOSX));
        try (var capabilities = mockStatic(RenderSystem.class)) {
            capabilities.when(RenderSystem::shaderPackMacros).thenReturn(List.of("IS_ANGELICA_SDLGPU", "EXTRA_BACKEND_FEATURE"));
            assertEquals("apple_with_backend", preprocess(LWJGLUtil.PLATFORM_MACOSX));
            capabilities.when(RenderSystem::hidesMacOsFromShaderPacks).thenReturn(true);
            assertEquals("translated", preprocess(LWJGLUtil.PLATFORM_MACOSX));
            assertEquals("windows", preprocess(LWJGLUtil.PLATFORM_WINDOWS));
        }
    }

    private static String preprocess(int platform) {
        var defines = new ArrayList<StringPair>();
        StandardMacros.addBackendDefines(defines, platform);
        return JcppProcessor.glslPreprocessSource(SOURCE, defines).trim();
    }
}
