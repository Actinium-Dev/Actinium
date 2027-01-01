package com.gtnewhorizons.angelica.glsm.recording;

import com.gtnewhorizon.gtnhlib.client.renderer.vao.IVertexArrayObject;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.LineDrawHandler;
import com.gtnewhorizons.angelica.glsm.streaming.LineQuads;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

/**
 * A class that stores multiple vertex formats & their corresponding buffers.
 */
public final class DisplayListVBO {

    private final SubVBO[] vbos;

    DisplayListVBO(SubVBO[] vbos) {
        this.vbos = vbos;
    }

    public void delete() {
        for (SubVBO vbo : vbos) {
            vbo.delete();
        }
    }

    public SubVBO[] getVBOs() {
        return vbos;
    }

    public void render(int index) {
        vbos[index].render();
    }

    public static final class SubVBO {

        private final IVertexArrayObject vao;
        private final int drawMode;
        private final int start;
        private final int count;
        private IVertexArrayObject lineQuads;
        private int lineQuadStart;
        private int lineQuadCount;
        private int lineQuadFlags;
        private int lineDirectionStart;

        void setLineQuads(IVertexArrayObject quads, int start, int count, int flags, int directionStart) {
            this.lineQuads = quads;
            this.lineQuadStart = start;
            this.lineQuadCount = count;
            this.lineQuadFlags = flags;
            this.lineDirectionStart = directionStart;
        }

        public SubVBO(IVertexArrayObject vao, int drawMode, int start, int count) {
            this.vao = vao;
            this.drawMode = drawMode;
            this.start = start;
            this.count = count;
        }

        public void delete() {
            vao.delete();
            if (lineQuads != null) lineQuads.delete();
        }

        public void render() {
            if (vao == null || count <= 0) return;
            final int callerVao = GLSMVertexInput.getBoundVAO();
            final int callerVbo = GLSMBuffers.getBoundVBO();
            try {
                if (lineQuads != null && renderPackLineQuads()) {
                    return;
                }
                if (lineQuads != null && lineQuadStart >= 0 && GLSMDraws.ffpWidensLineQuads()) {
                    renderLineQuads();
                } else {
                    vao.bind();
                    GLStateManager.getVaoManager().setVertexFlags(vao.getVBO().getVertexFormat().getVertexFlags());
                    FfpExtendedAttribs.beginInternalDraw();
                    try {
                        vao.draw(drawMode, start, count);
                    } finally {
                        FfpExtendedAttribs.endInternalDraw();
                        vao.unbind();
                    }
                }
            } finally {
                GLSMVertexInput.glBindVertexArray(callerVao);
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, callerVbo);
            }
        }

        private boolean renderPackLineQuads() {
            final LineDrawHandler handler = GLSMHooks.lineDrawHandler;
            if (lineDirectionStart < 0 || handler == null || !handler.bindLineProgram()) {
                return false;
            }
            try {
                lineQuads.bind();
                GLStateManager.getVaoManager().setVertexFlags(lineQuadFlags);
                final boolean culled = LineQuads.disableCulling();
                FfpExtendedAttribs.beginInternalDraw();
                try {
                    lineQuads.draw(GL11.GL_TRIANGLES, lineDirectionStart, lineQuadCount);
                } finally {
                    FfpExtendedAttribs.endInternalDraw();
                    LineQuads.restoreCulling(culled);
                    lineQuads.unbind();
                }
            } finally {
                handler.restoreProgram();
            }
            return true;
        }

        private void renderLineQuads() {
            lineQuads.bind();
            try {
                final boolean culled = LineQuads.beginDraw(lineQuadFlags);
                try {
                    lineQuads.draw(GL11.GL_TRIANGLES, lineQuadStart, lineQuadCount);
                } finally {
                    LineQuads.endDraw(culled);
                }
            } finally {
                lineQuads.unbind();
            }
        }

        public IVertexArrayObject getVAO() {
            return vao;
        }
    }
}
