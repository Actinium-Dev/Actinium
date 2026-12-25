// This file is based on code from Sodium by JellySquid, licensed under the LGPLv3 license.

package net.coderbot.iris.gl.shader;

import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

/**
 * An enumeration over the supported OpenGL shader types.
 */
public enum ShaderType {
    VERTEX(GL20.GL_VERTEX_SHADER, ".vsh"),
    GEOMETRY(GL32.GL_GEOMETRY_SHADER, ".gsh"),
    TESSELATION_CONTROL(GL40.GL_TESS_CONTROL_SHADER, ".tcs"),
    TESSELATION_EVAL(GL40.GL_TESS_EVALUATION_SHADER, ".tes"),
    FRAGMENT(GL20.GL_FRAGMENT_SHADER, ".fsh"),
    COMPUTE(GL43.GL_COMPUTE_SHADER, ".csh");

    public final int id;
    private final String extension;

    ShaderType(int id, String extension) {
        this.id = id;
        this.extension = extension;
    }

    public String fileName(String program) {
        return program + extension;
    }
}
