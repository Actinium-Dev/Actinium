package de.odysseus.ithaka.digraph.io.tgf;

import de.odysseus.ithaka.digraph.MapDigraph;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TgfExporterTest {
    @Test
    void exportsPrimitiveVertexIndicesAndLabels() throws Exception {
        MapDigraph<String> graph = new MapDigraph<>();
        graph.put("source", "target", 7);

        TgfLabelProvider<String> labels = new TgfLabelProvider<>() {
            @Override
            public String getVertexLabel(String vertex) {
                return vertex.toUpperCase();
            }

            @Override
            public String getEdgeLabel(int edgeWeight) {
                return Integer.toString(edgeWeight);
            }
        };
        StringWriter output = new StringWriter();

        new TgfExporter("\n").export(labels, graph, output);

        assertEquals("1 SOURCE\n2 TARGET\n#\n1 2 7\n", output.toString());
    }
}
