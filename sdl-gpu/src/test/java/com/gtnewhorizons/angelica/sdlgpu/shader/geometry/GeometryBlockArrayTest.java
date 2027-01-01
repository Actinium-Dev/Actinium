package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class GeometryBlockArrayTest {
    private static final String VERTEX = """
        #version 460 core
        out Inputs { vec2 uv; float gain; } data[2];
        void main() {
            data[0].uv = vec2(.25);
            data[1].uv = vec2(.75);
            gl_Position = vec4(0, 0, 0, 1);
        }
        """;

    private static GeometryShaderCompiler.Plan compile(String vertex, String input) {
        return GeometryShaderCompiler.compile(vertex, """
            #version 460 core
            layout(points) in;
            layout(points,max_vertices=1) out;
            %s
            void main() {
                gl_Position = vec4(data[0][0].uv,0,1);
                EmitVertex();
            }
            """.formatted(input), GeometryShaderCompilerTest.BINDINGS);
    }

    @Test
    void blockNameAndMemberOrderRemainPartOfTheInterfaceWhenOnlyOneMemberIsRead() {
        var plan = compile(VERTEX, "in Inputs { vec2 uv; float gain; } data[][2];");
        GeometryShaderCompilerTest.compileStages(plan);
        assertThrows(IllegalArgumentException.class,
            () -> compile(VERTEX, "in Other { vec2 uv; float gain; } data[][2];"));
        assertThrows(IllegalArgumentException.class,
            () -> compile(VERTEX, "in Inputs { float gain; vec2 uv; } data[][2];"));
        assertThrows(IllegalArgumentException.class,
            () -> compile(VERTEX, "in Inputs { vec2 uv; int gain; } data[][2];"));
    }

    @Test
    void blockExtentMustMatchIndependentlyOfTheMemberArray() {
        assertThrows(IllegalArgumentException.class,
            () -> compile(VERTEX, "in Inputs { vec2 uv; float gain; } data[][3];"));
        assertThrows(IllegalArgumentException.class,
            () -> compile(VERTEX, "in Inputs { vec2 uv; float gain; } data[][1];"));
        String memberArray = """
            #version 460 core
            out Inputs { vec2 uv[2]; float gain; } data;
            void main() { data.uv[0] = vec2(.25); gl_Position = vec4(0,0,0,1); }
            """;
        assertThrows(IllegalArgumentException.class,
            () -> compile(memberArray, "in Inputs { vec2 uv; float gain; } data[][2];"));
    }

    @Test
    void explicitLocationsMatchAcrossRenamedBlocksAndRejectMismatchedLayouts() {
        String vertex = """
            #version 460 core
            layout(location=2) out Inputs { vec2 uv; float gain; } vertex[2];
            void main() { vertex[0].uv = vec2(1); gl_Position = vec4(1); }
            """;
        var plan = compile(vertex, "layout(location=2) in Other { vec2 uv; float gain; } data[][2];");
        GeometryShaderCompilerTest.compileStages(plan);
        assertThrows(IllegalArgumentException.class, () -> compile(vertex,
            "layout(location=3) in Inputs { vec2 uv; float gain; } data[][2];"));
        assertThrows(IllegalArgumentException.class, () -> compile(vertex,
            "layout(location=2) in Other { vec2 uv; float gain; } data[][3];"));
        assertThrows(IllegalArgumentException.class, () -> compile(vertex,
            "in Inputs { layout(location=2) vec2 uv; float gain; } data[][2];"));
    }
}
