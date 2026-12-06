package com.gtnewhorizons.angelica.debugger.gl;

/** Samples textures and the original read framebuffer, restoring all modified state on close. */
public interface PixelReadSession extends AutoCloseable {
    /** Copies storage information without retaining a host texture object. */
    record Texture(int id, int width, int height, int internalFormat, boolean depth) {}
    /** Reads a texture's dimensions and storage type, or returns null for absent storage. */
    Texture texture(int texture);
    /** Reads clamped RGBA, expanding depth to grayscale; returns null when storage cannot be sampled. */
    float[] color(Texture texture, int x, int y);
    /** Reads clamped texture depth, or returns null when storage cannot be sampled. */
    Float depth(Texture texture, int x, int y);
    /** Selects an attachment of the original read framebuffer; default framebuffer selection is preserved. */
    void selectAttachment(int attachment);
    /** Reads byte color from the original read framebuffer at absolute framebuffer coordinates. */
    int[] currentBytes(int x, int y);
    /** Reads floating-point color from the original read framebuffer. */
    float[] currentColor(int x, int y);
    /** Reads depth from the original read framebuffer, or null when no depth attachment exists. */
    Float currentDepth(int x, int y);
    /** Releases the temporary framebuffer and restores bindings and pixel-pack parameters. */
    @Override
    void close();
}
