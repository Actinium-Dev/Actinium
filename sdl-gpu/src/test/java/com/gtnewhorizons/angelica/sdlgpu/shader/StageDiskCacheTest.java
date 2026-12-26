package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.STAGE_STORE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StageDiskCacheTest {
    private static final int VERTEX = GL20.GL_VERTEX_SHADER;
    private static final String SOURCE = """
        #version 460 core
        #define USE_POSITION
        #ifdef USE_POSITION
        layout(location = 3) in vec3 position;
        void main() {
            gl_ClipDistance[2] = position.x;
            gl_Position = vec4(position, 1.0);
        }
        #else
        void main() { gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex; }
        #endif
        """;
    private static final String FRAGMENT = """
        #version 460 core
        uniform float frameTimeCounter;
        layout(location = 0) out vec4 color;
        void main() { color = vec4(frameTimeCounter); }
        """;
    private static final Member TIME = new Member("frameTimeCounter", UniformType.FLOAT);
    private static final PerFrameUniformBlock FRAME = new PerFrameUniformBlock(List.of(TIME));
    private static final PerFrameUniformBlock EXTENDED = new PerFrameUniformBlock(List.of(TIME, new Member("rainStrength", UniformType.FLOAT)));

    private final ShaderManager manager = new ShaderManager(new Device());
    private final PerFrameUniformBlock previousFrame = GLSMHooks.perFrameUniformBlock;
    private final PerFrameUniformBlock previousPass = GLSMHooks.perPassUniformBlock;

    @BeforeEach
    void configure(@TempDir Path directory) {
        GLSMHooks.perFrameUniformBlock = null;
        GLSMHooks.perPassUniformBlock = null;
        ShaderManager.clearPrewarmCache();
        ShaderDiskCache.configure(directory, "stage-test");
    }

    @AfterEach
    void reset() {
        manager.shutdown();
        ShaderManager.clearPrewarmCache();
        ShaderDiskCache.resetForTesting();
        GLSMHooks.perFrameUniformBlock = previousFrame;
        GLSMHooks.perPassUniformBlock = previousPass;
    }

    @Test
    void positionChainSeparatesCompiledStagesPrewarmAndVertexVariants() {
        assertNotEquals(STAGE_STORE.stageKey(SOURCE, VERTEX, false, Set.of()).hex(), STAGE_STORE.stageKey(SOURCE, VERTEX, true, Set.of()).hex());
        assertNotEquals(STAGE_STORE.prewarmKey(SOURCE, VERTEX, FRAME, null, false).hex(),
            STAGE_STORE.prewarmKey(SOURCE, VERTEX, FRAME, null, true).hex());
        assertNotEquals(STAGE_STORE.variantKey(SOURCE, List.of(), false).hex(),
            STAGE_STORE.variantKey(SOURCE, List.of(), true).hex());
    }

    @Test
    void transformAndPrewarmKeysDistinguishBlockLayoutsAndSlots() {
        for (boolean prewarm : new boolean[]{true, false}) {
            final String base = key(prewarm, FRAME, null);
            assertEquals(base, key(prewarm, new PerFrameUniformBlock(List.of(TIME)), null));
            assertNotEquals(base, key(prewarm, EXTENDED, null));
            assertNotEquals(base, key(prewarm, new PerFrameUniformBlock(List.of(new Member(TIME.name(), UniformType.INT))), null));
            assertNotEquals(base, key(prewarm, new PerFrameUniformBlock(List.of(new Member("rainStrength", TIME.type()))), null));
            assertNotEquals(base, key(prewarm, null, FRAME));
            assertNotEquals(base, key(prewarm, FRAME, EXTENDED));
        }
    }

    private static String key(boolean prewarm, PerFrameUniformBlock frame, PerFrameUniformBlock pass) {
        return (prewarm ? STAGE_STORE.prewarmKey(SOURCE, VERTEX, frame, pass, false)
            : STAGE_STORE.transformKey(SOURCE, VERTEX, frame, pass)).hex();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void runtimeAndPrewarmLinkTheTransformedSourceWithIndependentModules(boolean prewarm) {
        final var transformed = ShaderManager.applyPrewarmTransformsFull(SOURCE, VERTEX, null, null);
        final var transformKey = STAGE_STORE.transformKey(SOURCE, VERTEX, null, null);
        final var prewarmKey = STAGE_STORE.prewarmKey(SOURCE, VERTEX, null, null, false);
        final var stageKey = STAGE_STORE.stageKey(transformed, VERTEX, false);
        if (prewarm) ShaderManager.prewarmSpirv(SOURCE, VERTEX);
        final var first = link(SOURCE, FRAGMENT);
        final var second = link(SOURCE, FRAGMENT);
        assertEquals(transformed.source(), first.vertexSource);
        assertSame(first.vertexSource, second.vertexSource);
        assertTrue(first.vertexReflection.inputs().getFirst().explicit());
        assertEquals("position", first.vertexInputName[3]);
        assertNotSame(first.vertexSpirv, second.vertexSpirv);
        assertEquals(-1, first.vertexSpirv.mismatch(second.vertexSpirv));
        final var stored = STAGE_STORE.load(prewarm ? prewarmKey : stageKey, VERTEX);
        assertNotNull(stored);
        assertArrayEquals(stored.spirv(), ShaderCacheIO.toHeap(first.vertexSpirv));
        if (prewarm) {
            assertEquals(first.vertexSource, stored.source());
            assertNull(ShaderDiskCache.get(transformKey));
        } else {
            assertEquals(transformed, STAGE_STORE.loadTransform(transformKey));
        }
        ShaderManager.clearPrewarmCache();
        if (prewarm) ShaderManager.prewarmSpirv(SOURCE, VERTEX);
        final var warm = link(SOURCE, FRAGMENT);
        assertEquals(first.vertexSource, warm.vertexSource);
        assertEquals(first.vertexReflection.inputs(), warm.vertexReflection.inputs());
        assertEquals(-1, first.vertexSpirv.mismatch(warm.vertexSpirv));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void diskHitUsesTheStoredModuleAndItsInputOffsets(boolean prewarm) {
        final String replacement = SOURCE.replace("position", "alternate");
        if (prewarm) ShaderManager.prewarmSpirv(replacement, VERTEX);
        final var other = link(replacement, FRAGMENT);
        final var sourceKey = prewarm ? STAGE_STORE.prewarmKey(replacement, VERTEX, null, null, false)
            : STAGE_STORE.stageKey(ShaderManager.applyPrewarmTransformsFull(replacement, VERTEX, null, null), VERTEX, false);
        final var targetKey = prewarm ? STAGE_STORE.prewarmKey(SOURCE, VERTEX, null, null, false)
            : STAGE_STORE.stageKey(ShaderManager.applyPrewarmTransformsFull(SOURCE, VERTEX, null, null), VERTEX, false);
        final byte[] entry = ShaderDiskCache.get(sourceKey);
        assertNotNull(entry);
        assertTrue(ShaderDiskCache.put(targetKey, entry));
        ShaderManager.clearPrewarmCache();
        if (prewarm) ShaderManager.prewarmSpirv(SOURCE, VERTEX);
        final var linked = link(SOURCE, FRAGMENT);
        assertEquals("alternate", linked.vertexInputName[3]);
        assertEquals(-1, other.vertexSpirv.mismatch(linked.vertexSpirv));
        if (prewarm) assertEquals(other.vertexSource, linked.vertexSource);
    }

    @Test
    void transformDiskHitRestoresExplicitInputMetadata() {
        final var alternate = ShaderManager.applyPrewarmTransformsFull(SOURCE.replace("position", "alternate"), VERTEX, null, null);
        final var key = STAGE_STORE.transformKey(SOURCE, VERTEX, null, null);
        STAGE_STORE.saveTransform(key, alternate);
        final var linked = link(SOURCE, FRAGMENT);
        assertEquals(alternate.source(), linked.vertexSource);
        assertTrue(linked.vertexReflection.inputs().getFirst().explicit());
        assertEquals("alternate", linked.vertexInputName[3]);
    }

    @Test
    void corruptEntriesAreReplacedByValidTransformsAndStages() {
        final var transform = STAGE_STORE.transformKey(SOURCE, VERTEX, null, null);
        final var prewarm = STAGE_STORE.prewarmKey(SOURCE, VERTEX, null, null, false);
        assertTrue(ShaderDiskCache.put(transform, new byte[]{1}));
        assertTrue(ShaderDiskCache.put(prewarm, new byte[]{1}));
        final var linked = link(SOURCE, FRAGMENT);
        ShaderManager.prewarmSpirv(SOURCE, VERTEX);
        assertEquals(linked.vertexSource, STAGE_STORE.loadTransform(transform).source());
        assertEquals(linked.vertexSource, STAGE_STORE.load(prewarm, VERTEX).source());
    }

    @Test
    void prewarmAndTransformTrackUniformBlockChanges() {
        GLSMHooks.perFrameUniformBlock = FRAME;
        ShaderManager.prewarmSpirv(FRAGMENT, GL20.GL_FRAGMENT_SHADER);
        final var initial = link(SOURCE, FRAGMENT);
        GLSMHooks.perFrameUniformBlock = EXTENDED;
        final var extended = link(SOURCE, FRAGMENT);
        ShaderManager.prewarmSpirv(FRAGMENT, GL20.GL_FRAGMENT_SHADER);
        final var warmed = link(SOURCE, FRAGMENT);
        assertEquals(1, initial.blockMemberInfo[PerFrameBlockInjector.BLOCK_PER_FRAME].size());
        assertEquals(2, extended.blockMemberInfo[PerFrameBlockInjector.BLOCK_PER_FRAME].size());
        assertEquals(extended.fragmentSource, warmed.fragmentSource);
        GLSMHooks.perFrameUniformBlock = null;
        final var plain = link(SOURCE, FRAGMENT);
        assertTrue(plain.blockMemberInfo[PerFrameBlockInjector.BLOCK_PER_FRAME].isEmpty());
        assertFalse(plain.fragmentMemberInfo.isEmpty());
        GLSMHooks.perFrameUniformBlock = FRAME;
        assertSame(initial.fragmentSource, link(SOURCE, FRAGMENT).fragmentSource);
    }

    @Test
    void failedStagesRemainUncachedAndReportTheFailingLinkInput() {
        final String broken = "#version 460 core\nvoid main() { undeclared_var = 1.0; }";
        final int program = manager.createProgram();
        manager.linkProgram(program);
        assertEquals("Vertex shader missing; Fragment shader missing", manager.getProgramInfoLog(program));

        ShaderManager.prewarmSpirv(broken, VERTEX);
        final int shader = manager.createShader(VERTEX);
        manager.shaderSource(shader, broken);
        manager.compileShader(shader);
        assertFalse(manager.isCompiled(shader));
        assertFalse(manager.getShaderInfoLog(shader).isEmpty());
        manager.attachShader(program, shader);
        manager.linkProgram(program);
        assertEquals("Vertex shader not compiled; Fragment shader missing", manager.getProgramInfoLog(program));
        final var transformed = ShaderManager.applyPrewarmTransformsFull(broken, VERTEX, null, null);
        assertNull(ShaderDiskCache.get(STAGE_STORE.prewarmKey(broken, VERTEX, null, null, false)));
        assertNull(ShaderDiskCache.get(STAGE_STORE.stageKey(transformed, VERTEX, false)));
    }

    @Test
    void redefinedBuiltinCompilesAndIsCachedOnBothPaths() {
        final int type = GL20.GL_FRAGMENT_SHADER;
        final String fragment = """
            #version 330 core
            in vec4 uv;
            layout(location = 0) out vec4 color;
            float clamp(float min, float f, float max) {
                if (f > max) f = max;
                if (f < min) f = min;
                return f;
            }
            void main() { color = vec4(clamp(0.0, uv.x, 1.0), clamp(0.0, uv.y, 1.0), 0.0, 1.0); }
            """;
        ShaderManager.prewarmSpirv(fragment, type);
        final var prewarm = STAGE_STORE.load(STAGE_STORE.prewarmKey(fragment, type, null, null, false), type);
        assertNotNull(prewarm);
        ShaderManager.clearPrewarmCache();
        compile(type, fragment);
        final var stage = STAGE_STORE.load(STAGE_STORE.stageKey(prewarm.source(), type, false, Set.of()), type);
        assertNotNull(stage);
        assertArrayEquals(prewarm.spirv(), stage.spirv());
    }

    @Test
    void geometryWithArrayOutputsAndFlatInputsCompilesFromPrewarmCache() {
        final String source = """
            #version 460 core
            layout(triangles) in;
            layout(triangle_strip, max_vertices = 3) out;
            layout(location = 0) flat in vec4 vertexColor[];
            layout(location = 0) out vec2 uv[2];
            void main() {
                for (int i = 0; i < 3; i++) {
                    gl_Position = gl_in[i].gl_Position;
                    uv[0] = vertexColor[i].xy;
                    uv[1] = vertexColor[i].zw;
                    EmitVertex();
                }
                EndPrimitive();
            }
            """;
        final int type = GL32.GL_GEOMETRY_SHADER;
        ShaderManager.prewarmSpirv(source, type);
        final var key = STAGE_STORE.prewarmKey(source, type, null, null, false);
        final var stage = STAGE_STORE.load(key, type);
        assertNotNull(stage);
        final var transformed = ShaderManager.applyPrewarmTransformsFull(source, type, null, null);
        assertEquals(transformed.source(), stage.source());
        ShaderManager.clearPrewarmCache();
        ShaderManager.prewarmSpirv(source, type);
        compile(type, source);
        assertNull(ShaderDiskCache.get(STAGE_STORE.transformKey(source, type, null, null)));
    }

    @Test
    void computePrewarmPreservesUnmappedStorageBindingsForLink() {
        final String source = """
            #version 460 core
            layout(local_size_x = 1) in;
            layout(std430, binding = 3) buffer B { uint data[]; } b;
            void main() { b.data[0] = 1u; }
            """;
        ShaderManager.prewarmSpirv(source, GL43.GL_COMPUTE_SHADER);
        final var key = STAGE_STORE.prewarmKey(source, GL43.GL_COMPUTE_SHADER, null, null, false);
        final var stored = STAGE_STORE.load(key, GL43.GL_COMPUTE_SHADER);
        final var module = ShaderCacheIO.toNative(stored.spirv());
        try {
            assertArrayEquals(new int[]{3}, ShaderManager.remapSpirvForComputeSDLGPU(module).rwSsboGlSlots());
        } finally {
            memFree(module);
        }
        ShaderManager.clearPrewarmCache();
        ShaderManager.prewarmSpirv(source, GL43.GL_COMPUTE_SHADER);
        compile(GL43.GL_COMPUTE_SHADER, source);
        assertNull(ShaderDiskCache.get(STAGE_STORE.transformKey(source, GL43.GL_COMPUTE_SHADER, null, null)));
    }

    private ShaderManager.ProgramObject link(String vertex, String fragment) {
        final int program = manager.createProgram();
        manager.attachShader(program, compile(VERTEX, vertex));
        manager.attachShader(program, compile(GL20.GL_FRAGMENT_SHADER, fragment));
        manager.linkProgram(program);
        assertTrue(manager.isLinked(program), () -> manager.getProgramInfoLog(program));
        return manager.getProgram(program);
    }

    private int compile(int type, String source) {
        final int shader = manager.createShader(type);
        manager.shaderSource(shader, source);
        assertEquals(source, manager.getShaderSource(shader));
        manager.compileShader(shader);
        assertTrue(manager.isCompiled(shader), () -> manager.getShaderInfoLog(shader));
        return shader;
    }
}
