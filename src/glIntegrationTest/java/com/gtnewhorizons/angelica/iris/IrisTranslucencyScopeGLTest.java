package com.gtnewhorizons.angelica.iris;

import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.recording.commands.DisplayListCommand;
import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.bytes.ByteList;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.layer.PassOverride;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class IrisTranslucencyScopeGLTest extends GLStateManagerIntegrationFixture {
    private static void observeDeclaration(ByteList observed) {
        DisplayListManager.recordComplexCommand(new DisplayListCommand() {
            @Override
            public void execute() {
                Boolean declaration = GbufferPrograms.getDeclaredTranslucency();
                observed.add(declaration == null ? (byte) -1 : declaration ? (byte) 1 : (byte) 0);
            }
        });
    }

    @BeforeEach
    void setup() {
        installDefaultGlsmConfig();
        GbufferPrograms.setTranslucencyDeclaration(null);
    }

    @AfterEach
    void cleanup() {
        GbufferPrograms.setTranslucencyDeclaration(null);
    }

    @Test
    void passOverridesRestoreEveryOuterDeclarationAcrossNestedScopes() {
        PassOverride translucent = PassOverride.of(null, Boolean.TRUE, null);
        PassOverride opaque = PassOverride.of(null, Boolean.FALSE, null);
        for (Boolean initial : new Boolean[]{null, Boolean.FALSE, Boolean.TRUE}) {
            GbufferPrograms.setTranslucencyDeclaration(initial);
            translucent.apply();
            try {
                assertEquals(Boolean.TRUE, GbufferPrograms.getDeclaredTranslucency());
                opaque.apply();
                try {
                    assertEquals(Boolean.FALSE, GbufferPrograms.getDeclaredTranslucency());
                    PassOverride.NONE.apply();
                    try {
                        assertNull(GbufferPrograms.getDeclaredTranslucency());
                    } finally {
                        PassOverride.NONE.clear();
                    }
                    assertEquals(Boolean.FALSE, GbufferPrograms.getDeclaredTranslucency());
                } finally {
                    opaque.clear();
                }
                assertEquals(Boolean.TRUE, GbufferPrograms.getDeclaredTranslucency());
            } finally {
                translucent.clear();
            }
            assertEquals(initial, GbufferPrograms.getDeclaredTranslucency());
        }
    }

    @Test
    void managedListReplayRestoresTheDeclarationActiveAtEachInvocation() {
        ByteList observed = new ByteArrayList();
        int list = GLSMDraws.glGenLists(1);
        try {
            GLSMDraws.glNewList(list, GL11.GL_COMPILE);
            try {
                for (Boolean declaration : new Boolean[]{Boolean.FALSE, Boolean.TRUE, null}) {
                    IrisDisplayListState.recordTranslucencyScope(declaration, true);
                    observeDeclaration(observed);
                }
                for (int depth = 0; depth < 3; depth++) {
                    IrisDisplayListState.recordTranslucencyScope(null, false);
                    observeDeclaration(observed);
                }
            } finally {
                GLSMDraws.glEndList();
            }
            for (Boolean initial : new Boolean[]{null, Boolean.FALSE, Boolean.TRUE}) {
                GbufferPrograms.setTranslucencyDeclaration(initial);
                observed.clear();
                GLSMDraws.glCallList(list);
                assertEquals(new ByteArrayList(new byte[]{(byte) 0, (byte) 1, (byte) -1, (byte) 1, (byte) 0,
                        initial == null ? (byte) -1 : initial ? (byte) 1 : (byte) 0}),
                    observed);
                assertEquals(initial, GbufferPrograms.getDeclaredTranslucency());
            }
        } finally {
            GLSMDraws.glDeleteLists(list, 1);
        }
    }
}
