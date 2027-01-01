package net.coderbot.iris.shaderpack.preprocessor;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import net.coderbot.iris.shaderpack.CommentDirective;
import net.coderbot.iris.shaderpack.CommentDirectiveParser;
import net.coderbot.iris.shaderpack.StringPair;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.junit.jupiter.api.Test;
import org.taumc.glsl.grammar.GLSLLexer;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class JcppProcessorTest {
    @Test
    void removesNulCharactersBeforePreprocessing() {
        String result = JcppProcessor.glslPreprocessSource("void main() {\u0000}\n", List.<StringPair>of());

        assertEquals("void main() {}\n\n", result);
    }

    @Test
    void lineCommentsDoNotBecomeProfilesOrExtensions() {
        String result = JcppProcessor.glslPreprocessSource("""
            #version 120 // compatibility
            #if 0
            #extension GL_EXT_gpu_shader4 : require // inactive
            #endif
            #extension GL_ARB_shader_texture_lod : enable //This extension must always be enabled
            void main() {}
            """.replace("\n", "\r\n"), List.of());

        assertEquals(List.of(), lexerErrors(result));
        var directives = GlslTransformUtils.parseShader(result).pre().compiler_directive();
        assertEquals(2, directives.size());
        assertNull(directives.get(0).version_directive().profile());
        var extension = directives.get(1).extension_directive();
        assertEquals("GL_ARB_shader_texture_lod", extension.extension_name().getText());
        assertEquals("enable", extension.behavior().getText());
    }

    @Test
    void blockCommentsSeparateTokensAndKeepPackDirectivesReadable() {
        String result = JcppProcessor.glslPreprocessSource("""
            #version 450/* core */compatibility
            /* DRAWBUFFERS:1 */
            #extension GL_ARB_shader_texture_lod /* require //
            */ : enable /* DRAWBUFFERS:024 */
            /* RENDERTARGETS:0,2,4 */
            void main() {}
            """, List.of());

        assertEquals(List.of(), lexerErrors(result));
        var directives = GlslTransformUtils.parseShader(result).pre().compiler_directive();
        assertEquals("compatibility", directives.get(0).version_directive().profile().getText());
        assertEquals("enable", directives.get(1).extension_directive().behavior().getText());
        assertEquals("024", CommentDirectiveParser.findDirective(result, CommentDirective.Type.DRAWBUFFERS)
            .orElseThrow().getDirective());
        assertEquals("0,2,4", CommentDirectiveParser.findDirective(result, CommentDirective.Type.RENDERTARGETS)
            .orElseThrow().getDirective());
    }

    @Test
    void bareSlashStillProducesALexerError() {
        String result = JcppProcessor.glslPreprocessSource("#version 120 / // comment\n", List.of());

        assertFalse(lexerErrors(result).isEmpty());
    }

    private static List<String> lexerErrors(String source) {
        var errors = new ArrayList<String>();
        var lexer = new GLSLLexer(CharStreams.fromString(source));
        lexer.removeErrorListeners();
        lexer.addErrorListener(new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object symbol, int line, int column, String message,
                                    RecognitionException cause) {
                errors.add(line + ":" + column + " " + message);
            }
        });
        lexer.getAllTokens();
        return errors;
    }
}
