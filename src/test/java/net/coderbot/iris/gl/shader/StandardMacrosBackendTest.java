package net.coderbot.iris.gl.shader;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.config.IrisConfig;
import net.coderbot.iris.shaderpack.StringPair;
import net.coderbot.iris.shaderpack.preprocessor.JcppProcessor;
import net.coderbot.iris.shaderpack.preprocessor.PropertiesPreprocessor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.LWJGLUtil;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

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
    void unknownShaderChoiceSurvivesReloadAndUsesIrisCompatibility(@TempDir Path directory) throws IOException {
        var path = directory.resolve("shaders.properties");
        var config = new IrisConfig(path);
        config.initialize();
        assertUnknownShaderBranch(config, true, "known");
        config.setUnknown(true);
        var reopened = new IrisConfig(path);
        reopened.load();
        assertUnknownShaderBranch(reopened, true, "custom");
        assertUnknownShaderBranch(reopened, false, "known");
        reopened.setUnknown(false);
        config.load();
        assertUnknownShaderBranch(config, true, "known");
    }

    private static void assertUnknownShaderBranch(IrisConfig config, boolean iris, String expected) throws IOException {
        var defines = new ArrayList<StringPair>();
        StandardMacros.addShaderCompatibilityDefines(defines, iris, config.shouldAllowUnknownShaders(), false);
        String branches = """
            #ifdef ALLOWS_UNKNOWN_SHADERS
            %1$scustom
            #else
            %1$sknown
            #endif
            """;
        assertBranch(defines, branches, expected);
    }

    @Test
    void monocleBranchRequiresBothTheModAndIrisCompatibility() throws IOException {
        String branches = """
            #ifdef IS_MONOCLE
            %1$smonocle
            #else
            %1$sstandard
            #endif
            """;
        for (boolean iris : new boolean[]{true, false}) {
            var defines = new ArrayList<StringPair>();
            StandardMacros.addShaderCompatibilityDefines(defines, iris, false, false);
            assertBranch(defines, branches, "standard");
            StandardMacros.addShaderCompatibilityDefines(defines, iris, false, true);
            assertBranch(defines, branches, iris ? "monocle" : "standard");
        }
    }

    @Test
    void vulkanUsesIrisVersionsAndOnlyShaderExtensionsOnMac() throws IOException {
        String branches = """
            #if defined(MC_GL_VENDOR_NVIDIA) && defined(MC_GL_RENDERER_GEFORCE)
            #if defined(MC_OS_MAC_VK) && !defined(MC_OS_MAC) && !defined(MC_OS_LINUX) && defined(IRIS_VULKAN)
            #if MC_GL_VERSION == 0 && MC_GLSL_VERSION == 450 && defined(MC_GL_ARB_shader_image_load_store) && !defined(MC_GL_ARB_framebuffer_object)
            %1$smac_vulkan
            #endif
            #elif defined(MC_OS_LINUX) && !defined(IRIS_VULKAN) && MC_GL_VERSION == 460 && MC_GLSL_VERSION == 460 && defined(MC_GL_ARB_framebuffer_object) && !defined(MC_GL_ARB_shader_draw_parameters)
            %1$stranslated
            #endif
            #endif
            """;
        try (var capabilities = mockStatic(RenderSystem.class); var gl = mockStatic(GLSMQueries.class)) {
            capabilities.when(RenderSystem::hidesMacOsFromShaderPacks).thenReturn(true);
            capabilities.when(RenderSystem::shaderPackMacros).thenReturn(List.of("IS_ANGELICA_SDLGPU", "IRIS_VULKAN",
                "MC_GL_ARB_shader_image_load_store", "MC_GL_ARB_shader_draw_parameters"));
            emulateDesktopGl(capabilities, gl);
            var defines = new ArrayList<StringPair>();
            StandardMacros.addBackendDefines(defines, LWJGLUtil.PLATFORM_MACOSX, true);
            assertBranch(defines, branches, "mac_vulkan");
            defines.clear();
            StandardMacros.addBackendDefines(defines, LWJGLUtil.PLATFORM_MACOSX, false);
            assertBranch(defines, branches, "translated");
            defines.clear();
            capabilities.when(RenderSystem::shaderPackMacros).thenReturn(List.of("IS_ANGELICA_SDLGPU"));
            StandardMacros.addBackendDefines(defines, LWJGLUtil.PLATFORM_MACOSX, true);
            assertBranch(defines, branches, "translated");
        }
    }

    @Test
    void backendDefinesAndMacOsOverrideReachPackConditionalsIndependently() {
        try (var capabilities = mockStatic(RenderSystem.class); var gl = mockStatic(GLSMQueries.class)) {
            emulateDesktopGl(capabilities, gl);
            capabilities.when(RenderSystem::shaderPackMacros).thenReturn(List.of());
            assertEquals("apple_gl", preprocess(LWJGLUtil.PLATFORM_MACOSX));
            capabilities.when(RenderSystem::shaderPackMacros).thenReturn(List.of("IS_ANGELICA_SDLGPU", "EXTRA_BACKEND_FEATURE"));
            assertEquals("apple_with_backend", preprocess(LWJGLUtil.PLATFORM_MACOSX));
            capabilities.when(RenderSystem::hidesMacOsFromShaderPacks).thenReturn(true);
            assertEquals("translated", preprocess(LWJGLUtil.PLATFORM_MACOSX));
            assertEquals("windows", preprocess(LWJGLUtil.PLATFORM_WINDOWS));
        }
    }

    static Stream<Arguments> backendMacros() {
        var sdlVulkan = List.of("IS_ANGELICA_SDLGPU", "IRIS_VULKAN");
        return Stream.of(
            Arguments.of(sdlVulkan, true, "vulkan"),
            Arguments.of(sdlVulkan, false, "sdl"),
            Arguments.of(List.of("IS_ANGELICA_SDLGPU"), true, "sdl"),
            Arguments.of(List.of(), true, "opengl"));
    }

    @ParameterizedTest
    @CsvSource({"true,true,sorted", "true,false,unsorted", "false,true,legacy", "false,false,legacy"})
    void enablesPackBranchesForTheActiveSortingMode(boolean iris, boolean sorting, String expected) {
        var defines = new ArrayList<StringPair>();
        StandardMacros.addIrisDefines(defines, iris, sorting);
        String source = """
            #if defined(IS_IRIS) && IRIS_VERSION >= 11205 && defined(IRIS_REQUIRES_SEPARATE_ENTITY_DRAWS)
            #ifdef IRIS_HAS_TRANSLUCENCY_SORTING
            sorted
            #else
            unsorted
            #endif
            #else
            legacy
            #endif
            """;
        assertEquals(expected, JcppProcessor.glslPreprocessSource(source, defines).trim());
    }

    @ParameterizedTest
    @MethodSource("backendMacros")
    void packPropertiesAndGlslSelectTheSameDriver(List<String> macros, boolean defineIsIris, String expected)
            throws IOException {
        var defines = new ArrayList<StringPair>();
        try (var capabilities = mockStatic(RenderSystem.class); var gl = mockStatic(GLSMQueries.class)) {
            emulateDesktopGl(capabilities, gl);
            capabilities.when(RenderSystem::shaderPackMacros).thenReturn(macros);
            StandardMacros.addBackendDefines(defines, LWJGLUtil.PLATFORM_WINDOWS, defineIsIris);
        }
        String branches = """
            #if defined(IS_ANGELICA_SDLGPU) && defined(IRIS_VULKAN)
            %1$svulkan
            #elif defined(IS_ANGELICA_SDLGPU)
            %1$ssdl
            #else
            %1$sopengl
            #endif
            """;
        assertBranch(defines, branches, expected);
    }

    private static void emulateDesktopGl(MockedStatic<RenderSystem> capabilities, MockedStatic<GLSMQueries> gl) {
        capabilities.when(RenderSystem::getMaxGlslVersion).thenReturn(460);
        gl.when(() -> GLSMQueries.glGetString(GL11.GL_VERSION)).thenReturn("4.6");
        gl.when(() -> GLSMQueries.glGetString(GL11.GL_VENDOR)).thenReturn("NVIDIA Corporation");
        gl.when(() -> GLSMQueries.glGetString(GL11.GL_RENDERER)).thenReturn("NVIDIA GeForce RTX (SDL GPU/vulkan)");
        capabilities.when(() -> RenderSystem.parseGlVersionString("4.6")).thenReturn("460");
        gl.when(() -> GLSMQueries.glGetInteger(GL30.GL_NUM_EXTENSIONS)).thenReturn(2);
        gl.when(() -> GLSMQueries.glGetStringi(GL11.GL_EXTENSIONS, 0)).thenReturn("GL_ARB_framebuffer_object");
        gl.when(() -> GLSMQueries.glGetStringi(GL11.GL_EXTENSIONS, 1)).thenReturn("GL_ARB_shader_image_load_store");
    }

    private static void assertBranch(List<StringPair> defines, String branches, String expected) throws IOException {
        assertEquals(expected, JcppProcessor.glslPreprocessSource(branches.formatted(""), defines).trim());
        var properties = new Properties();
        properties.load(new StringReader(PropertiesPreprocessor.preprocessSource(branches.formatted("profile.driver="), defines)));
        assertEquals(expected, properties.getProperty("profile.driver"));
    }

    private static String preprocess(int platform) {
        var defines = new ArrayList<StringPair>();
        StandardMacros.addBackendDefines(defines, platform, true);
        return JcppProcessor.glslPreprocessSource(SOURCE, defines).trim();
    }
}
