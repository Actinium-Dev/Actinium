package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.RecordLayout;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.Topology;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Primitive;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.TessellationDomain.Spacing;
import org.lwjgl.util.shaderc.Shaderc;

/** Links the optional control stage and the evaluation stage to the vertex replay and raster executables. */
public final class TessellationShaderCompiler {
    public static final int LOCAL_SIZE = 64;

    private TessellationShaderCompiler() {}

    /**
     * Set-zero storage bindings. Control reads vertex records and patch indices, then writes control
     * records and levels. Evaluation reads those two outputs (or the original inputs) and domain
     * coordinates, then writes one indexed vertex per invocation.
     */
    public record Bindings(int a, int b, int c, int d) {
        public Bindings {
            if (a < 0 || b < 0 || c < 0 || d < 0)
                throw new IllegalArgumentException("Negative tessellation storage binding");
            if (a == b || a == c || a == d || b == c || b == d || c == d)
                throw new IllegalArgumentException("Overlapping tessellation storage bindings");
        }
    }

    /**
     * The vertex replay writes inputRecord. Each control workgroup writes a single controlRecord
     * and six float levels (outer then inner). Without a control shader these two control fields
     * are null and controlVertices is zero. Evaluation writes raster.inputRecord for a geometry
     * shader or raster.outputRecord for direct indexed drawing.
     */
    public record Plan(String controlSource, String evaluationSource, TessellationDomain domain,
                       int controlVertices, RecordLayout inputRecord, RecordLayout controlRecord,
                       GeometryShaderCompiler.Plan raster) {}

    public static Plan compile(String vertexSource, String controlSource, String evaluationSource, String geometrySource,
                               String fragmentSource, Bindings bindings, GeometryShaderCompiler.Bindings geometryBindings) {
        String p = "sdlTess";
        for (String source : new String[]{vertexSource, controlSource, evaluationSource, geometrySource, fragmentSource}) {
            if (source != null) while (source.contains(p)) p += "_";
        }
        var vertex = new GeometryInterface(vertexSource, false, p);
        var control = controlSource == null ? null : new GeometryInterface(controlSource, Shaderc.shaderc_tess_control_shader, p);
        var evaluation = new GeometryInterface(evaluationSource, Shaderc.shaderc_tess_evaluation_shader, p);
        var domain = domain(evaluation);
        Topology topology = domain.pointMode() ? Topology.POINTS
            : domain.primitive() == Primitive.ISOLINES ? Topology.LINES : Topology.TRIANGLES;
        var raster = GeometrySources.tessellated(evaluation, topology, geometrySource, fragmentSource, geometryBindings);
        var input = new TessellationLink(vertex, control != null ? control : evaluation);
        var controlled = control == null ? null : new TessellationLink(control, evaluation);
        String tcs = control == null ? null : TessellationSources.control(control, input, controlled, bindings);
        String tes = TessellationSources.evaluation(evaluation, controlled == null ? input : controlled,
            raster.computeSource() == null ? raster.outputRecord() : raster.inputRecord(), bindings);
        return new Plan(tcs, tes, domain, control == null ? 0 : control.controlVertices,
            input.layout, controlled == null ? null : controlled.layout, raster);
    }

    private static TessellationDomain domain(GeometryInterface evaluation) {
        Primitive primitive = null;
        Spacing spacing = null;
        Boolean clockwise = null;
        boolean pointMode = false;
        for (String mode : evaluation.tessellationModes.keySet()) {
            switch (mode) {
                case "triangles" -> primitive = unique(primitive, Primitive.TRIANGLES);
                case "quads" -> primitive = unique(primitive, Primitive.QUADS);
                case "isolines" -> primitive = unique(primitive, Primitive.ISOLINES);
                case "equal_spacing" -> spacing = unique(spacing, Spacing.EQUAL);
                case "fractional_even_spacing" -> spacing = unique(spacing, Spacing.FRACTIONAL_EVEN);
                case "fractional_odd_spacing" -> spacing = unique(spacing, Spacing.FRACTIONAL_ODD);
                case "cw" -> clockwise = unique(clockwise, true);
                case "ccw" -> clockwise = unique(clockwise, false);
                case "point_mode" -> pointMode = true;
                default -> throw new IllegalArgumentException("Unsupported TES execution layout " + mode);
            }
        }
        if (primitive == null) throw new IllegalArgumentException("Missing TES primitive layout");
        return new TessellationDomain(primitive, spacing == null ? Spacing.EQUAL : spacing, Boolean.TRUE.equals(clockwise), pointMode);
    }

    private static <T> T unique(T previous, T mode) {
        if (previous != null && !previous.equals(mode))
            throw new IllegalArgumentException("Conflicting TES execution layouts " + previous + " and " + mode);
        return mode;
    }
}
