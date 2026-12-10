package dhj.embeddedt.embeddium.impl.render.chunk.vertex.format;

import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.jetbrains.annotations.MustBeInvokedByOverriders;

import java.util.Map;

public interface ChunkVertexType {
    /**
     * @return The scale to be applied to vertex coordinates
     */
    float getPositionScale();

    /**
     * @return The translation to be applied to vertex coordinates
     */
    float getPositionOffset();

    /**
     * @return The scale to be applied to texture coordinates
     */
    float getTextureScale();

    GlVertexFormat getVertexFormat();

    /**
     * Describes the record layout used when the vertex shader fetches terrain data.
     *
     * <p>Attribute based formats contain one vertex record and therefore use the
     * same layout for both fetch paths. Formats with a per primitive header
     * override this method.</p>
     */
    default ChunkVertexLayout getLayout() {
        return ChunkVertexLayout.of(this.getVertexFormat());
    }

    /**
     * {@return a newly constructed instance of a vertex encoder for the given vertex type}
     */
    ChunkVertexEncoder createEncoder();

    @MustBeInvokedByOverriders
    default Map<String, String> getDefines() {
        var defines = new Object2ObjectOpenHashMap<String, String>();
        defines.put("VERT_POS_SCALE", String.valueOf(this.getPositionScale()));
        defines.put("VERT_POS_OFFSET", String.valueOf(this.getPositionOffset()));
        defines.put("VERT_TEX_SCALE", String.valueOf(this.getTextureScale()));

        return defines;
    }
}
