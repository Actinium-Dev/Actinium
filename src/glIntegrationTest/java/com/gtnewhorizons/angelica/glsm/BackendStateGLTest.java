package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.suite.BackendOrderingSuite;
import com.gtnewhorizons.angelica.glsm.suite.BackendStateSuite;
import com.gtnewhorizons.angelica.glsm.suite.LogicOpSuite;
import org.junit.jupiter.api.BeforeAll;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendStateGLTest extends GLStateManagerIntegrationFixture implements BackendStateSuite, BackendOrderingSuite, LogicOpSuite {
    @BeforeAll
    static void selectOpenGL() {
        installDefaultGlsmConfig();
        assertTrue(RENDER_BACKEND.isOpenGL());
    }
}
