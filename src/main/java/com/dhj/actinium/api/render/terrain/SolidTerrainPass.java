package com.dhj.actinium.api.render.terrain;

import com.dhj.actinium.api.render.world.RenderSize;

import java.util.List;
import java.util.Objects;

/**
 * Snapshot of one SOLID draw. Borrow the GL objects only for this draw and never delete or reconfigure them.
 *
 * @param shaderPack active shader pack name
 * @param program terrain program name
 * @param framebuffer original draw framebuffer name
 * @param colors immutable list indexed by GL_COLOR_ATTACHMENT slot, empty for depth-only draws
 * @param depth depth texture attached to the framebuffer
 */
public record SolidTerrainPass(String shaderPack, String program, int framebuffer, List<ColorAttachment> colors,
                               Attachment depth) {
    public SolidTerrainPass {
        Objects.requireNonNull(shaderPack, "shaderPack");
        Objects.requireNonNull(program, "program");
        colors = List.copyOf(colors);
        Objects.requireNonNull(depth, "depth");
    }

    /**
     * Maps a framebuffer slot to the shader pack's logical color target.
     *
     * @param targetIndex N in colortexN
     * @param attachment texture selected for this draw
     */
    public record ColorAttachment(int targetIndex, Attachment attachment) {
        public ColorAttachment {
            Objects.requireNonNull(attachment, "attachment");
        }
    }

    /**
     * Describes the storage available for reading or writing a pass result.
     *
     * @param texture borrowed OpenGL texture name
     * @param internalFormat OpenGL internal format
     * @param size texture dimensions in pixels
     */
    public record Attachment(int texture, int internalFormat, RenderSize size) {
        public Attachment {
            Objects.requireNonNull(size, "size");
        }
    }
}
