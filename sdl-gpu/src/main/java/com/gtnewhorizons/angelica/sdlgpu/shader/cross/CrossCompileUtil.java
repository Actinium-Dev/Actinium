package com.gtnewhorizons.angelica.sdlgpu.shader.cross;

import com.gtnewhorizons.angelica.glsm.debug.capture.ShaderCapture;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public final class CrossCompileUtil {

    public static final AtomicInteger SHADER_DUMP_COUNTER = new AtomicInteger();

    private static final class SpvcId {
        static final String VALUE = ShaderCacheIO.libraryId(Spvc.getLibrary());
    }

    private CrossCompileUtil() {}

    public static String spvcId() {
        return SpvcId.VALUE;
    }

    public static String stageSuffix(int glShaderType) {
        if (glShaderType == GL20.GL_VERTEX_SHADER) return "vert";
        if (glShaderType == GL20.GL_FRAGMENT_SHADER) return "frag";
        if (glShaderType == GL32.GL_GEOMETRY_SHADER) return "geom";
        if (glShaderType == GL43.GL_COMPUTE_SHADER) return "comp";
        return "unknown";
    }

    public static void dumpSpirv(ByteBuffer spirv, int id, int glShaderType) {
        dumpBytes(spirv, id, glShaderType, "spv");
    }

    public static void dumpText(String source, int id, int glShaderType, String format) {
        ShaderCapture.source("cross:" + id + ":" + stageSuffix(glShaderType), "cross_compile",
            () -> Map.of("format", format, "source", source));
    }

    public static void dumpBytes(ByteBuffer data, int id, int glShaderType, String format) {
        ShaderCapture.binary("cross:" + id + ":" + stageSuffix(glShaderType), format, data);
    }

    public static RuntimeException spvcError(long ctx, String backend, String stage) {
        final String msg = Spvc.spvc_context_get_last_error_string(ctx);
        return new RuntimeException(backend + " cross-compile failed at " + stage + ": " + (msg != null ? msg : "(no message)"));
    }

    // SPIRV-Cross truncates names at '(', which can make pack functions hide Metal's bias and level options.
    public static void keepFunctionSignatures(ByteBuffer spirv) {
        final IntBuffer words = spirv.asIntBuffer();
        for (int i = SPIRV_HEADER_WORDS; i < words.limit(); i = nextInstruction(words, i)) {
            final int opcode = words.get(i) & 0xFFFF;
            if (opcode == Spv.SpvOpFunction) break;
            if (opcode != Spv.SpvOpName) continue;
            final int end = spirv.position() + nextInstruction(words, i) * Integer.BYTES;
            for (int offset = spirv.position() + (i + 2) * Integer.BYTES; offset < end; offset++) {
                if (spirv.get(offset) == '(') spirv.put(offset, (byte) '_');
            }
        }
    }

    private static final int SPIRV_HEADER_WORDS = 5;

    private static int nextInstruction(IntBuffer words, int offset) {
        final int length = words.get(offset) >>> 16;
        return length == 0 ? words.limit() : offset + length;
    }
}
