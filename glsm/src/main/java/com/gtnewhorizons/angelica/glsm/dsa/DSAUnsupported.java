package com.gtnewhorizons.angelica.glsm.dsa;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;

public class DSAUnsupported implements DSAAccess {

    @Override
    public void generateMipmaps(int texture, int target) {
        final int previous = bindForEdit(target, texture);
        try {
            RENDER_BACKEND.generateMipmap(target);
        } finally {
            restoreBinding(target, previous);
        }
    }

    @Override
    public void textureImage2D(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        final int bindingTarget = TextureTargets.bindingTarget(target);
        final int previous = previousBinding(bindingTarget);
        RENDER_BACKEND.bindTexture(bindingTarget, texture);
        try {
            RENDER_BACKEND.texImage2D(target, level, internalformat, width, height, border, format, type, pixels);
        } finally {
            RENDER_BACKEND.bindTexture(bindingTarget, previous);
        }
    }

    @Override
    public void textureImage2D(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        final int bindingTarget = TextureTargets.bindingTarget(target);
        final int previous = previousBinding(bindingTarget);
        RENDER_BACKEND.bindTexture(bindingTarget, texture);
        try {
            RENDER_BACKEND.texImage2D(target, level, internalformat, width, height, border, format, type, pixels);
        } finally {
            RENDER_BACKEND.bindTexture(bindingTarget, previous);
        }
    }

