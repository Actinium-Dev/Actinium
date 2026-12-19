package com.dhj.actinium.render.iris;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import net.coderbot.iris.gbuffer_overrides.state.RenderTargetStateListener;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Isolates the vanilla entity outline targets from the active world pass. */
public final class EntityOutlinePass {
    private Runnable restore;

    /** Bounds the outline pass to the enclosing entity render, including exceptional exits. */
    public void withinEntityRender(Runnable draw) {
        Runnable outer = this.restore;
        this.restore = null;
        try {
            draw.run();
        } finally {
            try {
                this.finish();
            } finally {
                this.restore = outer;
            }
        }
    }

    /** Releases the shader-pack program before vanilla first touches the outline framebuffer. */
    public void begin(RenderTargetStateListener targets, Runnable restoreWorldPass) {
        if (this.restore != null) {
            throw new IllegalStateException("Entity outline pass is already active");
        }
        this.restore = () -> {
            try {
                targets.endPostChain();
            } finally {
                restoreWorldPass.run();
            }
        };
        targets.beginPostChain();
    }

    /** Captures the world bindings before the outline target sets its own viewport. */
    public void beginFramebuffer(RenderTargetStateListener targets, Runnable restoreWorldPass) {
        int draw = GLSMFramebuffer.getDrawFramebuffer();
        int read = GLSMFramebuffer.getReadFramebuffer();
        int program = GLSMPrograms.getActiveProgram();
        int[] viewport = new int[4];
        GLSMQueries.glGetInteger(GL11.GL_VIEWPORT, viewport);
        this.begin(targets, () -> {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GLSMRasterizer.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            if (targets == RenderTargetStateListener.NOP) GLSMPrograms.glUseProgram(program);
            restoreWorldPass.run();
        });
    }

    public boolean isActive() {
        return this.restore != null;
    }

    /** Restores the enclosing world bindings after vanilla finishes the outline pass. */
    public void finish() {
        Runnable restore = this.restore;
        if (restore != null) {
            this.restore = null;
            restore.run();
        }
    }
}
