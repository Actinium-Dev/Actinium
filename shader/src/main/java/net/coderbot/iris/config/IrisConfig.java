package net.coderbot.iris.config;

import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.option.DisplayColorSpace;
import net.coderbot.iris.gui.option.IrisVideoSettings;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.Properties;

/** Persists shader pack selection and Iris video settings. */
public class IrisConfig {
	private static final String COMMENT =
		"This file stores configuration options for " + Iris.MODNAME + ", such as the currently active shaderpack";

	private String shaderPackName;
	private boolean enableShaders;
	// A button or API toggle must survive initialize() rereading the previous selection.
	private boolean enableShadersExplicitlySet;
	private boolean disableUpdateMessage;
	private boolean enableDebugOptions;
	private boolean allowUnknownShaders;
	private boolean saveCompiledShaders;
	private boolean shaderSettingsInScreenshots;

	private final Path propertiesPath;

	public IrisConfig(Path propertiesPath) {
		shaderPackName = null;
		enableShaders = true;
		disableUpdateMessage = false;
		enableDebugOptions = false;
		saveCompiledShaders = false;
		shaderSettingsInScreenshots = true;
		this.propertiesPath = propertiesPath;
	}

	public void initialize() throws IOException {
		load();
		if (shaderPackName == null && !enableShadersExplicitlySet) {
			enableShaders = false;
		}
		if (!Files.exists(propertiesPath)) {
			save();
		}
	}

	public boolean isInternal() {
		return false;
	}

	public Optional<String> getShaderPackName() {
		return Optional.ofNullable(shaderPackName);
	}

	public void setShaderPackName(String name) {
		if (name == null || name.equals("(internal)") || name.isEmpty()) {
			this.shaderPackName = null;
		} else {
			this.shaderPackName = name;
		}
	}

	public boolean areShadersEnabled() {
		return enableShaders;
	}

	public boolean shouldDisableUpdateMessage() {
		return disableUpdateMessage;
	}

	public void setShadersEnabled(boolean enabled) {
		this.enableShaders = enabled;
		this.enableShadersExplicitlySet = true;
	}

	public boolean areDebugOptionsEnabled() {
		return enableDebugOptions;
	}

	public void setDebugOptionsEnabled(boolean enabled) throws IOException {
		saveOption("enableDebugOptions", enabled);
		this.enableDebugOptions = enabled;
	}

	public boolean shouldAllowUnknownShaders() {
		return allowUnknownShaders;
	}

	/** Controls the ALLOWS_UNKNOWN_SHADERS conditional seen by shader packs. */
	public void setUnknown(boolean allowed) throws IOException {
		saveOption("allowUnknownShaders", allowed);
		this.allowUnknownShaders = allowed;
	}

	public boolean shouldEmbedShaderSettingsInScreenshots() {
		return shaderSettingsInScreenshots;
	}

	public void setShaderSettingsInScreenshots(boolean embed) throws IOException {
		saveOption("shaderSettingsInScreenshots", embed);
		this.shaderSettingsInScreenshots = embed;
	}

	public boolean shouldSaveCompiledShaders() {
		return saveCompiledShaders;
	}

	public void setSaveCompiledShaders(boolean save) throws IOException {
		saveOption("saveCompiledShaders", save);
		this.saveCompiledShaders = save;
		ProgramBinaryCache.setEnabled(save);
		if (!save) {
			ProgramBinaryCache.deleteAll();
		}
	}

