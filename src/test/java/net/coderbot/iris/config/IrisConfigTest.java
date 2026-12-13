package net.coderbot.iris.config;

import net.coderbot.iris.gui.option.IrisVideoSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IrisConfigTest {

    @TempDir
    Path tempDir;

    @Test
    void shadowGraphSettingsSurviveReloadAndOlderFilesUseDefaults() throws Exception {
        int previousAngle = IrisVideoSettings.shadowGraphAngleMilliDegrees;
        int previousHorizon = IrisVideoSettings.shadowGraphHorizonPercent;
        int previousDistance = IrisVideoSettings.shadowDistance;
        try {
            Path path = tempDir.resolve("shaders.properties");
            IrisConfig config = new IrisConfig(path);
            IrisVideoSettings.shadowGraphAngleMilliDegrees = 17;
            IrisVideoSettings.shadowGraphHorizonPercent = 86;
            config.save();
            IrisVideoSettings.shadowGraphAngleMilliDegrees = 0;
            IrisVideoSettings.shadowGraphHorizonPercent = 0;
            new IrisConfig(path).load();
            assertEquals(17, IrisVideoSettings.shadowGraphAngleMilliDegrees);
            assertEquals(86, IrisVideoSettings.shadowGraphHorizonPercent);

            Files.writeString(path, "maxShadowRenderDistance=12\n");
            config.load();
            assertEquals(12, IrisVideoSettings.shadowDistance);
            assertEquals(IrisVideoSettings.DEFAULT_SHADOW_GRAPH_ANGLE_MILLI_DEGREES,
                    IrisVideoSettings.shadowGraphAngleMilliDegrees);
            assertEquals(IrisVideoSettings.DEFAULT_SHADOW_GRAPH_HORIZON_PERCENT,
                    IrisVideoSettings.shadowGraphHorizonPercent);
        } finally {
            IrisVideoSettings.shadowGraphAngleMilliDegrees = previousAngle;
            IrisVideoSettings.shadowGraphHorizonPercent = previousHorizon;
            IrisVideoSettings.shadowDistance = previousDistance;
        }
    }

    @Test
    void initializeKeepsExplicitlyEnabledShaderPackAfterReload() throws Exception {
        Path properties = tempDir.resolve("shaders.properties");
        IrisConfig config = new IrisConfig(properties);
        config.setShaderPackName("BSL");
        config.setShadersEnabled(true);
        config.save();

        // new instance because reload() calls initialize() on a fresh object after changing the flag
        IrisConfig reloadingConfig = new IrisConfig(properties);
        reloadingConfig.setShadersEnabled(true);
        reloadingConfig.initialize();

        assertTrue(reloadingConfig.areShadersEnabled(), "reload must not turn shaders off when a valid pack is selected");
    }

    @Test
    void initializeKeepsExplicitlyDisabledShaderPackAfterReload() throws Exception {
        Path properties = tempDir.resolve("shaders.properties");
        IrisConfig config = new IrisConfig(properties);
        config.setShaderPackName("BSL");
        config.setShadersEnabled(true);
        config.save();

        // The RAM-only initializer should not re-read the old disk value after the user
        // disabled shaders and reload is about to re-create the pipeline.
        IrisConfig disablingConfig = new IrisConfig(properties);
        disablingConfig.setShadersEnabled(false);
        disablingConfig.initialize();

        assertFalse(disablingConfig.areShadersEnabled(), "reload must not re-enable shaders after the user disabled them");
    }

    @Test
    void initializeDisablesShadersWithoutSelectedPack() throws Exception {
        Path properties = tempDir.resolve("shaders.properties");
        IrisConfig config = new IrisConfig(properties);
        config.setShaderPackName(null);
        config.setShadersEnabled(true);
        config.save();

        IrisConfig loaded = new IrisConfig(properties);
        loaded.initialize();

        assertFalse(loaded.areShadersEnabled(), "no shader pack means shaders cannot be active");
    }
}
