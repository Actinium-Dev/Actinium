package com.dhj.actinium;

import java.util.Map;
import java.util.LinkedHashMap;

import com.dhj.actinium.command.ShaderSettingsCommand;
import com.dhj.actinium.command.UniformReadout;
import com.dhj.actinium.command.TogglePassCommand;
import com.dhj.actinium.compat.MissingModelCompat;
import com.dhj.actinium.compat.aquaacrobatics.AquaAcrobaticsCompat;
import com.dhj.actinium.compat.chunkanimator.ChunkAnimatorCompat;
import com.dhj.actinium.compat.fluidlogged.FluidloggedCompat;
import com.dhj.actinium.compat.glsm.VanillaTextureMirrorCompat;
import com.dhj.actinium.compat.kirino.KirinoCompat;
import com.dhj.actinium.compat.neofontrender.NeoFontRenderCompat;
import com.dhj.actinium.compat.neverenoughanimations.NeverEnoughAnimationsAlphaOverride;
import com.dhj.actinium.config.ActiniumConfig;
import com.dhj.actinium.config.ActiniumRuntimeOptions;
import com.dhj.actinium.debug.DebugEntrypoint;
import com.dhj.actinium.hud.runtime.PerformanceIndicators;
import com.dhj.actinium.mixin.vintage.core.terrain.AccessorEntityRenderer;
import com.dhj.actinium.render.CloudRenderer;
import com.dhj.actinium.render.FastLitItemDisplayListCache;
import com.dhj.actinium.render.dynamiclights.DynamicLights;
import com.dhj.actinium.render.entity.LivingRenderEvents;
import com.dhj.actinium.render.fps.FpsReducer;
import com.dhj.actinium.render.terrain.ActiniumWorldRenderer;
import com.dhj.actinium.render.terrain.GpuCullingSettings;
import com.dhj.actinium.render.world.WorldViewImpl;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.resourcepack.ResourcePackOptions;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.dhj.actinium.resourcepack.color.ResourcePackColors;
import com.dhj.actinium.resourcepack.ctm.TerrainPackRules;
import com.dhj.actinium.resourcepack.entity.ResourcePackEntities;
import com.dhj.actinium.resourcepack.cem.ResourcePackModels;
import com.dhj.actinium.resourcepack.hd.ResourcePackHd;
import com.dhj.actinium.resourcepack.gui.ResourcePackGuis;
import com.dhj.actinium.resourcepack.gui.ResourcePackLoadingScreens;
import com.dhj.actinium.resourcepack.gui.ResourcePackPanorama;
import com.dhj.actinium.resourcepack.item.ResourcePackItemFeatures;
import com.dhj.actinium.resourcepack.sky.ResourcePackSky;
import com.gtnewhorizon.gtnhlib.client.renderer.RuntimeOptionsBridge;
import com.gtnewhorizon.gtnhlib.client.renderer.postprocessing.PostProcessingBridge;
import com.gtnewhorizon.gtnhlib.compat.Mods;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.compat.FogDistanceModeBridge;
import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebugHooks;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.iris.IrisGLSMBridge;
import com.gtnewhorizons.angelica.iris.ShaderWarmup;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.tesr.AngelicaTesrMeshCache;
import com.gtnewhorizons.angelica.rendering.tesr.EntityTextureAtlas;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.TesrLifecycle;
import com.mojang.realmsclient.gui.ChatFormatting;
import dhj.embeddedt.embeddium.impl.common.util.MathUtil;
import dhj.embeddedt.embeddium.impl.common.util.NativeBuffer;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.runtime.EmbeddiumRuntimeOptions;
import net.coderbot.iris.Iris;
import net.coderbot.iris.celeritas.WorldRendererCompatBridge;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.debug.IrisDebugOptions;
import net.coderbot.iris.gl.shader.StandardMacros;
import net.coderbot.iris.pipeline.AdaptiveShadowBoundsStats;
import net.coderbot.iris.pipeline.InstancingSupportProvider;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.coderbot.iris.uniforms.CloudAnimationCycle;
import net.coderbot.iris.uniforms.IrisExclusiveUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.Mod.EventHandler;
import net.minecraftforge.fml.common.event.FMLConstructionEvent;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLLoadCompleteEvent;
import net.minecraftforge.fml.common.event.FMLModIdMappingEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.io.IOException;
import java.lang.management.ManagementFactory;

