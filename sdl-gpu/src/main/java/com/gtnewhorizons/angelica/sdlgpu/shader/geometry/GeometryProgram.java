package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.FragmentDepthMinimum;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineApplier;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.transform.OpaqueArrays;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERSTAGE_FRAGMENT;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERSTAGE_VERTEX;

/** Owns compute stages and the raster executable for vertex storage writes, tessellation or geometry. */
public final class GeometryProgram implements AutoCloseable {
    private final ShaderManager shaders;
    private final ProgramObject owner;
    private final String vertexSource;
    private final GeometryShaderCompiler.Plan plan;
    private final GeometryShaderCompiler.Bindings bindings;
    private final GeometryVertexCompiler.Bindings vertexBindings;
    private final TessellationShaderCompiler.Bindings patchBindings;
    private final TessellationShaderCompiler.Plan tessellation;
    private final int vertexComputeProgram;
    private final int controlProgram;
    private final int evaluationProgram;
    private final int computeProgram;
    private final int rasterProgram;
    private final int minimumProgram;
    private final String minimumImage;
    private final Int2ObjectOpenHashMap<int[]> uniformLocations = new Int2ObjectOpenHashMap<>();

    public GeometryProgram(ShaderManager shaders, ProgramObject owner, String vertexSource, String geometrySource,
                           String fragmentSource, GeometryShaderCompiler.Bindings bindings,
                           GeometryVertexCompiler.Bindings vertexBindings, TessellationShaderCompiler.Plan tessellation,
                           TessellationShaderCompiler.Bindings patchBindings, FragmentDepthMinimum minimum) {
        this.shaders = shaders;
        this.owner = owner;
        this.vertexSource = vertexSource;
        this.bindings = bindings;
        this.vertexBindings = vertexBindings;
        this.tessellation = tessellation;
        this.patchBindings = patchBindings;
        plan = tessellation != null ? tessellation.raster() : geometrySource != null
            ? GeometryShaderCompiler.compile(vertexSource, geometrySource, fragmentSource, bindings)
            : GeometrySources.vertexOnly(vertexSource, fragmentSource, bindings);
        String computeVertex = GeometryVertexCompiler.compile(vertexSource, vertexRecord(), owner.resolvedAttribLocations, vertexBindings);
        String rasterVertex = plan.vertexSource();
        String varying = plan.primitiveIdVarying();
        if (varying != null && fragmentSource.contains(varying)) {
            String unique = varying + "_";
            while (fragmentSource.contains(unique) || rasterVertex.contains(unique)) unique += "_";
            var index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(rasterVertex), rasterVertex);
            rasterVertex = replaceIdentifier(index, varying, unique, new ArrayList<>());
            varying = unique;
        }
        String rasterFragment = geometrySource == null && tessellation == null
            ? plan.fragmentSource() : rasterFragment(plan.fragmentSource(), varying);
        vertexComputeProgram = shaders.createProgram();
        controlProgram = tessellation != null && tessellation.controlSource() != null ? shaders.createProgram() : 0;
        evaluationProgram = tessellation != null ? shaders.createProgram() : 0;
        computeProgram = geometrySource != null ? shaders.createProgram() : 0;
        rasterProgram = shaders.createProgram();
        minimumProgram = minimum == null ? 0 : shaders.createProgram();
        minimumImage = minimum == null ? null : GlslVulkanPreprocess.targetName(minimum.image());
        try {
            linkCompute(vertexComputeProgram, "vertex compute", computeVertex);
            if (controlProgram != 0) linkCompute(controlProgram, "tessellation control", tessellation.controlSource());
            if (evaluationProgram != 0) linkCompute(evaluationProgram, "tessellation evaluation", tessellation.evaluationSource());
            if (computeProgram != 0) linkCompute(computeProgram, "geometry compute", plan.computeSource());
            linkRaster(rasterProgram, rasterVertex, rasterFragment);
            if (minimum != null) linkRaster(minimumProgram, rasterVertex, minimum.minimumSource());
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void linkRaster(int program, String vertex, String fragment) {
        int vertexShader = attach(program, GL20.GL_VERTEX_SHADER, vertex, "raster vertex");
        int fragmentShader = attach(program, GL20.GL_FRAGMENT_SHADER, fragment, "raster fragment");
        link(program, "raster", vertexShader, fragmentShader);
        ProgramObject raster = shaders.getProgram(program);
        var vs = raster.vertexResources;
        var fs = raster.fragmentResources;
        raster.sdlVertexShader = shaders.createSDLShader(raster.vertexSpirv, SDL_GPU_SHADERSTAGE_VERTEX,
            vs.numSamplers(), vs.numUBOs(), vs.numStorageBuffers(), vs.numStorageTextures());
        if (raster.sdlVertexShader == 0) throw new IllegalStateException("Raster vertex shader: " + SDLError.SDL_GetError());
        raster.sdlFragmentShader = shaders.createSDLShader(raster.fragmentSpirv, SDL_GPU_SHADERSTAGE_FRAGMENT,
            fs.numSamplers(), fs.numUBOs(), fs.numStorageBuffers(), fs.numStorageTextures());
        if (raster.sdlFragmentShader == 0) throw new IllegalStateException("Raster fragment shader: " + SDLError.SDL_GetError());
    }

    private static String rasterFragment(String source, String varying) {
        if (!source.contains("gl_PrimitiveID")) return source;
        var tree = GlslTransformUtils.parseFullQuiet(source);
        var index = new ShaderIndex(tree, source);
        if (index.occurrences("gl_PrimitiveID").isEmpty()) return source;
        List<Edit> edits = new ArrayList<>();
        if (varying != null) {
            int start = tree.external_declaration(0).getStart().getStartIndex();
            edits.add(new Edit(start, start - 1, "flat in int " + varying + ";\n"));
        }
        // An unwritten GS primitive ID has an undefined value in the fragment stage.
        return replaceIdentifier(index, "gl_PrimitiveID", varying != null ? varying : "0", edits);
    }

    private static String replaceIdentifier(ShaderIndex index, String name, String replacement, List<Edit> edits) {
        for (var token : index.occurrences(name)) edits.add(new Edit(token.getStartIndex(), token.getStopIndex(), replacement));
        return GlslVulkanPreprocess.applyEdits(index.source(), edits);
    }

    private int attach(int program, int type, String source, String stage) {
        int shader = shaders.createShader(type);
        try {
            shaders.shaderSource(shader, source);
            shaders.compileShader(shader);
            if (!shaders.isCompiled(shader)) throw new IllegalArgumentException(stage + " shader: " + shaders.getShaderInfoLog(shader));
            shaders.attachShader(program, shader);
            return shader;
        } finally {
            shaders.deleteShader(shader);
        }
    }

    private void link(int program, String stage, int... attached) {
        shaders.linkProgram(program);
        if (!shaders.isLinked(program)) throw new IllegalArgumentException(stage + " program: " + shaders.getProgramInfoLog(program));
        for (int shader : attached) shaders.detachShader(program, shader);
    }

    private void linkCompute(int program, String stage, String source) {
        link(program, stage, attach(program, GL43.GL_COMPUTE_SHADER, source, stage));
    }

    public GeometryShaderCompiler.Plan plan() { return plan; }
    public boolean vertexOnly() { return tessellation == null && computeProgram == 0; }
    public GeometryShaderCompiler.RecordLayout vertexRecord() {
        return tessellation == null ? plan.inputRecord() : tessellation.inputRecord();
    }
    public TessellationShaderCompiler.Plan tessellation() { return tessellation; }
    public TessellationShaderCompiler.Bindings patchBindings() { return patchBindings; }
    public int controlProgram() { return controlProgram; }
    public int evaluationProgram() { return evaluationProgram; }
    public GeometryShaderCompiler.Bindings bindings() { return bindings; }
    public GeometryVertexCompiler.Bindings vertexBindings() { return vertexBindings; }
    public String vertexSource() { return vertexSource; }
    public int vertexComputeProgram() { return vertexComputeProgram; }
    public int computeProgram() { return computeProgram; }
    public int rasterProgram() { return rasterProgram; }
    public int minimumProgram() { return minimumProgram; }
    public String minimumImage() { return minimumImage; }

    public boolean isDispatchUniform(String name) {
        return name.equals(plan.primitiveBaseUniform()) || name.equals(plan.primitiveOffsetUniform())
            || name.equals(plan.instanceBaseUniform()) || name.equals(plan.primitiveCountUniform())
            || name.equals(plan.firstProvokingUniform());
    }

    /** Resolves public uniform locations once after linking all stages. */
    public void linkUniforms() {
        for (int id : new int[]{vertexComputeProgram, controlProgram, evaluationProgram, computeProgram, rasterProgram, minimumProgram}) {
            if (id == 0) continue;
            ProgramObject stage = shaders.getProgram(id);
            int[] locations = new int[owner.uniformSlotCount];
            for (int i = 0; i < locations.length; i++) {
                String name = owner.locationName[i];
                locations[i] = id == computeProgram && isDispatchUniform(name) ? -1 : stage.nameToLocation.getInt(name);
            }
            uniformLocations.put(id, locations);
        }
    }

    /** Only active declarations can supply an explicit texture unit to the linked program. */
    public void linkOpaqueBindings(String source, StageReflection stage) {
        var constants = new GeometryConstants();
        var tree = GlslTransformUtils.parseFullQuiet(source);
        for (var external : tree.external_declaration()) {
            var declaration = external.declaration();
            if (declaration == null || declaration.init_declarator_list() == null) continue;
            var list = declaration.init_declarator_list();
            if (list.single_declaration() == null) continue;
            var type = list.single_declaration().fully_specified_type();
            if (type == null || type.type_qualifier() == null) continue;
            var variables = ShaderIndex.declarators(list);
            if (ShaderIndex.hasStorageQualifier(type.type_qualifier(), "const")) {
                for (var variable : variables) {
                    if (variable.initializer() != null) constants.definitions.put(variable.IDENTIFIER().getText(), variable.initializer());
                }
            } else if (ShaderIndex.hasStorageQualifier(type.type_qualifier(), "uniform")) {
                int unit = initialBinding(type.type_qualifier(), constants);
                if (unit < 0) continue;
                for (var variable : variables) {
                    String name = GlslVulkanPreprocess.targetName(variable.IDENTIFIER().getText());
                    List<Integer> dimensions = variable.array_specifier() == null && type.type_specifier().array_specifier() == null
                        ? List.of() : stage.opaqueDimensions(name);
                    if (dimensions.isEmpty()) {
                        if (stage.declarations().stream().anyMatch(field -> !field.structure() && field.name().equals(name)))
                            setInitialUnit(owner.allSamplerNames.contains(name) ? owner.samplerTextureUnits : owner.imageTextureUnits, name, unit);
                        continue;
                    }
                    int count = dimensions.stream().reduce(1, Math::multiplyExact);
                    for (int i = 0; i < count; i++) {
                        String element = OpaqueArrays.elementName(name, dimensions, i);
                        if (!stage.activeOpaque(element)) continue;
                        setInitialUnit(owner.allSamplerNames.contains(element) ? owner.samplerTextureUnits : owner.imageTextureUnits,
                            element, unit + i);
                    }
                }
            }
        }
    }

    private static int initialBinding(GLSLParser.Type_qualifierContext type, GeometryConstants constants) {
        for (var qualifier : type.single_type_qualifier()) {
            if (qualifier.layout_qualifier() == null) continue;
            for (var layout : qualifier.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id())
                if ("binding".equals(layout.getChild(0).getText())) return constants.value(layout.constant_expression());
        }
        return -1;
    }

    private static void setInitialUnit(Object2IntMap<String> bindings, String name, int unit) {
        int previous = bindings.put(name, unit);
        if (previous >= 0 && previous != unit) throw new IllegalArgumentException("Conflicting texture bindings for " + name);
    }

    /** Copies GL values by linked name, using each executable's own UBO offsets and array strides. */
    public void syncUniforms(ContextState state, PipelineApplier pipeline, int program) {
        int[] locations = uniformLocations.get(program);
        if (locations == null) throw new IllegalArgumentException("Program does not belong to this geometry draw: " + program);
        ProgramObject target = shaders.getProgram(program);
        var source = state.uniformStaging(owner);
        ProgramObject previous = state.boundProgramObj;
        state.boundProgramObj = target;
        try {
            for (int slot = 0; slot < locations.length; slot++) {
                int dest = locations[slot];
                if (dest < 0) continue;
                String name = owner.locationName[slot];
                if (owner.locationKind[slot] == ProgramObject.LOCATION_KIND_SAMPLER) {
                    int unit = owner.samplerTextureUnits.getInt(name);
                    if (unit >= 0 && target.samplerTextureUnits.put(name, unit) != unit) {
                        target.locationSamplerUnit[dest] = unit;
                        target.samplerUnitsDirty = true;
                        state.samplerBindGen++;
                    }
                } else if (owner.locationKind[slot] == ProgramObject.LOCATION_KIND_IMAGE) {
                    int unit = owner.imageTextureUnits.getInt(name);
                    if (unit >= 0) target.imageTextureUnits.put(name, unit);
                } else if (source.uniformDataBySlot[slot] != null) {
                    pipeline.putUniform(state, dest, source.uniformDataBySlot[slot]);
                }
            }
        } finally {
            state.boundProgramObj = previous;
        }
    }

    @Override
    public void close() {
        if (minimumProgram != 0) shaders.releaseProgramFinal(minimumProgram);
        shaders.releaseProgramFinal(rasterProgram);
        if (computeProgram != 0) shaders.releaseProgramFinal(computeProgram);
        if (evaluationProgram != 0) shaders.releaseProgramFinal(evaluationProgram);
        if (controlProgram != 0) shaders.releaseProgramFinal(controlProgram);
        shaders.releaseProgramFinal(vertexComputeProgram);
    }
}