	public void load() throws IOException {
		if (!Files.exists(propertiesPath)) {
			return;
		}

		Properties properties = new Properties();
		try (InputStream is = Files.newInputStream(propertiesPath)) {
			properties.load(is);
		}
		shaderPackName = properties.getProperty("shaderPack");
		if (!enableShadersExplicitlySet) {
			enableShaders = !"false".equals(properties.getProperty("enableShaders"));
		}
		enableDebugOptions = "true".equals(properties.getProperty("enableDebugOptions"));
		allowUnknownShaders = "true".equals(properties.getProperty("allowUnknownShaders"));
		disableUpdateMessage = "true".equals(properties.getProperty("disableUpdateMessage"));
		saveCompiledShaders = "true".equals(properties.getProperty("saveCompiledShaders"));
		shaderSettingsInScreenshots = !"false".equals(properties.getProperty("shaderSettingsInScreenshots"));
		ProgramBinaryCache.setEnabled(saveCompiledShaders);
		String colorSpace = properties.getProperty("colorSpace", DisplayColorSpace.SRGB.name());
		try {
			IrisVideoSettings.colorSpace = DisplayColorSpace.valueOf(colorSpace);
		} catch (IllegalArgumentException invalid) {
			Iris.logger.warn("Unknown display color space '{}', using sRGB", colorSpace);
			IrisVideoSettings.colorSpace = DisplayColorSpace.SRGB;
		}
		IrisVideoSettings.shadowGraphAngleMilliDegrees = readShadowGraphSetting(properties,
				"shadowGraphAngleMilliDegrees", IrisVideoSettings.DEFAULT_SHADOW_GRAPH_ANGLE_MILLI_DEGREES);
		IrisVideoSettings.shadowGraphHorizonPercent = readShadowGraphSetting(properties,
				"shadowGraphHorizonPercent", IrisVideoSettings.DEFAULT_SHADOW_GRAPH_HORIZON_PERCENT);
        try {
            IrisVideoSettings.shadowDistance = Integer.parseInt(properties.getProperty("maxShadowRenderDistance", "32"));
        } catch (NumberFormatException e) {
            Iris.logger.error("Shadow distance setting reset; value is invalid.");
            IrisVideoSettings.shadowDistance = 32;
            save();
        }

		if (shaderPackName != null) {
			if (shaderPackName.equals("(internal)") || shaderPackName.isEmpty()) {
				shaderPackName = null;
			}
		}
	}

	private static int readShadowGraphSetting(Properties properties, String key, int defaultValue) {
		String raw = properties.getProperty(key);
		if (raw == null) {
			return defaultValue;
		}
		try {
			int value = Integer.parseInt(raw);
			if (value >= 0 && value <= 100) {
				return value;
			}
		} catch (NumberFormatException e) {
			Iris.logger.warn("Invalid %s value '%s', using %d".formatted(key, raw, defaultValue));
			return defaultValue;
		}
		Iris.logger.warn("%s is outside 0..100 (%s), using %d".formatted(key, raw, defaultValue));
		return defaultValue;
	}

	public void save() throws IOException {
		storeProperties(propertiesPath, properties(), COMMENT);
	}

	// Publish a changed preference in memory only after the atomic file replacement succeeds.
	private void saveOption(String key, boolean value) throws IOException {
		var properties = properties();
		properties.setProperty(key, Boolean.toString(value));
		storeProperties(propertiesPath, properties, COMMENT);
	}

	private Properties properties() {
		final Properties properties = new Properties();
		properties.setProperty("shaderPack", getShaderPackName().orElse(""));
		properties.setProperty("enableShaders", enableShaders ? "true" : "false");
		properties.setProperty("enableDebugOptions", enableDebugOptions ? "true" : "false");
		properties.setProperty("allowUnknownShaders", Boolean.toString(allowUnknownShaders));
		properties.setProperty("disableUpdateMessage", disableUpdateMessage ? "true" : "false");
		properties.setProperty("saveCompiledShaders", saveCompiledShaders ? "true" : "false");
		properties.setProperty("shaderSettingsInScreenshots", Boolean.toString(shaderSettingsInScreenshots));
		properties.setProperty("colorSpace", IrisVideoSettings.colorSpace.name());
		properties.setProperty("maxShadowRenderDistance", String.valueOf(IrisVideoSettings.shadowDistance));
		properties.setProperty("shadowGraphAngleMilliDegrees", String.valueOf(IrisVideoSettings.shadowGraphAngleMilliDegrees));
		properties.setProperty("shadowGraphHorizonPercent", String.valueOf(IrisVideoSettings.shadowGraphHorizonPercent));
		return properties;
	}

	public static void storeProperties(Path path, Properties properties, String comment) throws IOException {
		Path target = path.toAbsolutePath();
		Path temporary = Files.createTempFile(target.getParent(), "iris-config-", ".tmp");
		try {
			try (OutputStream os = Files.newOutputStream(temporary)) {
				properties.store(os, comment);
			}
			try {
				Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException exception) {
				Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(temporary);
		}
	}
}
