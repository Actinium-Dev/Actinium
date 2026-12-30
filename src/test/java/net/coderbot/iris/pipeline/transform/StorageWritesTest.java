package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.EnumMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageWritesTest {
    @ParameterizedTest
    @EnumSource(RwImageStoreExtractor.RwExtractMode.class)
    void movesStorageOnlyUpdatesToOneComputePass(RwImageStoreExtractor.RwExtractMode mode) {
        var patch = switch (mode) {
            case CHUNK -> Patch.CELERITAS_TERRAIN;
            case VERTEX_REPLAY -> Patch.ATTRIBUTES;
            default -> Patch.COMPOSITE;
        };
        boolean fragment = mode == RwImageStoreExtractor.RwExtractMode.COMPOSITE_FSH;
        var stage = fragment ? PatchShaderType.FRAGMENT : PatchShaderType.VERTEX;
        String source = """
            #version 460 core
            layout(std430, binding = 3) buffer Bounds { int minimum; int maximum; } bounds;
            layout(std430, binding = 0) writeonly buffer Points { int point[]; };
            layout(location = 0) out vec4 color;
            void main() {
                int i = %s;
                int value = bounds.maximum;
                if (i == 0) point[i] = value;
                atomicMin(bounds.minimum, i);
                color = vec4(value);
                %s
            }
            """.formatted(fragment ? "int(gl_FragCoord.x)" : "gl_VertexID", fragment ? "" : "gl_Position = color;");
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        stages.put(stage, source);
        ShaderTransformer.extractRwImageStores(stages, patch, image -> true);

        String compute = stages.get(PatchShaderType.COMPUTE);
        assertEquals(mode, RwImageStoreExtractor.parseSentinel(compute));
        var writes = StorageWrites.analyze(GlslTransformUtils.parseShader(compute).full()).writes();
        assertEquals(List.of("Points", "Bounds"), writes.stream().map(StorageWrites.Write::block).toList());
        String raster = stages.get(stage);
        var readonly = GlslTransformUtils.parseShader(raster).full().external_declaration().stream()
            .map(GLSLParser.External_declarationContext::declaration)
            .filter(d -> d != null && ShaderIndex.hasStorageQualifier(d.type_qualifier(), "readonly"))
            .map(d -> d.IDENTIFIER(0).getText()).toList();
        assertEquals(List.of("Bounds", "Points"), readonly);
        SdlShaderTransformsTest.assertCompiles(raster, fragment ? GL20.GL_FRAGMENT_SHADER : GL20.GL_VERTEX_SHADER);
        SdlShaderTransformsTest.assertCompiles(compute, GL43.GL_COMPUTE_SHADER);
    }

    @Test
    void replaysMixedImageAndBufferWritesTogetherAndKeepsBufferReads() {
        String source = """
            #version 460 core
            layout(std430, binding = 0) buffer Blocks { uint seed; uint data[]; };
            layout(r32ui) uniform uimage2D mask;
            void main() {
                uint value = seed;
                data[gl_VertexID + 1] = value;
                imageStore(mask, ivec2(gl_VertexID, 0), uvec4(value));
                gl_Position = vec4(value);
            }
            """;
        var result = RwImageStoreExtractor.tryExtractVertexReplay(source);
        assertEquals(Set.of("Blocks"), result.writtenBuffers());
        assertEquals(Set.of("mask"), result.writtenImages());
        SdlShaderTransformsTest.assertCompiles(result.strippedSource(), GL20.GL_VERTEX_SHADER);
        SdlShaderTransformsTest.assertCompiles(result.computeSource(), GL43.GL_COMPUTE_SHADER);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "bits[i] = 7; value = bits[i];",
        "value = atomicAdd(bits[i], 1);",
        "value = bits[i]++;",
        "((grid[i]).data[1]).z = 7; value = grid[i].data[1].z;",
        "grid[i].data[0].x = 7; value = grid[i].data[1].r;",
        "imageStore(marks, ivec2(i, 0), uvec4(7)); value = int(imageLoad(marks, ivec2(i, 0)).r);",
        "value = int(imageAtomicAdd(marks, ivec2(i, 0), 1u));"
    })
    void vertexResultsUseTheSameInvocationAsStorageEffects(String body) {
        String source = """
            #version 460 core
            layout(std430, binding=0) buffer Values { int bits[]; };
            layout(std430, binding=1) buffer Grid { ivec4 data[2]; } grid[2];
            layout(r32ui) uniform uimage2D marks;
            layout(location=0) flat out int value;
            void main() {
                int i = gl_VertexID & 1;
                %s
                gl_Position = vec4(value);
            }
            """.formatted(body);
        for (Patch patch : List.of(Patch.ATTRIBUTES, Patch.CELERITAS_TERRAIN, Patch.COMPOSITE, Patch.DH_TERRAIN)) {
            var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
            stages.put(PatchShaderType.VERTEX, source);
            ShaderTransformer.extractRwImageStores(stages, patch, image -> true);
            assertSame(source, stages.get(PatchShaderType.VERTEX));
            assertNull(stages.get(PatchShaderType.COMPUTE));
        }
        SdlShaderTransformsTest.assertCompiles(source, GL20.GL_VERTEX_SHADER);
    }

    @Test
    void terrainKeepsBatchingWhenOnlyTheStorageHelperReadsOldValues() {
        String shader = """
            #version 460 core
            layout(std430, binding=0) buffer Faces { int bits[]; };
            layout(location=0) in vec3 a_PosId;
            int previous(int i) { return bits[i]; }
            void storeFace(int i) {
                int value = previous(i);
                bits[i] = value + 1;
            }
            void main() {
                storeFace(gl_VertexID);
                gl_Position = vec4(a_PosId, 1.0);
            }
            """;
        var replay = RwImageStoreExtractor.tryExtract(shader, PatchShaderType.VERTEX, "shadow", RwImageStoreExtractor.RwExtractMode.CHUNK);
        assertEquals(Set.of("Faces"), replay.writtenBuffers());
        SdlShaderTransformsTest.assertCompiles(replay.computeSource(), GL43.GL_COMPUTE_SHADER);
        String exposed = shader.replace("void storeFace", "flat out int value; void storeFace")
            .replace("int value = previous(i);", "value = previous(i);");
        assertNull(RwImageStoreExtractor.tryExtract(exposed, PatchShaderType.VERTEX, "shadow", RwImageStoreExtractor.RwExtractMode.CHUNK));
    }

    @Test
    void onlyOverlappingLiveStorageBindingsRequireVertexCapture() {
        String vertex = """
            #version 460 core
            const int base = 2;
            layout(std430, binding=base) readonly buffer View { vec4 origin; } camera[2];
            layout(std430, binding=4) readonly buffer Unused { int ignored; };
            void main() {
                int ignored = 1;
                gl_Position = camera[gl_VertexID & ignored].origin;
            }
            """;
        String fragment = """
            #version 460 core
            layout(std430, binding=%d) buffer Output { uint visits; };
            layout(location=0) out vec4 color;
            void main() { atomicAdd(visits, 1u); color = vec4(1.0); }
            """;
        var separate = RwImageStoreExtractor.tryExtractCompositeFragment(fragment.formatted(4), vertex, "composite");
        assertNull(separate.rasterVertex());
        SdlShaderTransformsTest.assertCompiles(separate.computeSource(), GL43.GL_COMPUTE_SHADER);
        var aliased = RwImageStoreExtractor.tryExtractCompositeFragment(fragment.formatted(3), vertex, "composite");
        assertTrue(RwImageStoreExtractor.parseVertexWords(aliased.computeSource()) > 0);
        SdlShaderTransformsTest.assertCompiles(aliased.rasterVertex(), GL20.GL_VERTEX_SHADER);
    }

    @Test
    void compositeCapturesVertexStorageBeforeUsingAtomicResultsForColor() {
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        stages.put(PatchShaderType.VERTEX, """
            #version 460 core
            layout(std430, binding=0) buffer Vertices { int count; };
            layout(r32ui) uniform uimage2D marks;
            out vec3 uv;
            void main() {
                atomicAdd(count, 1);
                imageStore(marks, ivec2(gl_VertexID, 0), uvec4(1u));
                uv = vec3(gl_VertexID);
                gl_Position = vec4(uv, 1);
            }
            """);
        stages.put(PatchShaderType.FRAGMENT, """
            #version 460 core
            layout(std430, binding=0) buffer Vertices { int count; };
            in vec3 uv;
            layout(location=0) out vec4 color;
            void main() { color = vec4(uv, float(atomicAdd(count, 1))); }
            """);
        ShaderTransformer.extractRwImageStores(stages, Patch.COMPOSITE, image -> true);
        var vertex = stages.get(PatchShaderType.VERTEX);
        assertTrue(StorageWrites.analyze(GlslTransformUtils.parseShader(vertex).full()).isEmpty());
        SdlShaderTransformsTest.assertCompiles(vertex, GL20.GL_VERTEX_SHADER);
        SdlShaderTransformsTest.assertCompiles(stages.get(PatchShaderType.FRAGMENT), GL20.GL_FRAGMENT_SHADER);
        SdlShaderTransformsTest.assertCompiles(stages.get(PatchShaderType.COMPUTE), GL43.GL_COMPUTE_SHADER);
    }

    @Test
    void compositeExecutesVertexWritesOnceWhenItsFragmentAlsoWrites() {
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        String vertex = """
            #version 460 core
            layout(std430, binding=0) buffer Vertices { int count; };
            void main() { atomicAdd(count, 1); gl_Position = vec4(1); }
            """;
        stages.put(PatchShaderType.VERTEX, vertex);
        stages.put(PatchShaderType.FRAGMENT, """
            #version 460 core
            layout(std430, binding=1) buffer Pixels { int visible; };
            void main() { atomicAdd(visible, 1); }
            """);
        ShaderTransformer.extractRwImageStores(stages, Patch.COMPOSITE, image -> true);
        assertSame(vertex, stages.get(PatchShaderType.VERTEX));
        String compute = stages.get(PatchShaderType.COMPUTE);
        var writes = StorageWrites.analyze(GlslTransformUtils.parseShader(compute).full()).writes();
        assertEquals(List.of("Pixels"), writes.stream().map(StorageWrites.Write::block).toList());
        SdlShaderTransformsTest.assertCompiles(compute, GL43.GL_COMPUTE_SHADER);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "value = atomicAdd(count, 2);",
        "count = 3; value = count;",
        "for (int i = 0; i < 2; i++) { value = count; count++; }",
        "modf(1.25, part); value = int(part);"
    })
    void dependentFragmentWritesKeepTheirReturnValuesAndOutputArguments(String operation) {
        var root = parse("""
            layout(std430, binding=0) buffer Counters { int count; float part; };
            layout(location=0) out int value;
            void main() { %s }
            """.formatted(operation));
        var effects = StorageWrites.analyzeComposite(root);
        assertTrue(effects.dependent());
        assertEquals(Set.of("Counters"), effects.writtenBlocks());
    }

    @Test
    void nestedAtomicUpdatesBothBindings() {
        var effects = StorageWrites.analyzeComposite(parse("""
            layout(std430, binding=0) buffer Counters { int count; };
            layout(std430, binding=1) buffer More { int next; };
            layout(location=0) out int value;
            void main() { count = atomicAdd(next, 2); value = count; }
            """));
        assertTrue(effects.dependent());
        assertEquals(Set.of("Counters", "More"), effects.writtenBlocks());
    }

    @Test
    void unsupportedImageAtomicsCannotLeaveTheRasterPassReadingMissingResults() {
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        String fragment = """
            #version 460 core
            layout(r32i) uniform iimage2D history;
            layout(location=0) out int value;
            void main() { value = imageAtomicAdd(history, ivec2(gl_FragCoord.xy), 1); }
            """;
        stages.put(PatchShaderType.FRAGMENT, fragment);
        assertThrows(IllegalArgumentException.class, () -> ShaderTransformer.extractRwImageStores(stages, Patch.COMPOSITE, image -> false));
        assertSame(fragment, stages.get(PatchShaderType.FRAGMENT));
    }

    @Test
    void requiresRasterCoverageForOrdinaryFragmentWrites() {
        var stages = new EnumMap<PatchShaderType, String>(PatchShaderType.class);
        stages.put(PatchShaderType.FRAGMENT, """
            #version 460 core
            layout(std430, binding = 3) buffer Coverage { int visible; };
            void main() { atomicAdd(visible, 1); }
            """);
        assertThrows(IllegalArgumentException.class,
            () -> ShaderTransformer.extractRwImageStores(stages, Patch.ATTRIBUTES, image -> true));
    }

    @Test
    void selectsOnlyWholeStatementsAndKeepsReadsInRasterCode() {
        var root = parse("""
            layout(std430, binding = 0) buffer FaceBuffer { uvec4 data[]; } faces[2];
            layout(std430, binding = 2) buffer Bounds { uint lo, hi; };
            int faceIndex(int i) { int j = i; j += 1; return max(j, 0); }
            void update(int i, uvec4 value) {
                uint old = faces[0].data[i].x;
                if (old < value.x) faces[1].data[faceIndex(i)] = value;
                else atomicMin(lo, old);;
                (atomicMax(hi, old));
                gl_Position = vec4(faces[0].data[i]);
            }
            """);
        var update = root.external_declaration(3).function_definition();
        var statements = GlslAstHelpers.collectAll(update, GLSLParser.Expression_statementContext.class);
        var result = StorageWrites.analyze(root);
        assertEquals(List.of(
            new StorageWrites.Write("FaceBuffer", statements.get(0)),
            new StorageWrites.Write("Bounds", statements.get(1)),
            new StorageWrites.Write("Bounds", statements.get(3))
        ), result.writes());
        for (var write : result.writes()) {
            assertSame(update, write.function());
            GlslAstHelpers.replaceNode(write.statement(), ShaderParser.parseSnippet(";", GLSLParser::expression_statement));
        }
        assertTrue(StorageWrites.analyze(root).isEmpty());
        var output = GlslAstHelpers.collectAll(update, GLSLParser.Expression_statementContext.class);
        assertSame(statements.get(4), output.get(4));
    }

    @Test
    void handlesAtomicStoresOnBufferArraysAndPreservesAtomicLoads() {
        String source = """
            #version 460 core
            #extension GL_KHR_memory_scope_semantics : require
            layout(std430, binding = 0) buffer Grid { int count; } grid[2];
            void main() {
                int n = atomicLoad(grid[0].count, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsAcquire);
                atomicStore(grid[1].count, n, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsRelease);
                atomicCompSwap((grid[0].count), n, 0);
                gl_Position = vec4(n);
            }
            """;
        var root = GlslTransformUtils.parseShader(source).full();
        var statements = GlslAstHelpers.collectAll(root, GLSLParser.Expression_statementContext.class);
        assertEquals(List.of(
            new StorageWrites.Write("Grid", statements.get(0)),
            new StorageWrites.Write("Grid", statements.get(1))
        ), StorageWrites.analyze(root).writes());
        assertNull(RwImageStoreExtractor.tryExtractVertexReplay(source));
        SdlShaderTransformsTest.assertCompiles(source, GL20.GL_VERTEX_SHADER);
    }

    @Test
    void resolvesOverloadedInputsFromDeclaredBufferFields() {
        var root = parse("""
            layout(std430, binding = 0) buffer Bounds { int size; };
            layout(std430, binding = 1) buffer Grid { int values[]; } cells[2];
            int value(out vec2 v) { v = vec2(0.0); return 0; }
            int value(int v) { return v; }
            void main() {
                gl_Position = vec4(value(cells[0].values[1]) + value(size));
            }
            """);
        assertTrue(StorageWrites.analyze(root).isEmpty());
    }

    @Test
    void distinguishesPackOverloadsFromTheStorageAtomicInTheSameShader() {
        String source = """
            #version 460 core
            layout(std430, binding = 0) buffer Values { int bits[]; };
            int atomicAdd() { return 1; }
            int atomicAdd(int n) { return n + 3; }
            int atomicAdd(int n, bool add) { return add ? n + 1 : n; }
            int atomicAdd(int n, vec2 scale) { return int(n * scale.x); }
            void main() {
                int n = atomicAdd() + atomicAdd(bits[0]) + atomicAdd(bits[0], true);
                vec2 scale = vec2(2.0);
                n += atomicAdd(bits[0], scale);
                n += atomicAdd(bits[0], vec2(2.0));
                atomicAdd(bits[1], n);
                gl_Position = vec4(n);
            }
            """;
        var root = GlslTransformUtils.parseShader(source).full();
        var update = GlslAstHelpers.collectAll(root, GLSLParser.Expression_statementContext.class).get(2);
        assertEquals(List.of(new StorageWrites.Write("Values", update)), StorageWrites.analyze(root).writes());
        assertNull(RwImageStoreExtractor.tryExtractVertexReplay(source));
        SdlShaderTransformsTest.assertCompiles(source, GL20.GL_VERTEX_SHADER);
    }

    @Test
    void stillRejectsAnOverloadedOutputToABufferMember() {
        var root = parse("""
            layout(std430, binding = 0) buffer Grid { int values[]; } cells[2];
            int value(vec2 v) { return int(v.x); }
            int value(out int v) { v = 1; return v; }
            void main() { value(cells[1].values[0]); }
            """);
        assertThrows(IllegalArgumentException.class, () -> StorageWrites.analyze(root));
    }

    @Test
    void followsPrototypeEffectsWhenTheDefinitionComesAfterMain() {
        var root = parse("""
            layout(std430, binding = 0) buffer Counts { int count; };
            int state;
            int increment(void);
            void main() { count = increment(); }
            int increment(void) { return ++state; }
            """);
        assertThrows(IllegalArgumentException.class, () -> StorageWrites.analyze(root));
    }

    @Test
    void ignoresLocalShadowsAndResolvesOuterNamesWhenScopesEnd() {
        var root = parse("""
            layout(std430, binding = 0) buffer Grid { int values[8]; } grid;
            layout(std430, binding = 1) buffer Count { int count; };
            void touch(inout int count) { count++; }
            void update() {
                { int foo, count; count = 0; touch(count); }
                for (int count = 0; count < 3; ++count) {
                    int grid = count;
                    grid++;
                }
                if (count > 0) { int grid = count; --grid; }
                else (grid.values[0]) += count;
                ++count;
                grid.values[count]--;
            }
            """);
        var update = root.external_declaration(3).function_definition();
        var statements = GlslAstHelpers.collectAll(update, GLSLParser.Expression_statementContext.class);
        assertEquals(List.of(
            new StorageWrites.Write("Grid", statements.get(4)),
            new StorageWrites.Write("Count", statements.get(5)),
            new StorageWrites.Write("Grid", statements.get(6))
        ), StorageWrites.analyze(root).writes());
    }

    @Test
    void ignoresOrdinaryMembersReadArgumentsAndIndexReads() {
        var root = parse("""
            struct Item { int data; };
            layout(std430, binding = 0) buffer Input { int data; };
            layout(std430, binding = 1) readonly buffer Positions { vec4 points[]; } positions;
            int read(int value) { return value; }
            void main() {
                Item items[2];
                items[data].data = read(data);
                items[0].data++;
                gl_Position = positions.points[items[0].data];
                // atomicAdd(data, 1);
            }
            """);
        assertTrue(StorageWrites.analyze(root).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "int result = atomicAdd(count, 1);",
        "int count = atomicAdd(count, 1);",
        "int result = count++;",
        "if (++count > 0) value = 1;",
        "value = (count = 1);",
        "count = value = 1;",
        "count++, value++;",
        "for (count = 0; value < 2; ++value) {}",
        "for (; value < 2; count++) { ++value; }",
        "values[value++] = 3;",
        "atomicAdd(count, ++value);",
        "count = imageAtomicAdd(img, ivec2(0), 1);",
        "count = nextValue();",
        "values[helper()] = value;",
        "pass(count);",
        "count = outputValue(value);",
        "modf(1.5, fraction);"
    })
    void rejectsDependentWritesAndNestedEffects(String operation) {
        var root = parse("""
            layout(std430, binding = 0) buffer Counters { int count; float fraction; int values[]; };
            layout(r32i) uniform iimage2D img;
            int other;
            int nextValue() { return ++other; }
            int helper() { return nextValue(); }
            void pass(inout int arg) { arg++; }
            int outputValue(out int arg) { arg = 0; return 1; }
            void main() {
                int value = 0;
                %s
            }
            """.formatted(operation));
        var failure = assertThrows(IllegalArgumentException.class, () -> StorageWrites.analyze(root));
        assertTrue(failure.getMessage().matches(".*Counters.*line [0-9]+.*"), failure::getMessage);
    }

    private static GLSLParser.Translation_unitContext parse(String code) {
        return ShaderParser.parseShader("#version 450 core\n" + code).full();
    }
}