    @Override
    public void textureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        final int bindingTarget = TextureTargets.bindingTarget(target);
        final int previous = previousBinding(bindingTarget);
        RENDER_BACKEND.bindTexture(bindingTarget, texture);
        try {
            RENDER_BACKEND.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
        } finally {
            RENDER_BACKEND.bindTexture(bindingTarget, previous);
        }
    }

    @Override
    public void textureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        final int bindingTarget = TextureTargets.bindingTarget(target);
        final int previous = previousBinding(bindingTarget);
        RENDER_BACKEND.bindTexture(bindingTarget, texture);
        try {
            RENDER_BACKEND.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
        } finally {
            RENDER_BACKEND.bindTexture(bindingTarget, previous);
        }
    }

    @Override
    public void texParameteri(int texture, int target, int pname, int param) {
        final int previous = bindForEdit(target, texture);
        try {
            GLSMTextures.glTexParameteri(target, pname, param);
        } finally {
            restoreBinding(target, previous);
        }
    }

    @Override
    public void texParameterf(int texture, int target, int pname, float param) {
        final int previous = bindForEdit(target, texture);
        try {
            GLSMTextures.glTexParameterf(target, pname, param);
        } finally {
            restoreBinding(target, previous);
        }
    }

    @Override
    public void texParameteriv(int texture, int target, int pname, IntBuffer params) {
        final int previous = bindForEdit(target, texture);
        try {
            GLSMTextures.glTexParameter(target, pname, params);
        } finally {
            restoreBinding(target, previous);
        }
    }

    @Override
    public void readBuffer(int framebuffer, int buffer) {
        final int previous = GLSMFramebuffer.getReadFramebuffer();
        if (previous != framebuffer) GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
        try {
            GLSMFramebuffer.glReadBuffer(buffer);
        } finally {
            if (previous != framebuffer) GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previous);
        }
    }

    @Override
    public void drawBuffers(int framebuffer, IntBuffer buffers) {
        final int previous = GLSMFramebuffer.getDrawFramebuffer();
        if (previous != framebuffer) GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        try {
            GLSMFramebuffer.glDrawBuffers(buffers);
        } finally {
            if (previous != framebuffer) GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previous);
        }
    }

    @Override
    public int getTexParameteri(int texture, int target, int pname) {
        final int previous = bindForEdit(target, texture);
        try {
            return GLSMTextures.glGetTexParameteri(target, pname);
        } finally {
            restoreBinding(target, previous);
        }
    }

    @Override
    public int getTexLevelParameteri(int texture, int level, int pname) {
        final int previous = previous2D();
        RENDER_BACKEND.bindTexture(GL11.GL_TEXTURE_2D, texture);
        try {
            return RENDER_BACKEND.getTexLevelParameteri(GL11.GL_TEXTURE_2D, level, pname);
        } finally {
            RENDER_BACKEND.bindTexture(GL11.GL_TEXTURE_2D, previous);
        }
    }

    @Override
    public void copyTexSubImage2D(int destTexture, int target, int i, int i1, int i2, int i3, int i4, int width, int height) {
        final int previous = previous2D();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, destTexture);
        try {
            RENDER_BACKEND.copyTexSubImage2D(target, i, i1, i2, i3, i4, width, height);
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        }
    }

    @Override
    public void bindTextureToUnit(int unit, int texture) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
    }

    @Override
    public void bindTextureToUnit(int target, int unit, int texture) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GLSMTextures.glBindTexture(target, texture);
    }

    @Override
    public int bufferStorage(int target, FloatBuffer data, int usage) {
        final int buffer = RENDER_BACKEND.genBuffers();
        GLSMBuffers.glBindBuffer(target, buffer);
        RENDER_BACKEND.bufferData(target, data, usage);
        GLSMBuffers.glBindBuffer(target, 0);

        return buffer;
    }

    @Override
    public void blitFramebuffer(int source, int dest, int offsetX, int offsetY, int width, int height, int offsetX2, int offsetY2, int width2, int height2,
        int bufferChoice, int filter) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dest);
        RENDER_BACKEND.blitFramebuffer(offsetX, offsetY, width, height, offsetX2, offsetY2, width2, height2, bufferChoice, filter);
    }

    @Override
    public void framebufferTexture2D(int fb, int fbtarget, int attachment, int target, int texture, int levels) {
        GLSMFramebuffer.glBindFramebuffer(fbtarget, fb);
        GLStateManager.glFramebufferTexture2D(fbtarget, attachment, target, texture, levels);
    }

    @Override
    public int createFramebuffer() {
        final int framebuffer = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        return framebuffer;
    }

    @Override
    public int createTexture(int target) {
        final int texture = GLStateManager.glGenTextures();
        GLSMTextures.glBindTexture(target, texture);
        return texture;
    }

    @Override
    public void textureStorage1D(int texture, int target, int levels, int internalFormat, int width) {
        final int previous = previousBinding(target);
        RENDER_BACKEND.bindTexture(target, texture);
        try {
            RENDER_BACKEND.texStorage1D(target, levels, internalFormat, width);
        } finally {
            RENDER_BACKEND.bindTexture(target, previous);
        }
    }

    @Override
    public void textureStorage2D(int texture, int target, int levels, int internalFormat, int width, int height) {
        final int previous = previousBinding(target);
        RENDER_BACKEND.bindTexture(target, texture);
        try {
            RENDER_BACKEND.texStorage2D(target, levels, internalFormat, width, height);
        } finally {
            RENDER_BACKEND.bindTexture(target, previous);
        }
    }

    @Override
    public void textureStorage3D(int texture, int target, int levels, int internalFormat, int width, int height, int depth) {
        final int previous = previousBinding(target);
        RENDER_BACKEND.bindTexture(target, texture);
        try {
            RENDER_BACKEND.texStorage3D(target, levels, internalFormat, width, height, depth);
        } finally {
            RENDER_BACKEND.bindTexture(target, previous);
        }
    }

    private static int previousBinding(int target) {
        // Non-2D edits bind directly on OpenGL and can follow a mod's untracked binding.
        if (target != GL11.GL_TEXTURE_2D && RENDER_BACKEND.isOpenGL()) {
            return RENDER_BACKEND.getInteger(TextureTargets.bindingQuery(target));
        }
        return GLSMTextures.getBoundTextureForTarget(target);
    }

    private static int previous2D() {
        return GLSMTextures.getBoundTextureForServerState();
    }

    private static int bindForEdit(int target, int texture) {
        final int previous = previousBinding(target);
        if (target == GL11.GL_TEXTURE_2D) {
            GLSMTextures.glBindTexture(target, texture);
        } else {
            RENDER_BACKEND.bindTexture(target, texture);
        }
        return previous;
    }

    private static void restoreBinding(int target, int previous) {
        if (target == GL11.GL_TEXTURE_2D) {
            GLSMTextures.glBindTexture(target, previous);
        } else {
            RENDER_BACKEND.bindTexture(target, previous);
        }
    }
}
