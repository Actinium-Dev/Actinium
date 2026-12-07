package com.gtnewhorizons.angelica.debugger.gl;

/** Samples textures and selected framebuffers, restoring all modified state on close. */
public interface PixelReadSession extends AutoCloseable {
    /** Copies storage information without retaining a host texture object. */
    record Texture(int id, int width, int height, int internalFormat, boolean depth) {}
    /** Owns a tightly packed RGBA mip image in bottom-left row order. */
    record Image(int width, int height, byte[] rgba) {}
    /** Copies a complete mip level while restoring texture binding and pixel-pack state on close. */
    Image image(int texture, int level);
    /** Selects the framebuffer that was bound for drawing when this session opened. */
    void selectDrawFramebuffer();
    /** Tests whether the selected framebuffer has a readable color attachment. */
    boolean hasColorAttachment(int attachment);
    /** Reads a texture's dimensions and storage type, or returns null for absent storage. */
    Texture texture(int texture);
    /** Reads clamped RGBA, expanding depth to grayscale; returns null when storage cannot be sampled. */
    double[] color(Texture texture, int x, int y);
    /** Reads clamped texture depth, or returns null when storage cannot be sampled. */
    Float depth(Texture texture, int x, int y);
    /** Selects an attachment of the selected framebuffer; default framebuffer selection is preserved. */
    void selectAttachment(int attachment);
    /** Reads normalized, floating-point or exact integer color from the selected framebuffer. */
    double[] currentColor(int x, int y);
    /** Reads depth from the selected framebuffer, or null when no depth attachment exists. */
    Float currentDepth(int x, int y);
    /** Releases the temporary framebuffer and restores bindings and pixel-pack parameters. */
    @Override
    void close();
}
