package com.gtnewhorizons.angelica.lwjgl3;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.lwjgl.opengl.GL;

/** Entry points outside the desktop 3.2 table installed by LWJGL. */
final class GlesFunctions {
    final GlesUniformDefaults uniformDefaults = new GlesUniformDefaults();
    final long clearDepthf = require("glClearDepthf");
    final long depthRangef = require("glDepthRangef");
    final long genSamplers = require("glGenSamplers");
    final long deleteSamplers = require("glDeleteSamplers");
    final long bindSampler = require("glBindSampler");
    final long samplerParameteri = require("glSamplerParameteri");
    final long samplerParameterf = require("glSamplerParameterf");
    final long isSampler = require("glIsSampler");
    final long vertexAttribDivisor = require("glVertexAttribDivisor");
    final long blendFuncSeparatei = require("glBlendFuncSeparatei");
    final long blendEquationSeparatei = require("glBlendEquationSeparatei");
    final long colorMaski = require("glColorMaski");
    final long sampleMaski = require("glSampleMaski");
    final long minSampleShading = require("glMinSampleShading");
    final long patchParameteri = require("glPatchParameteri");
    final long texStorage2D = require("glTexStorage2D");
    final long texStorage3D = require("glTexStorage3D");
    final long clearTexImage = RenderSystem.hasExtension("GL_EXT_clear_texture") ? require("glClearTexImageEXT") : 0;
    final long dispatchCompute = require("glDispatchCompute");
    final long dispatchComputeIndirect = require("glDispatchComputeIndirect");
    final long bindImageTexture = require("glBindImageTexture");
    final long memoryBarrier = require("glMemoryBarrier");
    final long copyImageSubData = require("glCopyImageSubData");
    final long bindVertexBuffer = require("glBindVertexBuffer");
    final long vertexAttribFormat = require("glVertexAttribFormat");
    final long vertexAttribIFormat = require("glVertexAttribIFormat");
    final long vertexAttribBinding = require("glVertexAttribBinding");
    final long vertexBindingDivisor = require("glVertexBindingDivisor");
    final long drawArraysIndirect = require("glDrawArraysIndirect");
    final long drawElementsIndirect = require("glDrawElementsIndirect");

    static long require(String name) {
        long address = GL.getFunctionProvider().getFunctionAddress(name);
        if (address == 0) {
            throw new IllegalStateException("OpenGL ES 3.2 entry point unavailable: " + name);
        }
        return address;
    }
}
