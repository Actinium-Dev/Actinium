package com.dhj.actinium.render.vertex;

import net.minecraft.client.renderer.vertex.VertexFormatElement;

import java.util.List;

/** Preselects offsets, element advances and attribute encoders when a format changes. */
public final class FastVertexLayoutCalculator {
    private FastVertexLayoutCalculator() {
    }

    /**
     * Arrays indexed by element position for immediate vertex writes.
     *
     * @param offsets byte offset of each element inside a vertex
     * @param nextIndices element-advance ring skipping PADDING elements
     * @param writers encoders selected from each element's storage type
     */
    public record Layout(int[] offsets, int[] nextIndices, VertexWriter[] writers) {
    }

    /**
     * Derives the layout for the given element sequence. The advance ring never loops
     * indefinitely: a format whose elements are all PADDING would make the original advance
     * recursion overflow at draw time, which is reported here instead when the format is built.
     *
     * @param elements elements in registration order, never modified
     * @return computed offsets and advance ring
     */
    public static Layout compute(List<VertexFormatElement> elements) {
        int count = elements.size();
        int[] offsets = new int[count];
        int[] nextIndices = new int[count];
        VertexWriter[] writers = new VertexWriter[count];

        int size = 0;
        for (int i = 0; i < count; i++) {
            offsets[i] = size;
            VertexFormatElement element = elements.get(i);
            size += element.getSize();
            writers[i] = VertexWriters.forType(element.getType());
        }

        for (int i = 0; i < count; i++) {
            int next = (i + 1) % count;
            while (elements.get(next).getUsage() == VertexFormatElement.EnumUsage.PADDING) {
                if (next == i) {
                    throw new IllegalArgumentException(
                        "Vertex format contains no element besides PADDING");
                }
                next = (next + 1) % count;
            }
            nextIndices[i] = next;
        }

        return new Layout(offsets, nextIndices, writers);
    }
}