@Mod(modid =
        Actinium.MODID,
        useMetadata = true,
        clientSideOnly = true,
        acceptableRemoteVersions = "*",
        guiFactory = "com.dhj.actinium.gui.ActiniumGuiFactory",
        dependencies = "required-after:mixinbooter;required-after:modularui@[3.3.0,)"
)
public class Actinium {
    public static final String MODID = ActiniumRuntime.MODID;

    private boolean titleScreenOpened;

    @EventHandler
    public void onConstruct(FMLConstructionEvent event) {
        if (Loader.isModLoaded("continuity")) {
            throw new IllegalStateException("Actinium includes Continuity. Remove the standalone Continuity mod from the mods directory.");
        }
        ResourcePackOptions.importContinuityOptions(Loader.instance().getConfigDir().toPath());
        StandardMacros.setConnectedTexturesEnabledProvider(() -> ResourcePackOptions.enabled("connectedTextures"));
        StandardMacros.setTranslucencySortingProvider(() -> ActiniumRuntime.options().performance.translucencyMode.sorts());
        TerrainPackRules.register();
        ResourcePackItemFeatures.register();
        ResourcePackColors.register();
        ResourcePackEntities.register();
        ResourcePackModels.register();
        ResourcePackSky.register();
        ResourcePackHd.register();
        ResourcePackLoadingScreens.register();
        ResourcePackPanorama.register();
        ResourcePackGuis.register();
        ResourcePackReload.install();
        GLSMConfig.workerThreadCount = ActiniumConfig.workerThreadCount;

        var container = Loader.instance().getIndexedModList().get(MODID);
        String version = container != null ? container.getVersion() : "unknown";
        ActiniumRuntime.setVersion(version);
        RuntimeOptionsBridge.setAllowDirectMemoryAccess(ActiniumRuntimeOptions::allowDirectMemoryAccess);
        FogDistanceModeBridge.setCircularFogEnabledProvider(() -> ActiniumRuntime.options().quality.circularFog);
        EmbeddiumRuntimeOptions.setChunkMultiDrawMode(() -> ActiniumRuntime.options().advanced.multiDrawMode);
        GLSMConfig.useVertexPulling = () -> ActiniumRuntime.options().performance.useVertexPulling;
        PostProcessingBridge.setDepthTextureProvider(framebuffer -> ((IRenderTargetExt) framebuffer).iris$getDepthTextureId());
        PostProcessingBridge.setLightmapColorAccessor(renderer -> ((AccessorEntityRenderer) renderer).getLightmapColors());
        PostProcessingBridge.setLightmapTextureAccessor(renderer -> ((AccessorEntityRenderer) renderer).getLightmapTexture());
        PostProcessingBridge.setNightVisionBrightnessInvoker(
            (entity, partialTicks) -> ((AccessorEntityRenderer) Minecraft.getMinecraft().entityRenderer)
                .invokeGetNightVisionBrightness(entity, partialTicks));
        WorldRendererCompatBridge.setProvider(ActiniumWorldRenderer::instanceNullable);
        WorldViewBridge.setView(new WorldViewImpl());
        InstancingSupportProvider.setProvider(new InstancingSupportProvider.Provider() {
            @Override
            public boolean cubeInstancingEnabled() {
                return AngelicaConfig.cubeInstancingEnabled();
            }

            @Override
            public boolean gpuCubeDataEnabled() {
                return AngelicaConfig.gpuCubeDataEnabled();
            }

            @Override
            public boolean templateAtlasEnabled() {
                return AngelicaConfig.enableEntityBatching() && AngelicaConfig.enableEntityTextureAtlas();
            }
        });
        CloudAnimationCycle.setTicks(CloudRenderer::cloudCycleTicks);
        if (Mods.FLUIDLOGGED_API) {
            IrisExclusiveUniforms.setBoatFluidLookup(FluidloggedCompat::getFluidOrReal);
        }
        if (Loader.isModLoaded("aquaacrobatics")) {
            IrisExclusiveUniforms.setSwimmingLookup(AquaAcrobaticsCompat::isSwimming);
        }
        DebugEntrypoint.initialize();
        IrisDebugOptions.setBridge(new IrisDebugOptions.Bridge() {




            @Override
            public boolean enableFrameGlErrorCheck() {
                return ActiniumRuntime.options().debug.enableFrameGlErrorCheck();
            }

            @Override
            public boolean enablePostRenderGlErrorCheck() {
                return ActiniumRuntime.options().debug.enablePostRenderGlErrorCheck();
            }

            @Override
            public boolean collectGpuProfiles() {
                return ActiniumRuntime.options().debug.collectGpuProfiles();
            }

            @Override
            public boolean ignoreFramebufferErrors() {
                return ActiniumRuntime.options().advanced.ignoreFramebufferErrors;
            }

            @Override
            public boolean enableIris() {
                return ActiniumConfig.enableIris;
            }

            @Override
            public boolean enableCeleritas() {
                return ActiniumConfig.enableCeleritas;
            }

            @Override
            public boolean defineIsIris() {
                return ActiniumConfig.defineIsIris;
            }

            @Override
            public boolean enableHardcodedCustomUniforms() {
                return ActiniumConfig.enableHardcodedCustomUniforms;
            }

            @Override
            public boolean disableF3Additions() {
                return ActiniumConfig.disableF3Additions;
            }

            @Override
            public boolean useTotalWorldTime() {
                return ActiniumConfig.useTotalWorldTime;
            }

            @Override
            public void cycleAnimationsMode() {
                ClientProxy.animationsMode.next();
            }
        });
        GLSMPerfDebugHooks.addStatsProvider(Actinium::collectExtraPerfStats);
        GLSMPerfDebugHooks.setEnabledChangeListener(Actinium::reloadShaderPipelineForPerfDebug);

        GLSMHooks.textureBindSyncCallback = VanillaTextureMirrorCompat.createCallback();
        LivingRenderEvents.setBeforeDispatch(DeferredTextureBinding::consumeNow);

        initializeDistantHorizonsCompat();
        MinecraftForge.EVENT_BUS.register(this);
    }

