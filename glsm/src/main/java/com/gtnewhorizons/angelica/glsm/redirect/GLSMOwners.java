package com.gtnewhorizons.angelica.glsm.redirect;

/** Resolves the JVM owners of redirected entry points without loading GLSM. */
final class GLSMOwners {
    private static final String GLSM = "com/gtnewhorizons/angelica/glsm/";
    private static final String STATE_MANAGER = GLSM + "GLStateManager";

    private GLSMOwners() {}

    static String owner(String name) {
        return switch (name) {
            // Crash reports can query the driver before GLStateManager can initialize.
            case "glGetError", "glGetString", "glGetStringi" -> GLSM + "GLSMQueries";
            case "glNamedFramebufferReadBuffer", "glNamedFramebufferDrawBuffer", "glNamedFramebufferDrawBuffers", "nglNamedFramebufferDrawBuffers",
                 "glFramebufferReadBufferEXT", "glFramebufferDrawBufferEXT", "glFramebufferDrawBuffersEXT", "nglFramebufferDrawBuffersEXT" -> GLSM + "GLSMFramebuffer";
            case "glBindVertexBuffers", "glVertexBindingDivisor" -> GLSM + "GLSMVertexInput";
            case "glPushDebugGroup", "glPopDebugGroup", "glPatchParameteri", "glPatchParameterfv", "glPatchParameter" -> GLSM + "GLSMDraws";
            case "glClipControl", "glSampleMaski", "glMinSampleShading" -> GLSM + "GLSMRasterizer";
            case "glClampColor" -> GLSM + "GLSMDepthStencilAlpha";
            case "glGetInteger64", "glGetInteger64v", "glGetInteger64i", "glGetInteger64i_v", "glGetFloati", "glGetFloati_v", "glGetDoublei", "glGetDoublei_v" -> GLSM + "GLSMQueries";
            case "glEnablei", "glDisablei", "glIsEnabledi" -> GLSM + "GLSMEnable";
            case "glBlendFunci", "glBlendFuncSeparatei", "glBlendEquationi", "glBlendEquationSeparatei", "glColorMaski" -> GLSM + "GLSMBlend";
            case "glViewportIndexedf", "glViewportIndexedfv", "glViewportIndexed", "glViewportArrayv", "glViewportArray",
                 "glScissorIndexed", "glScissorIndexedv", "glScissorArrayv", "glScissorArray" -> GLSM + "GLSMRasterizer";
            case "glDepthRangeIndexed", "glDepthRangeArrayv", "glDepthRangeArray" -> GLSM + "GLSMDepthStencilAlpha";
            case "glVertexAttrib2f", "glVertexAttrib2s", "glVertexAttrib3f", "glVertexAttrib4f",
                 "glVertexAttribPointer", "glVertexAttribIPointer", "glVertexAttribDivisor", "glVertexAttribDivisorARB",
                 "glVertexAttribFormat", "glVertexAttribIFormat", "glVertexAttribBinding", "glGetVertexAttrib" -> STATE_MANAGER;
            default -> {
                if (name.startsWith("glGetVertexAttrib")) yield GLSM + "GLSMQueries";
                if (name.startsWith("glVertexAttrib")) yield GLSM + "GLSMCurrentAttribs";
                yield STATE_MANAGER;
            }
        };
    }
}
