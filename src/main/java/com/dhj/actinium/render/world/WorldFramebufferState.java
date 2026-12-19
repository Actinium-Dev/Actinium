package com.dhj.actinium.render.world;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

/** Isolates GLSM-tracked draw state around renderer and addon draw calls. */
final class WorldFramebufferState implements AutoCloseable {
    private final int attribDepth;
    private final int drawFramebuffer;
    private final int readFramebuffer;
    private final int program;
    private final int vertexArray;
    private final int arrayBuffer;

    WorldFramebufferState() {
        BatchStateGuard.beforeChange();
        DeferredTextureBinding.consumeNow();
        drawFramebuffer = GLSMFramebuffer.getDrawFramebuffer();
        readFramebuffer = GLSMFramebuffer.getReadFramebuffer();
        program = GLSMPrograms.getActiveProgram();
        vertexArray = GLSMVertexInput.getBoundVAO();
        arrayBuffer = GLSMBuffers.getBoundVBO();
        attribDepth = GLSMAttribStack.getAttribDepth();
        GLSMAttribStack.pushState(GL11.GL_ALL_ATTRIB_BITS);
    }

    @Override
    public void close() {
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            GLSMVertexInput.glBindVertexArray(vertexArray);
            if (GLSMBuffers.getBoundVBO() != arrayBuffer) {
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, arrayBuffer);
            }
            GLSMPrograms.glUseProgram(program);
        } finally {
            GLSMAttribStack.popStateTo(attribDepth);
        }
    }
}
