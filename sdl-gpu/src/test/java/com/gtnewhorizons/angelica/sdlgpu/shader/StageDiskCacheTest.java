package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock.Member;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.UniformType;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache.SourceKey;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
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
        assertNotEquals(ShaderManager.stageKey(SOURCE, VERTEX, false, Set.of()).hex(), ShaderManager.stageKey(SOURCE, VERTEX, true, Set.of()).hex());
        assertNotEquals(ShaderManager.prewarmKey(SOURCE, VERTEX, FRAME, null, false).hex(),
            ShaderManager.prewarmKey(SOURCE, VERTEX, FRAME, null, true).hex());
        assertNotEquals(ShaderManager.variantKey(SOURCE, List.of(), false).hex(),
            ShaderManager.variantKey(SOURCE, List.of(), true).hex());
    }

    @Test
    void instanceNumberingSeparatesTransformAndPrewarmEntries() {
        final String source = "#version 430 core\nvoid main() { gl_Position = vec4(float(gl_InstanceID)); }";
        final var nativeId = new SourceKey(source, VERTEX, null, null, false, false);
        final var relativeId = new SourceKey(source, VERTEX, null, null, false, true);
        assertNotEquals(ShaderManager.transformDiskKey(nativeId).hex(), ShaderManager.transformDiskKey(relativeId).hex());
        assertNotEquals(ShaderManager.prewarmKey(nativeId).hex(), ShaderManager.prewarmKey(relativeId).hex());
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
        return (prewarm ? ShaderManager.prewarmKey(SOURCE, VERTEX, frame, pass, false)
            : ShaderManager.transformDiskKey(SOURCE, VERTEX, frame, pass)).hex();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void runtimeAndPrewarmLinkTheTransformedSourceWithIndependentModules(boolean prewarm) {
        final var transformed = ShaderManager.applyPrewarmTransformsFull(SOURCE, VERTEX, null, null);
        final var transformKey = ShaderManager.transformDiskKey(SOURCE, VERTEX, null, null);
        final var prewarmKey = ShaderManager.prewarmKey(SOURCE, VERTEX, null, null, false);
        final var stageKey = ShaderManager.stageKey(transformed, VERTEX, false);
        if (prewarm) ShaderManager.prewarmSpirv(SOURCE, VERTEX);
        final var first = link(SOURCE, FRAGMENT);
        final var second = link(SOURCE, FRAGMENT);
        assertEquals(transformed.source(), first.vertexSource);
        assertSame(first.vertexSource, second.vertexSource);
        assertTrue(first.vertexReflection.inputs().getFirst().explicit());
        assertEquals("position", first.vertexInputName[3]);
        assertNotSame(first.vertexSpirv, second.vertexSpirv);
        assertEquals(-1, first.vertexSpirv.mismatch(second.vertexSpirv));
        final var stored = ShaderStageSerializer.decode(ShaderDiskCache.get(prewarm ? prewarmKey : stageKey));
        assertNotNull(stored);
        assertArrayEquals(stored.spirv(), ShaderCacheIO.toHeap(first.vertexSpirv));
        if (prewarm) {
            assertEquals(first.vertexSource, stored.source());
            assertNull(ShaderDiskCache.get(transformKey));
        } else {
            assertEquals(transformed, ShaderStageSerializer.decodeTransform(ShaderDiskCache.get(transformKey)));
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
    void unusedNameDoesNotDisplaceAnActiveInputBoundByLocation(boolean prewarm) {
        String vertex = """
            #version 460 core
            layout(location = 3) out vec4 tint;
            out float weight;
            void main() { tint = vec4(0.25); weight = 0.5; gl_Position = vec4(0, 0, 0, 1); }
            """;
        String fragment = """
            #version 460 core
            in vec4 tint;
            layout(location = 3) in vec4 mapped;
            in float weight;
            layout(location = 0) out vec4 color;
            void main() { color = mapped * weight; }
            """;
        for (int pass = 0; pass < 2; pass++) {
            ShaderManager.clearPrewarmCache();
            if (prewarm) ShaderManager.prewarmSpirv(fragment, GL20.GL_FRAGMENT_SHADER);
            var linked = link(vertex, fragment);
            var inputs = ShaderManager.reflectStage(linked.fragmentSpirv, false).inputs();
            for (var output : linked.vertexReflection.outputs()) {
                String name = output.name().equals("tint") ? "mapped" : output.name();
                var input = inputs.stream().filter(v -> v.name().equals(name)).findFirst().orElseThrow();
                assertEquals(output.location(), input.location(), name);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void storageBlockBindingsSurviveStageAndPrewarmCacheReloads(boolean prewarm) {
        String vertex = """
            #version 460 core
            layout(std430) readonly buffer Single { float x; } one;
            layout(std430) buffer;
            layout(std430, binding=6) readonly buffer Explicit { float x; } origin;
            layout(std430) readonly buffer A { float x; } a[2];
            layout(std430) readonly buffer B { float x; } b[2];
            void main() {
                gl_Position = vec4(origin.x, a[1].x, one.x, b[gl_VertexID & 1].x);
                gl_ClipDistance[0] = one.x;
            }
            """;
        if (prewarm) ShaderManager.prewarmSpirv(vertex, VERTEX);
        var first = link(vertex, FRAGMENT);
        assertArrayEquals(new int[]{6, 0, 1, 0, 0, 1}, first.vertexGraphicsBindingMap.roSsboGlSlots());
        ShaderManager.clearPrewarmCache();
        if (prewarm) ShaderManager.prewarmSpirv(vertex, VERTEX);
        var cached = link(vertex, FRAGMENT);
        assertArrayEquals(first.vertexGraphicsBindingMap.roSsboGlSlots(), cached.vertexGraphicsBindingMap.roSsboGlSlots());
        assertEquals(-1, first.vertexSpirv.mismatch(cached.vertexSpirv));
    }

    @Test
    void rejectsStorageArraysWhoseLastElementExceedsTheBindingLimit() {
        int shader = manager.createShader(VERTEX);
        manager.shaderSource(shader, """
            #version 460 core
            layout(std430, binding=%d) readonly buffer Input { vec4 value; } data[2];
            void main() { gl_Position = data[1].value; }
            """.formatted(ContextState.MAX_INDEXED_BUFFERS - 1));
        manager.compileShader(shader);
        assertFalse(manager.isCompiled(shader));
        assertTrue(manager.getShaderInfoLog(shader).contains("SSBO array"), () -> manager.getShaderInfoLog(shader));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void diskHitUsesTheStoredModuleAndItsInputOffsets(boolean prewarm) {
        final String replacement = SOURCE.replace("position", "alternate");
        if (prewarm) ShaderManager.prewarmSpirv(replacement, VERTEX);
        final var other = link(replacement, FRAGMENT);
        final var sourceKey = prewarm ? ShaderManager.prewarmKey(replacement, VERTEX, null, null, false)
            : ShaderManager.stageKey(ShaderManager.applyPrewarmTransformsFull(replacement, VERTEX, null, null), VERTEX, false);
        final var targetKey = prewarm ? ShaderManager.prewarmKey(SOURCE, VERTEX, null, null, false)
            : ShaderManager.stageKey(ShaderManager.applyPrewarmTransformsFull(SOURCE, VERTEX, null, null), VERTEX, false);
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
        final var key = ShaderManager.transformDiskKey(SOURCE, VERTEX, null, null);
        assertTrue(ShaderDiskCache.put(key, ShaderStageSerializer.encodeTransform(alternate)));
        final var linked = link(SOURCE, FRAGMENT);
        assertEquals(alternate.source(), linked.vertexSource);
        assertTrue(linked.vertexReflection.inputs().getFirst().explicit());
        assertEquals("alternate", linked.vertexInputName[3]);
    }

    @Test
    void corruptEntriesAreReplacedByValidTransformsAndStages() {
        final var transform = ShaderManager.transformDiskKey(SOURCE, VERTEX, null, null);
        final var prewarm = ShaderManager.prewarmKey(SOURCE, VERTEX, null, null, false);
        assertTrue(ShaderDiskCache.put(transform, new byte[]{1}));
        assertTrue(ShaderDiskCache.put(prewarm, new byte[]{1}));
        final var linked = link(SOURCE, FRAGMENT);
        ShaderManager.prewarmSpirv(SOURCE, VERTEX);
        assertEquals(linked.vertexSource, ShaderStageSerializer.decodeTransform(ShaderDiskCache.get(transform)).source());
        assertEquals(linked.vertexSource, ShaderStageSerializer.decode(ShaderDiskCache.get(prewarm)).source());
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
        assertNull(ShaderDiskCache.get(ShaderManager.prewarmKey(broken, VERTEX, null, null, false)));
        assertNull(ShaderDiskCache.get(ShaderManager.stageKey(transformed, VERTEX, false)));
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
        final var prewarm = ShaderStageSerializer.decode(ShaderDiskCache.get(ShaderManager.prewarmKey(fragment, type, null, null, false)));
        assertNotNull(prewarm);
        ShaderManager.clearPrewarmCache();
        compile(type, fragment);
        final var stage = ShaderStageSerializer.decode(ShaderDiskCache.get(ShaderManager.stageKey(prewarm.source(), type, false, Set.of())));
        assertNotNull(stage);
        assertArrayEquals(prewarm.spirv(), stage.spirv());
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
        final var key = ShaderManager.prewarmKey(source, GL43.GL_COMPUTE_SHADER, null, null, false);
        final var stored = ShaderStageSerializer.decode(ShaderDiskCache.get(key));
        final var module = ShaderCacheIO.toNative(stored.spirv());
        try {
            assertArrayEquals(new int[]{3}, ShaderManager.remapSpirvForComputeSDLGPU(module).rwSsboGlSlots());
        } finally {
            memFree(module);
        }
        ShaderManager.clearPrewarmCache();
        ShaderManager.prewarmSpirv(source, GL43.GL_COMPUTE_SHADER);
        compile(GL43.GL_COMPUTE_SHADER, source);
        assertNull(ShaderDiskCache.get(ShaderManager.transformDiskKey(source, GL43.GL_COMPUTE_SHADER, null, null)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cachedStagesRestoreBlockLayoutsWithoutSharingProgramBindings(boolean prewarm) {
        String fragment = """
            #version 460 core
            layout(std140, binding = 3) uniform Colors { vec4 tint[2]; } colorBuffer;
            layout(std140) uniform Scale { float factor; };
            uniform float gain;
            layout(location = 0) out vec4 color;
            void main() { color = colorBuffer.tint[1] * (factor + gain); }
            """;
        if (prewarm) ShaderManager.prewarmSpirv(fragment, GL20.GL_FRAGMENT_SHADER);
        var first = link(SOURCE, fragment);
        var second = link(SOURCE, fragment);
        int index = first.uniformBlocks.index("Colors");
        assertTrue(first.uniformBlocks.bind(index, 7));
        assertFalse(second.uniformBlocks.bind(second.uniformBlocks.index("Colors"), 3));
        ShaderManager.clearPrewarmCache();
        if (prewarm) ShaderManager.prewarmSpirv(fragment, GL20.GL_FRAGMENT_SHADER);
        var restored = link(SOURCE, fragment);
        assertFalse(restored.uniformBlocks.bind(restored.uniformBlocks.index("Colors"), 3));
        assertFalse(restored.uniformBlocks.bind(restored.uniformBlocks.index("Scale"), 0));
        assertArrayEquals(first.fragmentBlocks.blocks(), restored.fragmentBlocks.blocks());
        assertEquals(first.fragmentUboSize, restored.fragmentUboSize);
        assertFalse(first.uniformBlocks.bind(index, 7));
    }

    @Test
    void uniformBlockLimitsAreCheckedBeforeCreatingThePipeline() {
        rejectBlock("layout(std140, binding = " + ContextState.MAX_INDEXED_BUFFERS + ") uniform Invalid { vec4 color; };", "color");
        rejectBlock("layout(std140) uniform Invalid { vec4 colors[2049]; };", "colors[2048]");
    }

    private void rejectBlock(String declaration, String expression) {
        int program = manager.createProgram();
        manager.attachShader(program, compile(VERTEX, SOURCE));
        manager.attachShader(program, compile(GL20.GL_FRAGMENT_SHADER,
            "#version 460 core\n" + declaration + "\nout vec4 result; void main() { result = " + expression + "; }"));
        manager.linkProgram(program);
        assertFalse(manager.isLinked(program));
        assertTrue(manager.getProgramInfoLog(program).contains("Invalid"), () -> manager.getProgramInfoLog(program));
    }

    @Test
    void matchingBlocksShareTheExplicitBindingAndRejectConflictingDeclarations() {
        String vertex = """
            #version 460 core
            layout(std140) uniform Factors { vec4 tint; } a;
            void main() { gl_Position = a.tint; }
            """;
        String fragment = """
            #version 460 core
            layout(std140, binding = 3) uniform Factors { vec4 tint; } b;
            layout(location = 0) out vec4 color;
            void main() { color = b.tint; }
            """;
        var linked = link(vertex, fragment);
        assertEquals(1, linked.uniformBlocks.count());
        int factors = linked.uniformBlocks.index("Factors");
        assertFalse(linked.uniformBlocks.bind(factors, 3));
        linked.uniformBlocks.bind(factors, 5);
        assertArrayEquals(linked.vertexBlocks.slots(), linked.fragmentBlocks.slots());
        link(vertex.replace("vec4 tint;", "layout(offset=0) vec4 tint;"), fragment);
        rejectMismatch(vertex.replace("std140", "std140, binding = 0"), fragment);
        rejectMismatch(vertex.replace("vec4 tint;", "vec4 spare; vec4 tint;"), fragment);
        rejectMismatch(vertex.replace("tint", "weight"), fragment);
        rejectMismatch(vertex.replace("vec4 tint;", "ivec4 tint;").replace("= a.tint;", "= vec4(a.tint);"), fragment);
        String anonymous = vertex.replace(" a;", ";").replace("a.tint", "tint");
        rejectMismatch(anonymous, fragment);
        rejectMismatch(anonymous, fragment.replace("layout(std140, binding = 3) uniform Factors { vec4 tint; } b;",
            "uniform vec4 tint;").replace("b.tint", "tint"));
        rejectMismatch(anonymous, fragment.replace("Factors", "Lighting").replace(" b;", ";").replace("b.tint", "tint"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void comparesNestedMembersAndMatrixLayoutsAcrossCachedStages(boolean prewarm) {
        String vertex = """
            #version 460 core
            struct Material { bvec4 mask; vec4 tint; };
            layout(std140) uniform Factors { Material data[2]; mat4 m; } a;
            void main() { gl_Position = a.m[0] + vec4(a.data[0].mask) + a.data[1].tint; }
            """;
        String fragment = """
            #version 460 core
            struct Material { bvec4 mask; vec4 tint; };
            layout(std140) uniform Factors { Material data[2]; mat4 m; } b;
            out vec4 color;
            void main() { color = b.m[0] + vec4(b.data[0].mask) + b.data[1].tint; }
            """;
        if (prewarm) {
            ShaderManager.prewarmSpirv(vertex, VERTEX);
            ShaderManager.clearPrewarmCache();
            ShaderManager.prewarmSpirv(vertex, VERTEX);
        }
        link(vertex, fragment);
        rejectMismatch(vertex, fragment.replace("std140", "std140, row_major"));
        rejectMismatch(vertex, fragment.replace("mat4 m;", "vec4 m[4];"));
        rejectMismatch(vertex, fragment.replace("bvec4", "uvec4"));
        rejectMismatch(vertex, fragment.replace("tint", "weight"));
        rejectMismatch(vertex, fragment.replace("vec4 tint;", "ivec4 tint;").replace("+ b.data[1].tint", "+ vec4(b.data[1].tint)"));
    }

    @Test
    void cachedStructureLayoutsIncludeUnreferencedNestedMembers() {
        String declaration = """
            #version 460 core
            struct Material { bvec2 flags; vec4 color; };
            struct Factors { Material layers[2]; float gain; };
            uniform Factors factors;
            """;
        String vertex = declaration + "void main() { gl_Position = factors.layers[0].color; }";
        String fragment = declaration + "out vec4 color; void main() { color = vec4(factors.gain); }";
        ShaderManager.prewarmSpirv(vertex, VERTEX);
        ShaderManager.clearPrewarmCache();
        ShaderManager.prewarmSpirv(vertex, VERTEX);
        link(vertex, fragment);
        rejectMismatch(vertex, fragment.replace("flags", "bits"), "factors");
        rejectMismatch(vertex, fragment.replace("bvec2", "uvec2"), "factors");
        rejectMismatch(vertex, fragment.replace("layers[2]", "layers[3]"), "factors");
    }

    private void rejectMismatch(String vertex, String fragment) {
        rejectMismatch(vertex, fragment, "Factors");
    }

    private void rejectMismatch(String vertex, String fragment, String name) {
        int program = manager.createProgram();
        manager.attachShader(program, compile(VERTEX, vertex));
        manager.attachShader(program, compile(GL20.GL_FRAGMENT_SHADER, fragment));
        manager.linkProgram(program);
        assertFalse(manager.isLinked(program), () -> vertex + fragment);
        assertTrue(manager.getProgramInfoLog(program).contains(name), () -> manager.getProgramInfoLog(program));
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