    @EventHandler
    public void onInit(FMLInitializationEvent event) {
        GLStateManager.setVSyncPreference(ActiniumRuntime.options().window.preferMailbox ? VSyncMode.MAILBOX : VSyncMode.ON);
        GpuCullingSettings.initialize(ActiniumRuntime.options());
        if (Mods.NEOFONTRENDER) {
            NeoFontRenderCompat.initialize();
        }
        ChunkAnimatorCompat.install();
        KirinoCompat.install();
        NeverEnoughAnimationsAlphaOverride.install();
        ClientProxy.configureShaderDiskCache();
        FpsReducer.init();
        DebugEntrypoint.registerKeyBindings();
        DynamicLights.initialize((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager());

        ((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager())
                .registerReloadListener(resourceManager -> MissingModelCompat.onResourceManagerReload());
        GLSMHooks.TEXTURE_DELETE.addListener(deletion -> {
            EntityTextureAtlas.INSTANCE.onTextureDeleted(deletion.textureId);
            ModelPartBatcher.INSTANCE.invalidateModelTexture(deletion.textureId);
        });
        ((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager())
                .registerReloadListener(resourceManager -> TesrLifecycle.reset());
        MinecraftForge.EVENT_BUS.register(new AngelicaTesrMeshCache.ReloadListener());

        if ((Boolean) Launch.blackboard.get("fml.deobfuscatedEnvironment")) {
            ClientCommandHandler.instance.registerCommand(new TogglePassCommand());
        }

        if (Iris.enabled) {
            IrisGLSMBridge.register();
            Iris.INSTANCE.fmlInitEvent();
            MinecraftForge.EVENT_BUS.register(Iris.INSTANCE);
            ClientCommandHandler.instance.registerCommand(new ShaderSettingsCommand());
        }

    }

    @EventHandler
    public void onLoadComplete(FMLLoadCompleteEvent event) {
        if (Iris.enabled && GLStateManager.isMainThread()) Iris.compileDuringSplash();
    }

    @EventHandler
    public void onRegistryRemap(FMLModIdMappingEvent event) {
        // Restoring the client registry also changes IDs, even when Forge reports no individual remaps.
        if (Iris.enabled) Iris.onRegistryRemap();
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (!event.getWorld().isRemote) return;
        TesrLifecycle.reset();
    }

    /**
     * Distant Horizons owns its own integration (the {@code IIrisAccessor} binding and the deferred LOD
     * toggle); Actinium only installs the shader-side DH render programs that DH then triggers itself.
     */
    private static void initializeDistantHorizonsCompat() {
        if (Iris.enabled && Mods.DISTANTHORIZONS) {
            DHCompat.run();
        }
    }

    private static Map<String, Number> collectExtraPerfStats() {
        Map<String, Number> values = new LinkedHashMap<>(FastLitItemDisplayListCache.collectStatsAndReset());
        values.putAll(AdaptiveShadowBoundsStats.collectStatsAndReset());
        return values;
    }

    private static void reloadShaderPipelineForPerfDebug() {
        if (!Iris.enabled || Minecraft.getMinecraft().world == null) {
            return;
        }
        try {
            Iris.reload();
        } catch (IOException | RuntimeException exception) {
            Iris.logger.error("Failed to reload shader pipeline after changing Actinium perf debug", exception);
        }
    }

    /**
     * Starts the shader warmup on the first title screen. That is the earliest point where the render
     * thread is idle, so class loading for the shader pipeline happens before any world is opened.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onTitleScreenOpened(GuiOpenEvent event) {
        if (titleScreenOpened || event.isCanceled() || !(event.getGui() instanceof GuiMainMenu)) {
            return;
        }
        titleScreenOpened = true;
        if (Iris.enabled) {
            ShaderWarmup.start();
        }
        DebugEntrypoint.registerStartupActions();
    }

    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.END && GLSMPerfDebug.isEnabled()) {
            GLSMPerfDebug.pollCounters();
        }
        PerformanceIndicators.onRenderTick(event);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END && !Minecraft.getMinecraft().isGamePaused()) {
            DynamicLights.tick();
            UniformReadout.onClientTick(Minecraft.getMinecraft());
        }
    }

    @SubscribeEvent
    public void onF3Text(RenderGameOverlayEvent.Text event) {
        if (!Minecraft.getMinecraft().gameSettings.showDebugInfo) {
            return;
        }

        var strings = event.getRight();
        strings.add("");
        strings.add(String.format("%s%s Renderer (%s)", ChatFormatting.AQUA, "Actinium", ActiniumRuntime.version()));

        if (Minecraft.getMinecraft().isReducedDebug()) {
            return;
        }

        BackendManager.RENDER_BACKEND.appendDebugLines(strings);
        var renderer = ActiniumWorldRenderer.instanceNullable();

        if (renderer != null) {
            strings.addAll(renderer.getDebugStrings());
        }

        String kirinoStatus = KirinoCompat.debugStatus();
        if (kirinoStatus != null) {
            strings.add(kirinoStatus);
        }

        var size = strings.size();
        for (int i = 0; i < size; i++) {
            String str = strings.get(i);

            if (str.startsWith("Allocated:")) {
                strings.add(i + 1, getNativeMemoryString());
                break;
            }
        }
    }

    private static String getNativeMemoryString() {
        return "Off-Heap: +" + MathUtil.toMib(getNativeMemoryUsage()) + "MB";
    }

    private static long getNativeMemoryUsage() {
        return ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage().getUsed() + NativeBuffer.getTotalAllocated();
    }

    public static SodiumGameOptions options() {
        return ActiniumRuntime.options();
    }
}
