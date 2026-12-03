package com.dhj.actinium.render.vertex;

/** Provides format-owned layout arrays shared by immediate vertex writers. */
public interface FastVertexLayout {
    /**
     * Returns the byte offset of every element inside a vertex, indexed by element
     * position within the format.
     *
     * @return offsets array parallel to the format's element list
     */
    int[] actinium$offsets();

    /**
     * Returns the element-advance ring, indexed by element position: the value is the
     * position of the next element with a non-PADDING usage, which is where the original
     * private advance method stops. Positions whose element already has a non-PADDING
     * usage and positions holding a PADDING element both advance to the same next
     * non-PADDING element, so advancing stays correct even right after a format switch.
     *
     * @return ring array parallel to the format's element list
     */
    int[] actinium$nextIndices();

    /** Returns the preselected encoder for each element, including PADDING positions. */
    VertexWriter[] actinium$writers();
}
