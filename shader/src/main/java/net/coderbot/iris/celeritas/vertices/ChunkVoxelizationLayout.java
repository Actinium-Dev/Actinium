package net.coderbot.iris.celeritas.vertices;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.backend.VertexFetchFormat;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexAttribute;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor.VertexInput;

import java.util.List;

/** Binds the terrain draw's vertex descriptors to the shadow compute program. */
public final class ChunkVoxelizationLayout {
    private final List<VertexInput> inputs;
    private final int[] locations;
    private GlVertexFormat bound;

    public ChunkVoxelizationLayout(int program, String computeSource) {
        inputs = RwImageStoreExtractor.parseVertexReplayInputs(computeSource);
        locations = new int[inputs.size()];
        for (int i = 0; i < locations.length; i++) {
            locations[i] = GLSMPrograms.glGetUniformLocation(program, "_vg_layout[" + i + "]");
        }
    }

    public void bind(GlVertexFormat format) {
        if (format == bound) return;
        List<GlVertexAttribute> attributes = List.copyOf(format.getAttributes());
        for (int i = 0; i < inputs.size(); i++) {
            if (locations[i] < 0) continue;
            VertexInput input = inputs.get(i);
            GlVertexAttribute attribute = input.location() < 0
                ? attributes.stream().filter(a -> a.getName().equals(input.name())).findFirst().orElse(null)
                : input.location() < attributes.size() ? attributes.get(input.location()) : null;
            if (attribute == null) {
                GLSMPrograms.glUniform4i(locations[i], 0, 0, 0, 0);
                continue;
            }
            int type = VertexFetchFormat.componentType(attribute.getFormat().typeId());
            if (type < 0) throw new IllegalArgumentException("Unsupported terrain vertex format for " + input.name() + ": " + attribute.getFormat());
            int flags = VertexFetchFormat.enabled(type, attribute.getCount(), attribute.isNormalized(), attribute.isIntType());
            GLSMPrograms.glUniform4i(locations[i], flags, attribute.getPointer(), format.getStride(), -1);
        }
        bound = format;
    }
}
