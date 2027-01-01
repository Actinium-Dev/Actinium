package dhj.embeddedt.embeddium.impl.render.chunk.occlusion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SectionVisibilityBuilderTest {
    @Test
    void separatedTunnelsDoNotConnectTheirFaces() {
        SectionVisibilityBuilder builder = new SectionVisibilityBuilder();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    boolean inXTunnel = y == 4 && z == 4;
                    boolean inYTunnel = x == 1 && z == 1;
                    boolean inZTunnel = x == 8 && y == 12;
                    if (!inXTunnel && !inYTunnel && !inZTunnel) builder.markOpaque(x, y, z);
                }
            }
        }

        long visibility = builder.computeVisibilityEncoding();
        for (int face = 0; face < GraphDirection.COUNT; face++) {
            int incoming = GraphDirectionSet.of(face);
            int expected = incoming | GraphDirectionSet.of(GraphDirection.opposite(face));
            assertEquals(expected, VisibilityEncoding.getConnections(visibility, incoming));
        }
        assertEquals(visibility, builder.computeVisibilityEncoding());
    }

    @Test
    void intersectingTunnelsConnectEveryFace() {
        SectionVisibilityBuilder builder = new SectionVisibilityBuilder();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    boolean open = (y == 8 && z == 8) || (x == 8 && z == 8) || (x == 8 && y == 8);
                    if (!open) builder.markOpaque(x, y, z);
                }
            }
        }

        long visibility = builder.computeVisibilityEncoding();
        for (int face = 0; face < GraphDirection.COUNT; face++) {
            assertEquals(GraphDirectionSet.ALL,
                    VisibilityEncoding.getConnections(visibility, GraphDirectionSet.of(face)));
        }
        assertEquals(visibility, builder.computeVisibilityEncoding());
    }
}
