package dhj.embeddedt.embeddium.impl.gl.device;

import dhj.embeddedt.embeddium.impl.gl.buffer.GlBuffer;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlIndexType;
import dhj.embeddedt.embeddium.impl.gl.tessellation.GlPrimitiveType;

public interface DrawCommandList extends AutoCloseable {
    /** Native draws that can start at a nonzero command without changing the enclosing bindings. */
    interface Ranges extends DrawCommandList {
        /** Use the same command offset in all three direct arrays. */
        void multiDrawElementsBaseVertex(DirectMultiDrawBatch batch, int first, int count,
                                         GlPrimitiveType primitiveType, GlIndexType indexType);

        /** Offset in bytes from the beginning of the bound indirect buffer. */
        void multiDrawElementsIndirect(GlBuffer indirectBuffer, long offsetBytes, int count,
                                       GlPrimitiveType primitiveType, GlIndexType indexType);
    }

    void multiDrawElementsBaseVertex(DirectMultiDrawBatch batch, GlPrimitiveType primitiveType, GlIndexType indexType);

    void multiDrawElementsIndirect(GlBuffer indirectBuffer, int count, GlPrimitiveType primitiveType, GlIndexType indexType);

    void endTessellating();

    void flush();

    @Override
    default void close() {
        this.flush();
    }
}
