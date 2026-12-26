package com.dhj.actinium.compat.thaumicaugmentation;

import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.iris.WorldRenderRecovery;
import com.gtnewhorizons.angelica.api.world.WorldDrawStage;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ThaumicShaderTilesGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @BeforeEach
    void enterMainView() {
        RenderWorldRecursionGuard.enter();
    }

    @AfterEach
    void exitView() {
        RenderWorldRecursionGuard.exit();
    }

    @Test
    void passOneTilesSurviveUntilTheNextSolidPassAndDrawOnlyOnce() {
        List<String> queue = new ArrayList<>();
        List<List<String>> draws = new ArrayList<>();
        ThaumicShaderTiles tiles = new ThaumicShaderTiles(() -> {
            draws.add(List.copyOf(queue));
            queue.clear();
        });
        try {
            assertTrue(tiles.enqueue(List.of(queue), () -> fail(), false));
            queue.add("obelisk");
            tiles.draw(1, 0.5f);
            RenderWorldRecursionGuard.exit();
            RenderWorldRecursionGuard.enter();
            assertTrue(draws.isEmpty());
            assertTrue(tiles.enqueue(List.of(queue), () -> fail(), false));
            queue.add("glass");
            tiles.draw(0, 0.75f);
            tiles.draw(0, 0.25f);
            assertEquals(List.of(List.of("obelisk", "glass")), draws);
            assertFalse(WorldDrawStage.hasDrawers());
        } finally {
            tiles.discard();
        }
    }

    @Test
    void interruptedTileRestoresOuterStateAndDoesNotReplay() {
        RuntimeException failure = new IllegalStateException("shader tile");
        List<String> queue = new ArrayList<>();
        ThaumicShaderTiles tiles = new ThaumicShaderTiles(() -> {
            assertEquals(0, GLSMTextures.getActiveTextureUnit());
            GLSMMatrices.glPushMatrix();
            GLSMDepthStencilAlpha.glDepthMask(false);
            GLSMPrograms.glUseProgram(0);
            throw failure;
        });
        int previousUnit = GLSMTextures.getActiveTextureUnit();
        boolean previousMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int previousProgram = GLSMPrograms.getActiveProgram();
        int program = GL20.glCreateProgram();
        int shader = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        int depth = WorldRenderRecovery.modelViewDepth();
        try {
            GL20.glShaderSource(shader, "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }");
            GL20.glCompileShader(shader);
            GL20.glAttachShader(program, shader);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            GLSMPrograms.glUseProgram(program);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMDepthStencilAlpha.glDepthMask(true);
            assertTrue(tiles.enqueue(List.of(queue), () -> assertTrue(queue.isEmpty()), false));
            queue.add("glass");
            assertSame(failure, assertThrows(IllegalStateException.class, () -> tiles.draw(0, 0)));
            assertEquals(depth, WorldRenderRecovery.modelViewDepth());
            assertEquals(1, GLSMTextures.getActiveTextureUnit());
            assertEquals(program, GLSMPrograms.getActiveProgram());
            assertEquals(program, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertTrue(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
            assertTrue(queue.isEmpty());
            assertFalse(WorldDrawStage.hasDrawers(0));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            tiles.discard();
            GLSMPrograms.glUseProgram(previousProgram);
            GL20.glDeleteShader(shader);
            GL20.glDeleteProgram(program);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + previousUnit);
            GLSMDepthStencilAlpha.glDepthMask(previousMask);
        }
    }
}
