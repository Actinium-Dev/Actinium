package net.coderbot.iris.shaderpack;

import org.junit.jupiter.api.Test;

import static net.coderbot.iris.shaderpack.CommentDirective.Type.DRAWBUFFERS;
import static net.coderbot.iris.shaderpack.CommentDirective.Type.RENDERTARGETS;
import static net.coderbot.iris.shaderpack.CommentDirectiveParser.findDirective;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommentDirectiveParserTest {
    @Test
    void usesTheLastOccurrenceAndPreservesRelativePrecedence() {
        String shader = "/*DRAWBUFFERS:2*/\n/* RENDERTARGETS: 0,4 */ /*\n\tDRAWBUFFERS: 31\n*/";
        var targets = findDirective(shader, RENDERTARGETS).orElseThrow();
        var buffers = findDirective(shader, DRAWBUFFERS).orElseThrow();
        assertEquals("0,4", targets.getDirective());
        assertEquals("31", buffers.getDirective());
        assertTrue(buffers.getLocation() > targets.getLocation());
        assertTrue(shader.startsWith("DRAWBUFFERS:", buffers.getLocation()));
    }

    @Test
    void acceptsCompactAndEmptyDirectivesBetweenOtherTokens() {
        String shader = "void main() { /*DRAWBUFFERS:12*//*RENDERTARGETS: */ }";
        assertEquals("12", findDirective(shader, DRAWBUFFERS).orElseThrow().getDirective());
        assertEquals("", findDirective(shader, RENDERTARGETS).orElseThrow().getDirective());
    }

    @Test
    void rejectsIncompleteOrUnmarkedLastOccurrences() {
        for (String shader : new String[]{"void main() {}", "DRAWBUFFERS:42 */", "/* x DRAWBUFFERS:1 */",
            "/* DRAWBUFFERS:0", "/*DRAWBUFFERS:0*/ DRAWBUFFERS:1"}) {
            assertTrue(findDirective(shader, DRAWBUFFERS).isEmpty(), shader);
        }
    }
}
