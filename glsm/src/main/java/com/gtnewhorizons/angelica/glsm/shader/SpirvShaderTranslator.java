package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcReflectedResource;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.lwjgl.system.MemoryStack.stackPush;

/** Translates desktop GLSL to ESSL 3.20 after all desktop compatibility passes have run. */
public final class SpirvShaderTranslator {
    private static final Logger LOGGER = LogManager.getLogger("SpirvShaderTranslator");
    private static final Pattern ES_VERSION = Pattern.compile(
        "(?:\\s++|//[^\\r\\n]*+|/\\*(?s:.*?)\\*/)*+#\\h*version\\h+(?:100\\b|\\d+\\h+es\\b)");
    private static final int CACHE_MAX = 32;
    private static final Object2ObjectLinkedOpenHashMap<CacheKey, Translated> CACHE = new Object2ObjectLinkedOpenHashMap<>();
    private static final int SPV_DECORATION_LOCATION = 30;
    private static final int SPV_DECORATION_BINDING = 33;
    private static final int[] RESOURCE_TYPES = {
        Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT,
        Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT,
        Spvc.SPVC_RESOURCE_TYPE_GL_PLAIN_UNIFORM,
        Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,
        Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE,
        Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER,
        Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER
    };

    private record CacheKey(String source, int shaderType) {}

    public record Translated(String source, Map<String, int[]> uniformDefaults) {}

    private SpirvShaderTranslator() {}

    public static boolean isGlslEs(String source) {
        return ES_VERSION.matcher(source).lookingAt();
    }

    /** A failed translation must stop the upload before the ES driver sees desktop GLSL. */
    public static Translated toGLES(String source, int glShaderType, String debugName) {
        final String clean = source.indexOf('\0') < 0 ? source : source.replace("\0", "");
        if (isGlslEs(clean)) return new Translated(clean, Map.of());
        final CacheKey key = new CacheKey(clean, glShaderType);
        synchronized (CACHE) {
            final Translated cached = CACHE.getAndMoveToFirst(key);
            if (cached != null) return cached;
        }
        final Translated translated = glslToGlslEs(clean, glShaderType, debugName);
        if (translated == null) {
            throw new IllegalStateException("ESSL translation failed for " + debugName + " (stage 0x" + Integer.toHexString(glShaderType) + ")");
        }
        ShaderCacheIO.lruPut(CACHE, key, translated, CACHE_MAX);
        return translated;
    }

    public static @Nullable Translated glslToGlslEs(String source, int glShaderType, String debugName) {
        final int shaderKind = shaderKindForGlType(glShaderType);
        if (shaderKind < 0) {
            LOGGER.error("Unknown GL shader type 0x{} for '{}'", Integer.toHexString(glShaderType), debugName);
            return null;
        }

        final SpirvCompiler.Options options = SpirvCompiler.Options.forGlesTranslation();
        try {
            final Layout layout = new Layout();
            final String prepared = layout.prepare(source, glShaderType, shaderKind, debugName, options);
            final SpirvCompiler.Result compiled = SpirvCompiler.compile(prepared, shaderKind, debugName, options);
            if (compiled.spirv() == null) {
                LOGGER.error("shaderc failed for '{}' (stage 0x{}, dump {}): {}", debugName,
                    Integer.toHexString(glShaderType), compiled.dumpPath(), compiled.error());
                return null;
            }
            try {
                return new Translated(emitGlslEs(compiled.spirv(), glShaderType, layout), layout.uniformDefaults);
            } finally {
                memFree(compiled.spirv());
            }
        } catch (RuntimeException failure) {
            LOGGER.error("Failed to translate '{}' (stage 0x{}) to ESSL", debugName, Integer.toHexString(glShaderType), failure);
            return null;
        }
    }

    /** shaderc assigns locations and bindings per stage. Only source declarations can fix them at link time. */
    private static final class Layout {
        private final Set<String> locations = new ObjectOpenHashSet<>();
        private final Set<String> bindings = new ObjectOpenHashSet<>();
        private Map<String, int[]> uniformDefaults = Map.of();

        String prepare(String source, int stage, int kind, String name, SpirvCompiler.Options options) {
            // Expand macros before inspecting qualifiers so inactive branches cannot pin a resource.
            if (source.indexOf('#', source.indexOf('#') + 1) >= 0) {
                source = SpirvCompiler.preprocess(source, kind, name, options);
                if (source == null) throw new IllegalArgumentException("shaderc preprocessing failed for " + name);
            }
            final var root = GlslTransformUtils.parseFullQuiet(source);
            boolean hasInitializers = false;
            for (var external : root.external_declaration()) {
                final var declaration = external.declaration();
                if (declaration == null) continue;
                if (declaration.LEFT_BRACE() != null) {
                    collect(declaration.type_qualifier(), declaration.IDENTIFIER(0).getText());
                    continue;
                }
                final var list = declaration.init_declarator_list();
                if (list == null) continue;
                final var qualifier = list.single_declaration().fully_specified_type().type_qualifier();
                if (qualifier == null) continue;
                final boolean uniform = ShaderIndex.hasStorageQualifier(qualifier, "uniform");
                for (var variable : ShaderIndex.declarators(list)) {
                    collect(qualifier, variable.IDENTIFIER().getText());
                    if (uniform && variable.initializer() != null) hasInitializers = true;
                }
            }
            if (!hasInitializers) return source;

            final List<Edit> edits = new ObjectArrayList<>();
            final ShaderIndex index = new ShaderIndex(root, source);
            uniformDefaults = GlslVulkanPreprocess.collectOpenGlInitializers(index, stage, edits);
            return GlslVulkanPreprocess.applyEdits(source, edits);
        }

