package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class BlockEntityVertexInputTest {
    private static int previous;

    @BeforeAll
    static void configure() {
        previous = TransformTestSupport.pinGlslVersion(460);
    }

    @AfterAll
    static void restore() {
        TransformTestSupport.restoreGlslVersion(previous);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "VERTEX | in uint blockEntityId | blockEntityId | blockEntityId=uint(iris_entityInfo.y)",
        "VERTEX | in vec2 blockEntityId | blockEntityId.x | unchanged",
        "VERTEX | in int blockEntityId[2] | blockEntityId[1] | unchanged",
        "VERTEX | int blockEntityId = 9 | blockEntityId | unchanged",
        "FRAGMENT | flat in int blockEntityId | blockEntityId | unchanged",
        "FRAGMENT | uniform int blockEntityId | blockEntityId | blockEntityId=iris_entityInfo.y"
    })
    void matchesTheStorageStageAndScalarType(ShaderType stage, String declaration, String read, String expected) {
        var tree = ShaderParser.parseShader(declaration + "; void main(){ int value = int(" + read + "); }").full();
        var transformer = new Transformer(tree);
        var parameters = new AttributeParameters(Patch.ATTRIBUTES, false, TransformTestSupport.TEX_LM);
        parameters.type = stage;
        EntityPatcher.patchEntityId(transformer, parameters);
        if (expected.equals("unchanged")) {
            assertTrue(tree.external_declaration().stream().anyMatch(d -> d.getText().equals(declaration.replace(" ", "") + ";")));
        } else {
            assertTrue(GlslAstHelpers.collectAll(tree, GLSLParser.Assignment_expressionContext.class).stream()
                .anyMatch(a -> a.getText().equals(expected)));
        }
    }

    @ParameterizedTest
    @EnumSource(value = Instancing.class, names = {"NONE", "CUBE", "TEMPLATE_ATLAS", "SHARED_CUBE"})
    void readsBlockEntityIdFromDrawMaterialAndPreservesShadowedId(Instancing instancing) {
        String vertex = """
            #version 120
            attribute int blockEntityId, otherIds[2];
            varying float kind;
            int localId() { int blockEntityId = 37; return blockEntityId; }
            void main() {
                kind = float(blockEntityId + localId() + otherIds[1]);
                gl_Position = ftransform();
            }
            """;
        String fragment = "#version 120\nvarying float kind; void main() { gl_FragColor = vec4(kind); }";
        String source = TransformPatcher.patchAttributesInstanced(vertex, null, null, null, fragment,
            TransformTestSupport.TEX_LM, instancing).get(PatchShaderType.VERTEX);
        var tree = ShaderParser.parseShader(source).full();
        var index = new ShaderIndex(tree, source);
        List<String> inputs = index.globalDeclarations().stream().map(GLSLParser.DeclarationContext::init_declarator_list)
            .filter(list -> list != null && ShaderIndex.hasStorageQualifier(list.single_declaration().fully_specified_type().type_qualifier(), "in"))
            .flatMap(list -> ShaderIndex.declarators(list).stream()).map(d -> d.getText()).toList();
        assertTrue(inputs.contains("otherIds[2]"), inputs.toString());
        assertTrue(inputs.stream().noneMatch("blockEntityId"::equals));
        assertTrue(GlslAstHelpers.collectAll(tree, GLSLParser.Assignment_expressionContext.class).stream()
            .anyMatch(a -> a.getText().equals("blockEntityId=iris_entityInfo.y")));
        var local = tree.external_declaration().stream().map(GLSLParser.External_declarationContext::function_definition)
            .filter(f -> f != null && f.function_prototype().IDENTIFIER().getText().equals("localId")).findFirst().orElseThrow();
        assertEquals("blockEntityId=37", GlslAstHelpers.collectAll(local, GLSLParser.Typeless_declarationContext.class).getFirst().getText());
        assertCompiles(source);
    }

    @Test
    void initializesIdDeclaredAfterMainBeforeCallingItsReader() {
        String vertex = """
            #version 120
            float material();
            void main() { gl_Position = ftransform() + vec4(material()); }
            attribute int blockEntityId;
            float material() { return float(blockEntityId); }
            """;
        String fragment = "#version 120\nvoid main(){gl_FragColor=vec4(1.0);}";
        assertCompiles(TransformPatcher.patchAttributes(vertex, null, fragment, TransformTestSupport.TEX_LM).get(PatchShaderType.VERTEX));
    }

    private static void assertCompiles(String source) {
        String sdl = ShaderManager.applyPrewarmTransformsFull(source, GL20.GL_VERTEX_SHADER, null, null).source();
        var result = SpirvCompiler.compile(sdl, Shaderc.shaderc_vertex_shader, "block-entity-input", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), result::error);
        memFree(result.spirv());
    }
}
