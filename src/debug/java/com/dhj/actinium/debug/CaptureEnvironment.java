package com.dhj.actinium.debug;

import com.dhj.actinium.config.ActiniumRuntimeOptions;
import com.dhj.actinium.mixins.MixinEarly;
import com.dhj.actinium.mixins.MixinLate;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import java.util.LinkedHashMap;
import java.util.Map;
import net.coderbot.iris.Iris;
import net.minecraft.client.Minecraft;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.common.Loader;
import org.lwjgl.opengl.GL11;

/** Copies the environment once when a manual recording starts. */
final class CaptureEnvironment {
    private CaptureEnvironment() {}

    static Map<String, ?> snapshot(Minecraft client) {
        var backend = BackendManager.RENDER_BACKEND;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("actinium", ActiniumRuntime.version());
        data.put("minecraft", "1.12.2");
        data.put("environment", Boolean.TRUE.equals(Launch.blackboard.get("fml.deobfuscatedEnvironment")) ? "dev" : "production");
        data.put("java", System.getProperty("java.version"));
        data.put("os", System.getProperty("os.name"));
        data.put("osVersion", System.getProperty("os.version"));
        data.put("backend", backend.getName());
        data.put("graphicsVendor", backend.getString(GL11.GL_VENDOR));
        data.put("graphicsRenderer", backend.getString(GL11.GL_RENDERER));
        data.put("graphicsVersion", backend.getString(GL11.GL_VERSION));
        data.put("dimension", client.world.provider.getDimension());
        data.put("displayWidth", client.displayWidth);
        data.put("displayHeight", client.displayHeight);
        data.put("renderDistance", client.gameSettings.renderDistanceChunks);
        data.put("shaderPack", Iris.getIrisConfig().getShaderPackName().orElse(""));
        data.put("shadersEnabled", Iris.getIrisConfig().areShadersEnabled());
        data.put("coremods", System.getProperty("fml.coreMods.load", ""));
        data.put("eligibleMixinConfigs", Map.of("early", MixinEarly.getEarlyMixinConfigs(),
            "late", new MixinLate().getMixinConfigs()));
        data.put("mods", Loader.instance().getActiveModList().stream()
            .map(mod -> Map.of("id", mod.getModId(), "version", mod.getVersion())).toList());
        data.put("settings", settings());
        return data;
    }

    private static Map<String, ?> settings() {
        var options = ActiniumRuntime.options();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("multiDraw", options.advanced.multiDrawMode.name());
        data.put("streaming", options.advanced.streamingUploadStrategy.name());
        data.put("directMemory", ActiniumRuntimeOptions.allowDirectMemoryAccess());
        data.put("modelRendererBatching", ActiniumRuntimeOptions.useModelRendererBatching());
        data.put("modelRendererDisplayLists", ActiniumRuntimeOptions.useModelRendererDisplayLists());
        data.put("fastLitItemRendering", ActiniumRuntimeOptions.useFastLitItemRendering());
        data.put("fastLitItemDisplayLists", ActiniumRuntimeOptions.useFastLitItemDisplayLists());
        data.put("cpuProfile", options.debug.collectCpuProfiles());
        data.put("gpuProfile", options.debug.collectGpuProfiles());
        data.put("preGlError", options.debug.enableFrameGlErrorCheck);
        data.put("postGlError", options.debug.enablePostRenderGlErrorCheck);
        data.put("redirectorDebug", options.debug.enableRedirectorDebug);
        data.put("redirectorLogSpam", options.debug.enableRedirectorLogSpam);
        data.put("redirectorClassDump", options.debug.enableRedirectorClassDump);
        return data;
    }
}