        private void collect(GLSLParser.Type_qualifierContext qualifier, String name) {
            for (var part : qualifier.single_type_qualifier()) {
                final var layout = part.layout_qualifier();
                if (layout == null) continue;
                for (var id : layout.layout_qualifier_id_list().layout_qualifier_id()) {
                    if (id.IDENTIFIER() == null) continue;
                    switch (id.IDENTIFIER().getText()) {
                        case "location" -> locations.add(name);
                        case "binding" -> bindings.add(name);
                    }
                }
            }
        }
    }

    private static String emitGlslEs(ByteBuffer spirv, int glShaderType, Layout layout) {
        try (MemoryStack stack = stackPush()) {
            final PointerBuffer handle = stack.mallocPointer(1);
            if (Spvc.spvc_context_create(handle) != Spvc.SPVC_SUCCESS) {
                throw new IllegalStateException("Could not create a SPIRV-Cross context");
            }
            final long ctx = handle.get(0);
            try {
                final IntBuffer words = spirv.asIntBuffer();
                check(ctx, Spvc.spvc_context_parse_spirv(ctx, words, words.remaining(), handle));
                check(ctx, Spvc.spvc_context_create_compiler(ctx, Spvc.SPVC_BACKEND_GLSL,
                    handle.get(0), Spvc.SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, handle));
                final long compiler = handle.get(0);
                check(ctx, Spvc.spvc_compiler_create_compiler_options(compiler, handle));
                final long options = handle.get(0);
                check(ctx, Spvc.spvc_compiler_options_set_uint(options, Spvc.SPVC_COMPILER_OPTION_GLSL_VERSION, 320));
                check(ctx, Spvc.spvc_compiler_options_set_bool(options, Spvc.SPVC_COMPILER_OPTION_GLSL_ES, true));
                check(ctx, Spvc.spvc_compiler_options_set_bool(options, Spvc.SPVC_COMPILER_OPTION_GLSL_ES_DEFAULT_FLOAT_PRECISION_HIGHP, true));
                check(ctx, Spvc.spvc_compiler_install_compiler_options(compiler, options));
                restoreLayout(ctx, compiler, glShaderType, layout, stack);
                handle.put(0, 0L);
                check(ctx, Spvc.spvc_compiler_compile(compiler, handle));
                final long source = handle.get(0);
                if (source == 0L) throw new IllegalStateException("SPIRV-Cross returned no ESSL source");
                return MemoryUtilities.memUTF8(source);
            } finally {
                Spvc.spvc_context_destroy(ctx);
            }
        }
    }

    private static void restoreLayout(long ctx, long compiler, int stage, Layout layout, MemoryStack stack) {
        final PointerBuffer resources = stack.mallocPointer(1);
        final PointerBuffer list = stack.mallocPointer(1);
        final PointerBuffer count = stack.mallocPointer(1);
        check(ctx, Spvc.spvc_compiler_create_shader_resources(compiler, resources));
        for (int type : RESOURCE_TYPES) {
            // ES requires explicit output locations when a fragment shader writes multiple targets.
            if (type == Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT && stage == GL20.GL_FRAGMENT_SHADER) continue;
            check(ctx, Spvc.spvc_resources_get_resource_list_for_type(resources.get(0), type, list, count));
            if (count.get(0) == 0) continue;
            final var entries = SpvcReflectedResource.create(list.get(0), (int) count.get(0));
            for (int i = 0; i < entries.remaining(); i++) {
                final var resource = entries.get(i);
                final String name = resource.nameString();
                if (!layout.locations.contains(name)) {
                    Spvc.spvc_compiler_unset_decoration(compiler, resource.id(), SPV_DECORATION_LOCATION);
                }
                if (!layout.bindings.contains(name)) {
                    Spvc.spvc_compiler_unset_decoration(compiler, resource.id(), SPV_DECORATION_BINDING);
                }
            }
        }
    }

    private static void check(long ctx, int result) {
        if (result != Spvc.SPVC_SUCCESS) {
            throw new IllegalStateException("SPIRV-Cross error " + result + ": " + Spvc.spvc_context_get_last_error_string(ctx));
        }
    }

    private static int shaderKindForGlType(int glShaderType) {
        return switch (glShaderType) {
            case GL20.GL_VERTEX_SHADER -> Shaderc.shaderc_vertex_shader;
            case GL20.GL_FRAGMENT_SHADER -> Shaderc.shaderc_fragment_shader;
            case GL32.GL_GEOMETRY_SHADER -> Shaderc.shaderc_geometry_shader;
            case GL40.GL_TESS_CONTROL_SHADER -> Shaderc.shaderc_tess_control_shader;
            case GL40.GL_TESS_EVALUATION_SHADER -> Shaderc.shaderc_tess_evaluation_shader;
            case GL43.GL_COMPUTE_SHADER -> Shaderc.shaderc_compute_shader;
            default -> -1;
        };
    }
}
