package com.dhj.actinium.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Exercises the same uniform bindings and shader variants as the cloud renderer. */
public final class CloudProgramFixture {
    private CloudProgramFixture() {}

    public static void checkVariants() {
        CloudRenderResources resources = new CloudRenderResources();
        try {
            for (boolean faces : new boolean[] {false, true}) {
                for (boolean untextured : new boolean[] {false, true}) {
                    var program = resources.program(faces, untextured);
                    program.bind();
                    try {
                        var uniforms = program.getInterface();
                        assertEquals(untextured, uniforms.textureUnit == null);
                        uniforms.setFogEnabled(true);
                        if (faces) uniforms.setCellHeight(4.0f);
                    } finally {
                        program.unbind();
                    }
                }
            }
        } finally {
            resources.clear();
        }
    }
}
