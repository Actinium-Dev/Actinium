package com.dhj.actinium.gui;

import com.dhj.actinium.compat.modernui.MuiGuiScaleHook;
import com.dhj.actinium.compat.scalingguis.ScalingGuiCompat;
import com.dhj.actinium.config.ActiniumRuntimeOptions;
import com.dhj.actinium.render.FastLitItemDisplayListCache;
import com.dhj.actinium.render.entity.DroppedItemLimiter;
import com.dhj.actinium.render.fps.FpsReducer;
import com.dhj.actinium.render.frame.FramePacer;
import com.dhj.actinium.render.terrain.GpuCullingSettings;
import com.dhj.actinium.render.terrain.VintageRenderPassConfigurationBuilder;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.google.common.collect.ImmutableList;
import com.gtnewhorizon.gtnhlib.compat.Mods;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebugHooks;
import dhj.embeddedt.embeddium.api.options.OptionIdentifier;
import dhj.embeddedt.embeddium.api.options.control.ControlValueFormatter;
import dhj.embeddedt.embeddium.api.options.control.CyclingControl;
import dhj.embeddedt.embeddium.api.options.control.ExternalButtonControl;
import dhj.embeddedt.embeddium.api.options.control.SliderControl;
import dhj.embeddedt.embeddium.api.options.control.TickBoxControl;
import dhj.embeddedt.embeddium.api.options.structure.OptionFlag;
import dhj.embeddedt.embeddium.api.options.structure.OptionGroup;
import dhj.embeddedt.embeddium.api.options.structure.OptionImpact;
import dhj.embeddedt.embeddium.api.options.structure.OptionImpl;
import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import dhj.embeddedt.embeddium.api.options.structure.OptionStorage;
import dhj.embeddedt.embeddium.api.options.structure.StandardOptions;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.gui.TranslucencyMode;
import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;
import dhj.embeddedt.embeddium.impl.gui.options.CommonOptionPages;
import dhj.embeddedt.embeddium.impl.render.chunk.MultiDrawMode;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCulling;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCullingMode;
import dhj.embeddedt.embeddium.impl.render.culling.MultiDrawModeResolver;
import dhj.embeddedt.embeddium.impl.texture.MipmapGeneration;
import dhj.embeddedt.embeddium.impl.texture.TexelSampling;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.settings.GameSettings;

import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

public class ActiniumGameOptionPages {
    private static final SodiumGameOptions sodiumOpts = ActiniumRuntime.options();
    private static final MinecraftOptionsStorage vanillaOpts = new MinecraftOptionsStorage();

    private static int computeMaxRangeForRenderDistance(@SuppressWarnings("SameParameterValue") int injectedRenderDistance) {
        return injectedRenderDistance;
    }

    private static void setFastLitItemRendering(SodiumGameOptions opts, boolean value) {
        if (opts.advanced.useFastLitItemRendering != value) {
            opts.advanced.useFastLitItemRendering = value;
            FastLitItemDisplayListCache.clear();
        }
    }

    private static void setFastLitItemDisplayLists(SodiumGameOptions opts, boolean value) {
        if (opts.advanced.useFastLitItemDisplayLists != value) {
            opts.advanced.useFastLitItemDisplayLists = value;
            FastLitItemDisplayListCache.clear();
        }
    }

    private static OptionImpl<GameSettings, Integer> createGuiScaleSliderOption() {
        return OptionImpl.createBuilder(int.class, vanillaOpts)
                .setId(StandardOptions.Option.GUI_SCALE.cast())
                .setName(TextComponent.translatable("options.guiScale"))
                .setTooltip(TextComponent.translatable("sodium.options.gui_scale.tooltip"))
                .setControl(option -> new SliderControl(option, 0, MuiGuiScaleHook.getMaxGuiScale(), 1, ControlValueFormatter.guiScale()))
                .setBinding((opts, value) -> {
                    opts.guiScale = value;

                    Minecraft mc = Minecraft.getMinecraft();
                    mc.resize(mc.displayWidth, mc.displayHeight);
                }, opts -> opts.guiScale)
                .setDefaultValue(0)
                .build();
    }

    private static OptionImpl<GameSettings, Void> createGuiScaleExternalButtonOption() {
        return OptionImpl.createBuilder(Void.class, vanillaOpts)
                .setId(StandardOptions.Option.GUI_SCALE)
                .setName(TextComponent.translatable("options.guiScale"))
                .setTooltip(TextComponent.translatable("scalingguis.videosettings.button.tooltip"))
                .setControl(option -> new ExternalButtonControl(option,
                        ScalingGuiCompat::openConfigScreen,
                        TextComponent.translatable("scalingguis.videosettings.button")))
                .setBinding((opts, value) -> { }, opts -> null)
                .build();
    }

    private static OptionImpl<SodiumGameOptions, Void> createDeferredBlocksScreenOption(SodiumGameOptions sodiumOpts) {
        return OptionImpl.createBuilder(Void.class, sodiumOpts)
                .setId(OptionIdentifier.create("actinium", "deferred_blocks", Void.class))
                .setName(TextComponent.translatable("sodium.options.actinium.deferred_blocks.name"))
                .setTooltip(TextComponent.translatable("sodium.options.actinium.deferred_blocks.tooltip"))
                .setControl(option -> new ExternalButtonControl(option,
                        DeferredBlocksScreen::open,
                        TextComponent.translatable("sodium.options.actinium.deferred_blocks.button")))
                .setBinding((opts, value) -> { }, opts -> null)
                .build();
    }

    private static OptionImpl<SodiumGameOptions, Void> createShadowReplayExclusionsScreenOption() {
        return OptionImpl.createBuilder(Void.class, sodiumOpts)
                .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "entity_shadow_replay_excluded_classes", Void.class))
                .setName(TextComponent.translatable("sodium.options.actinium.entity_shadow_replay_excluded_classes.name"))
                .setTooltip(TextComponent.translatable("sodium.options.actinium.entity_shadow_replay_excluded_classes.tooltip"))
                .setControl(option -> new ExternalButtonControl(option,
                        EntityShadowReplayExcludedClassesScreen::open,
                        TextComponent.translatable("sodium.options.actinium.entity_shadow_replay_excluded_classes.button")))
                .setBinding((opts, value) -> { }, opts -> null)
                .build();
    }

    private static OptionImpl<SodiumGameOptions, Void> createPerformanceIndicatorScreenOption() {
        return OptionImpl.createBuilder(Void.class, sodiumOpts)
                .setId(OptionIdentifier.create("actinium", "performance_indicator_settings", Void.class))
                .setName(TextComponent.translatable("sodium.options.actinium.performance_indicator_settings.name"))
                .setTooltip(TextComponent.translatable("sodium.options.actinium.performance_indicator_settings.tooltip"))
                .setControl(option -> new ExternalButtonControl(option,
                        IndicatorScreen::open,
                        TextComponent.translatable("sodium.options.actinium.performance_indicator_settings.button")))
                .setBinding((opts, value) -> { }, opts -> null)
                .build();
    }

    private static OptionImpl<SodiumGameOptions, Boolean> createModelRendererBatchingOption(TextComponent tooltip) {
        return OptionImpl.createBuilder(boolean.class, sodiumOpts)
                .setId(StandardOptions.Option.MODEL_RENDERER_BATCHING.cast())
                .setName(TextComponent.translatable("sodium.options.actinium.model_renderer_batching.name"))
                .setTooltip(tooltip)
                .setControl(TickBoxControl::new)
                .setImpact(OptionImpact.MEDIUM)
                .setBinding((opts, value) -> opts.advanced.useModelRendererBatching = value, opts -> opts.advanced.useModelRendererBatching)
                .setDefaultValue(true)
                .build();
    }

    private static OptionImpl<SodiumGameOptions, Boolean> createModelRendererDisplayListsOption(TextComponent tooltip) {
        return OptionImpl.createBuilder(boolean.class, sodiumOpts)
                .setId(StandardOptions.Option.MODEL_RENDERER_DISPLAY_LISTS.cast())
                .setName(TextComponent.translatable("sodium.options.model_renderer_display_lists.name"))
                .setTooltip(tooltip)
                .setControl(TickBoxControl::new)
                .setImpact(OptionImpact.MEDIUM)
                .setBinding((opts, value) -> opts.advanced.useModelRendererDisplayLists = value, opts -> opts.advanced.useModelRendererDisplayLists)
                .setDefaultValue(true)
                .build();
    }

    private static OptionImpl<SodiumGameOptions, Boolean> createFastLitItemRenderingOption(TextComponent tooltip) {
        return OptionImpl.createBuilder(boolean.class, sodiumOpts)
                .setId(StandardOptions.Option.FAST_LIT_ITEM_RENDERING.cast())
                .setName(TextComponent.translatable("sodium.options.fast_lit_item_rendering.name"))
                .setTooltip(tooltip)
                .setControl(TickBoxControl::new)
                .setImpact(OptionImpact.LOW)
                .setBinding(ActiniumGameOptionPages::setFastLitItemRendering, opts -> opts.advanced.useFastLitItemRendering)
                .setDefaultValue(true)
                .build();
    }

    private static OptionImpl<SodiumGameOptions, Boolean> createFastLitItemDisplayListsOption(TextComponent tooltip) {
        return OptionImpl.createBuilder(boolean.class, sodiumOpts)
                .setId(StandardOptions.Option.FAST_LIT_ITEM_DISPLAY_LISTS.cast())
                .setName(TextComponent.translatable("sodium.options.fast_lit_item_display_lists.name"))
                .setTooltip(tooltip)
                .setControl(TickBoxControl::new)
                .setImpact(OptionImpact.MEDIUM)
                .setBinding(ActiniumGameOptionPages::setFastLitItemDisplayLists, opts -> opts.advanced.useFastLitItemDisplayLists)
                .setDefaultValue(true)
                .build();
    }

    private static OptionImpl<SodiumGameOptions, Boolean> createInstancedWeatherOption() {
        return OptionImpl.createBuilder(boolean.class, sodiumOpts)
                .setId(OptionIdentifier.create("actinium", "use_instanced_weather", Boolean.class))
                .setName(TextComponent.translatable("sodium.options.actinium.instanced_weather.name"))
                .setTooltip(TextComponent.translatable("sodium.options.actinium.instanced_weather.tooltip"))
                .setControl(TickBoxControl::new)
                .setImpact(OptionImpact.MEDIUM)
                .setBinding((opts, value) -> opts.advanced.useInstancedWeather = value, opts -> opts.advanced.useInstancedWeather)
                .setDefaultValue(true)
                .build();
    }

    private static VSyncMode[] supportedVSyncModes() {
        return Arrays.stream(VSyncMode.values()).filter(GLStateManager::supportsVSyncMode).toArray(VSyncMode[]::new);
    }

    public static OptionPage general() {
        List<OptionGroup> groups = new ObjectArrayList<>();

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Group.RENDERING)
                .setName(TextComponent.translatable("options.actinium.group.rendering"))
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setId(StandardOptions.Option.RENDER_DISTANCE.cast())
                        .setName(TextComponent.literal(I18n.format("options.renderDistance")))
                        .setTooltip(TextComponent.translatable("sodium.options.view_distance.tooltip"))
                        .setControl(option -> new SliderControl(option, 2, computeMaxRangeForRenderDistance(32), 1, ControlValueFormatter.translateVariable("options.chunks")))
                        .setBinding((options, value) -> options.renderDistanceChunks = value, options -> options.renderDistanceChunks)
                        .setImpact(OptionImpact.HIGH)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(12)
                        .build())
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setId(StandardOptions.Option.BRIGHTNESS.cast())
                        .setName(TextComponent.translatable("options.gamma"))
                        .setTooltip(TextComponent.translatable("sodium.options.brightness.tooltip"))
                        .setControl(opt -> new SliderControl(opt, 0, 100, 1, ControlValueFormatter.brightness()))
                        .setBinding((opts, value) -> opts.gammaSetting = (float) (value * 0.01D), (opts) -> (int) (opts.gammaSetting / 0.01D))
                        .setDefaultValue(0)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, vanillaOpts)
                        .setId(StandardOptions.Option.VIEW_BOBBING.cast())
                        .setName(TextComponent.translatable("options.viewBobbing"))
                        .setTooltip(TextComponent.translatable("sodium.options.view_bobbing.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.viewBobbing = value, opts -> opts.viewBobbing)
                        .setDefaultValue(true)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.DYNAMIC_FOV.cast())
                        .setName(TextComponent.translatable("sodium.options.dynamic_fov.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.dynamic_fov.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.quality.dynamicFov = value, opts -> opts.quality.dynamicFov)
                        .setImpact(OptionImpact.LOW)
                        .setDefaultValue(true)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Group.WINDOW)
                .setName(TextComponent.translatable("options.actinium.group.window"))
                .add(Mods.SCALINGGUIS
                        ? createGuiScaleExternalButtonOption()
                        : createGuiScaleSliderOption())
                .add(OptionImpl.createBuilder(FullscreenMode.class, sodiumOpts)
                        .setId(StandardOptions.Option.FULLSCREEN_MODE.cast())
                        .setName(TextComponent.translatable("celeritas.options.fullscreen_mode.name"))
                        .setTooltip(TextComponent.translatable("celeritas.options.fullscreen_mode.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, FullscreenMode.class))
                        .setBinding((opts, value) -> ActiniumWindowModeController.applyMode(Minecraft.getMinecraft(), opts, value),
                                ActiniumWindowModeController::resolveConfiguredMode)
                        .build())
                .add(OptionImpl.createBuilder(VSyncMode.class, sodiumOpts)
                        .setId(StandardOptions.Option.VSYNC.cast())
                        .setName(TextComponent.translatable("options.vsync"))
                        .setTooltip(TextComponent.translatable("sodium.options.v_sync.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, ActiniumGameOptionPages::supportedVSyncModes,
                                mode -> TextComponent.translatable(switch (mode) {
                                    case ON -> "options.on";
                                    case OFF -> "options.off";
                                    case MAILBOX -> "sodium.options.v_sync.mailbox";
                                })))
                        .setBinding((opts, value) -> {
                            if (value.tearFree() && GLStateManager.supportsVSyncMode(VSyncMode.MAILBOX)) {
                                opts.window.preferMailbox = value == VSyncMode.MAILBOX;
                            }
                            GLStateManager.setVSyncMode(value);
                            FramePacer.invalidate();
                            GameSettings settings = vanillaOpts.getData();
                            if (settings.enableVsync != value.tearFree()) {
                                settings.enableVsync = value.tearFree();
                                settings.saveOptions();
                            }
                        }, opts -> GLStateManager.getEffectiveVSyncMode())
                        .setImpact(OptionImpact.VARIES)
                        .build())
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setId(StandardOptions.Option.MAX_FRAMERATE.cast())
                        .setName(TextComponent.translatable("options.framerateLimit"))
                        .setTooltip(TextComponent.translatable("sodium.options.fps_limit.tooltip"))
                        .setControl(option -> new SliderControl(option, 10, 260, 10, ControlValueFormatter.fpsLimit()))
                        .setBinding((opts, value) -> opts.limitFramerate = value, opts -> opts.limitFramerate)
                        .setDefaultValue(120)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "loading_screen_framerate_limit", int.class))
                        .setName(TextComponent.translatable("options.actinium.loadingScreenFramerateLimit"))
                        .setTooltip(TextComponent.translatable("options.actinium.loadingScreenFramerateLimit.tooltip"))
                        .setControl(option -> new SliderControl(option, 30, 240, 10, ControlValueFormatter.fpsLimit()))
                        .setBinding((opts, value) -> opts.performance.loadingScreenFramerateLimit = value,
                                opts -> opts.performance.loadingScreenFramerateLimit)
                        .setDefaultValue(60)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer_limit_menu", boolean.class))
                        .setName(TextComponent.translatable("options.actinium.fpsReducer.limitMenu"))
                        .setTooltip(TextComponent.translatable("options.actinium.fpsReducer.limitMenu.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> {
                            opts.reducer.limitMenuFrameRate = value;
                            FpsReducer.markConfigChanged();
                        }, opts -> opts.reducer.limitMenuFrameRate)
                        .setDefaultValue(true)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Group.INDICATORS)
                .setName(TextComponent.translatable("options.actinium.group.indicators"))
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setId(StandardOptions.Option.ATTACK_INDICATOR.cast())
                        .setName(TextComponent.translatable("options.attackIndicator"))
                        .setTooltip(TextComponent.translatable("sodium.options.attack_indicator.tooltip"))
                        .setControl(opts -> new CyclingControl<>(opts, new Integer[] { 0, 1, 2 }, new TextComponent[] {
                                TextComponent.translatable("options.off"),
                                TextComponent.translatable("options.attack.crosshair"),
                                TextComponent.translatable("options.attack.hotbar") }))
                        .setBinding((opts, value) -> opts.attackIndicator = value, (opts) -> opts.attackIndicator)
                        .setDefaultValue(1)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create("actinium", "performance_indicator", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.performance_indicator.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.performance_indicator.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.performanceIndicator.enabled = value,
                                opts -> opts.performanceIndicator.enabled)
                        .setDefaultValue(false)
                        .build())
                .add(createPerformanceIndicatorScreenOption())
                .build());

        groups.add(GraphicsOptionPage.link(sodiumOpts));

        return new OptionPage(StandardOptions.Pages.GENERAL, TextComponent.translatable("stat.generalButton"), ImmutableList.copyOf(groups));
    }

    public static OptionPage quality() {
        List<OptionGroup> groups = new ObjectArrayList<>();
        int maxAnisotropy = VintageRenderPassConfigurationBuilder.maxTerrainAnisotropy();

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Group.DETAILS)
                .setName(TextComponent.translatable("options.actinium.group.details"))
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setId(StandardOptions.Option.CLOUDS.cast())
                        .setName(TextComponent.translatable("options.renderClouds"))
                        .setTooltip(TextComponent.translatable("sodium.options.clouds_quality.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, new Integer[] { 0, 1, 2}, new TextComponent[] {
                                TextComponent.translatable("options.off"),
                                TextComponent.translatable("options.clouds.fast"),
                                TextComponent.translatable("options.clouds.fancy") }))
                        .setBinding((opts, value) -> {
                            opts.clouds = value;
                        }, opts -> {
                            return opts.clouds;
                        })
                        .setImpact(OptionImpact.LOW)
                        .setDefaultValue(2)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "cloud_render_distance", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.cloud_render_distance.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.cloud_render_distance.tooltip"))
                        .setControl(o -> new SliderControl(o, 0, 32, 1,
                                ControlValueFormatter.translateDisabledOrVariable(
                                        "sodium.options.actinium.cloud_render_distance.vanilla",
                                        "sodium.options.actinium.cloud_render_distance.value")))
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.quality.cloudRenderDistanceChunks = value,
                                opts -> opts.quality.cloudRenderDistanceChunks)
                        .setDefaultValue(0)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "cloud_scale", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.cloud_scale.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.cloud_scale.tooltip"))
                        .setControl(o -> new SliderControl(o, 1, 4, 1, ControlValueFormatter.multiplier()))
                        .setImpact(OptionImpact.LOW)
                        .setBinding((opts, value) -> opts.quality.cloudScale = value, opts -> opts.quality.cloudScale)
                        .setDefaultValue(1)
                        .build())
                .add(OptionImpl.createBuilder(SodiumGameOptions.GraphicsQuality.class, sodiumOpts)
                        .setId(StandardOptions.Option.WEATHER.cast())
                        .setName(TextComponent.translatable("soundCategory.weather"))
                        .setTooltip(TextComponent.translatable("sodium.options.weather_quality.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, SodiumGameOptions.GraphicsQuality.class))
                        .setBinding((opts, value) -> opts.quality.weatherQuality = value, opts -> opts.quality.weatherQuality)
                        .setImpact(OptionImpact.MEDIUM)
                        .setDefaultValue(SodiumGameOptions.GraphicsQuality.DEFAULT)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "circular_fog", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.circular_fog.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.circular_fog.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.quality.circularFog = value, opts -> opts.quality.circularFog)
                        .setImpact(OptionImpact.LOW)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "modern_lava_fog", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.modern_lava_fog.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.modern_lava_fog.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.quality.modernLavaFog = value, opts -> opts.quality.modernLavaFog)
                        .setImpact(OptionImpact.LOW)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(SodiumGameOptions.GraphicsQuality.class, sodiumOpts)
                        .setId(StandardOptions.Option.LEAVES.cast())
                        .setName(TextComponent.translatable("sodium.options.leaves_quality.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.leaves_quality.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, SodiumGameOptions.GraphicsQuality.class))
                        .setBinding((opts, value) -> opts.quality.leavesQuality = value, opts -> opts.quality.leavesQuality)
                        .setImpact(OptionImpact.MEDIUM)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(SodiumGameOptions.GraphicsQuality.DEFAULT)
                        .build())
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setId(StandardOptions.Option.PARTICLES.cast())
                        .setName(TextComponent.translatable("options.particles"))
                        .setTooltip(TextComponent.translatable("sodium.options.particle_quality.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, new Integer[] { 0, 1, 2}, new TextComponent[] {
                                TextComponent.translatable("options.particles.all"),
                                TextComponent.translatable( "options.particles.decreased"),
                                TextComponent.translatable("options.particles.minimal") }))
                        .setBinding((opts, value) -> opts.particleSetting = value, (opts) -> opts.particleSetting)
                        .setImpact(OptionImpact.MEDIUM)
                        .setDefaultValue(0)
                        .build())
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setId(StandardOptions.Option.SMOOTH_LIGHT.cast())
                        .setName(TextComponent.translatable("options.ao"))
                        .setTooltip(TextComponent.translatable("sodium.options.smooth_lighting.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, new Integer[] { 0, 1, 2}, new TextComponent[] {
                                TextComponent.translatable("options.ao.off"),
                                TextComponent.translatable("options.ao.min"),
                                TextComponent.translatable("options.ao.max") }))
                        .setBinding((opts, value) -> opts.ambientOcclusion = value, opts -> opts.ambientOcclusion)
                        .setImpact(OptionImpact.LOW)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(2)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(StandardOptions.Option.BIOME_BLEND.cast())
                        .setName(TextComponent.translatable("sodium.options.biomeBlendRadius"))
                        .setTooltip(TextComponent.translatable("sodium.options.biome_blend.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 14, 1, ControlValueFormatter.biomeBlend()))
                        .setBinding((opts, value) -> opts.quality.legacyBiomeBlendRadius = value, opts -> opts.quality.legacyBiomeBlendRadius)
                        .setImpact(OptionImpact.LOW)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(3)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "biome_color_noise", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.biome_color_noise.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.biome_color_noise.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.LOW)
                        .setBinding((opts, value) -> opts.quality.useBiomeColorNoise = value, opts -> opts.quality.useBiomeColorNoise)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(true)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "biome_color_noise_grass", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.biome_color_noise.grass.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.biome_color_noise.grass.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 50, 1, ControlValueFormatter.percentage()))
                        .setBinding((opts, value) -> opts.quality.biomeColorNoiseGrassIntensity = value / 100.0F,
                                opts -> Math.round(opts.quality.biomeColorNoiseGrassIntensity * 100))
                        .setImpact(OptionImpact.LOW)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(8)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "biome_color_noise_foliage", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.biome_color_noise.foliage.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.biome_color_noise.foliage.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 50, 1, ControlValueFormatter.percentage()))
                        .setBinding((opts, value) -> opts.quality.biomeColorNoiseFoliageIntensity = value / 100.0F,
                                opts -> Math.round(opts.quality.biomeColorNoiseFoliageIntensity * 100))
                        .setImpact(OptionImpact.LOW)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(8)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "biome_color_noise_water", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.biome_color_noise.water.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.biome_color_noise.water.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 50, 1, ControlValueFormatter.percentage()))
                        .setBinding((opts, value) -> opts.quality.biomeColorNoiseWaterIntensity = value / 100.0F,
                                opts -> Math.round(opts.quality.biomeColorNoiseWaterIntensity * 100))
                        .setImpact(OptionImpact.LOW)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(8)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(StandardOptions.Option.CHUNK_FADE_IN_DURATION.cast())
                        .setName(TextComponent.translatable("celeritas.options.chunk_fade_in_duration.name"))
                        .setTooltip(TextComponent.translatable("celeritas.options.chunk_fade_in_duration.tooltip"))
                        .setControl(o -> new SliderControl(o, 0, 2000, 100, ControlValueFormatter.translateVariable("celeritas.options.chunk_fade_in_duration.value")))
                        .setImpact(OptionImpact.LOW)
                        .setBinding((opts, value) -> opts.quality.chunkFadeInDuration = value, opts -> opts.quality.chunkFadeInDuration)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(0)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, vanillaOpts)
                        .setId(StandardOptions.Option.ENTITY_SHADOWS.cast())
                        .setName(TextComponent.translatable("options.entityShadows"))
                        .setTooltip(TextComponent.translatable("sodium.options.entity_shadows.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.entityShadows = value, opts -> opts.entityShadows)
                        .setImpact(OptionImpact.LOW)
                        .setDefaultValue(true)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.VIGNETTE.cast())
                        .setName(TextComponent.translatable("sodium.options.vignette.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.vignette.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.quality.enableVignette = value, opts -> opts.quality.enableVignette)
                        .setImpact(OptionImpact.LOW)
                        .setDefaultValue(true)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "glint_world", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.glint_world.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.glint_world.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.quality.glintWorld = value, opts -> opts.quality.glintWorld)
                        .setImpact(OptionImpact.LOW)
                        .setDefaultValue(true)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "shader_glint_speed", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.shader_glint_speed.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.shader_glint_speed.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 100, 1, ControlValueFormatter.percentage()))
                        .setBinding((opts, value) -> opts.quality.glintSpeed = value, opts -> opts.quality.glintSpeed)
                        .setDefaultValue(50)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "shader_glint_strength", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.shader_glint_strength.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.shader_glint_strength.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 100, 1, ControlValueFormatter.percentage()))
                        .setBinding((opts, value) -> opts.quality.glintStrength = value, opts -> opts.quality.glintStrength)
                        .setDefaultValue(100)
                        .build())
                .add(OptionImpl.createBuilder(SodiumGameOptions.GuiSupersampling.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "gui_block_supersampling",
                                SodiumGameOptions.GuiSupersampling.class))
                        .setName(TextComponent.translatable("options.actinium.guiSupersampling.name"))
                        .setTooltip(TextComponent.translatable("options.actinium.guiSupersampling.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, SodiumGameOptions.GuiSupersampling.class))
                        .setBinding((opts, value) -> opts.quality.guiBlockSupersampling = value,
                                opts -> opts.quality.guiBlockSupersampling)
                        .setImpact(OptionImpact.LOW)
                        .setDefaultValue(SodiumGameOptions.GuiSupersampling.OFF)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Group.MIPMAPS)
                .setName(TextComponent.translatable("options.actinium.group.mipmaps"))
                .add(OptionImpl.createBuilder(int.class, vanillaOpts)
                        .setId(StandardOptions.Option.MIPMAP_LEVEL.cast())
                        .setName(TextComponent.translatable("options.mipmapLevels"))
                        .setTooltip(TextComponent.translatable("sodium.options.mipmap_levels.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 4, 1, ControlValueFormatter.multiplier()))
                        .setBinding((opts, value) -> opts.mipmapLevels = value, opts -> opts.mipmapLevels)
                        .setImpact(OptionImpact.MEDIUM)
                        .setFlags(OptionFlag.REQUIRES_ASSET_RELOAD)
                        .setDefaultValue(4)
                        .build())
                .add(OptionImpl.createBuilder(MipmapGeneration.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "mipmap_generation", MipmapGeneration.class))
                        .setName(TextComponent.translatable("sodium.options.mipmap_generation.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.mipmap_generation.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, MipmapGeneration.class))
                        .setBinding((opts, value) -> opts.quality.mipmapGeneration = value,
                                opts -> opts.quality.mipmapGeneration)
                        .setFlags(OptionFlag.REQUIRES_ASSET_RELOAD)
                        .setDefaultValue(MipmapGeneration.CELERITAS)
                        .build())
                .add(OptionImpl.createBuilder(TexelSampling.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "texel_sampling", TexelSampling.class))
                        .setName(TextComponent.translatable("celeritas.options.texel_sampling.name"))
                        .setTooltip(TextComponent.translatable("celeritas.options.texel_sampling.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, TexelSampling.class))
                        .setEnabled(VintageRenderPassConfigurationBuilder.supportsTexelBlending())
                        .setBinding((opts, value) -> opts.quality.texelSampling = value,
                                opts -> opts.quality.texelSampling)
                        .setImpact(OptionImpact.LOW)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(TexelSampling.NEAREST)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.RGSS_TEXTURE_FILTERING.cast())
                        .setName(TextComponent.translatable("celeritas.options.rgss_texture_filtering.name"))
                        .setTooltip(TextComponent.translatable("celeritas.options.rgss_texture_filtering.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.quality.useRgssTextureFiltering = value,
                                opts -> opts.quality.useRgssTextureFiltering)
                        .setImpact(OptionImpact.MEDIUM)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "terrain_anisotropy", int.class))
                        .setName(TextComponent.translatable("celeritas.options.terrain_anisotropy.name"))
                        .setTooltip(TextComponent.translatable("celeritas.options.terrain_anisotropy.tooltip"))
                        .setControl(o -> new SliderControl(o, 1, Math.max(2, maxAnisotropy),
                                1, ControlValueFormatter.translateVariable("celeritas.options.terrain_anisotropy.value")))
                        .setEnabled(maxAnisotropy > 1)
                        .setBinding((opts, value) -> opts.quality.terrainAnisotropy = value,
                                opts -> Math.clamp(opts.quality.terrainAnisotropy, 1, maxAnisotropy))
                        .setImpact(OptionImpact.MEDIUM)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(1)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Group.SORTING)
                .setName(TextComponent.translatable("options.actinium.group.sorting"))
                .add(OptionImpl.createBuilder(TranslucencyMode.class, sodiumOpts)
                        .setId(StandardOptions.Option.TRANSLUCENT_FACE_SORTING.cast())
                        .setName(TextComponent.translatable("sodium.options.translucency_mode.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.translucency_mode.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, TranslucencyMode.class))
                        .setImpact(OptionImpact.VARIES)
                        .setBinding((opts, value) -> opts.performance.translucencyMode = value,
                                opts -> opts.performance.translucencyMode)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(TranslucencyMode.FAST)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create("celeritas", "block_entities_before_translucent_terrain", boolean.class))
                        .setName(TextComponent.translatable("celeritas.options.block_entities_before_translucent_terrain.name"))
                        .setTooltip(TextComponent.translatable("celeritas.options.block_entities_before_translucent_terrain.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.performance.blockEntitiesBeforeTranslucentTerrain = value,
                                opts -> opts.performance.blockEntitiesBeforeTranslucentTerrain)
                        .setDefaultValue(true)
                        .build())
                .build());

        return new OptionPage(StandardOptions.Pages.QUALITY, TextComponent.translatable("sodium.options.pages.quality"), ImmutableList.copyOf(groups));
    }

    public static OptionPage performance(SodiumGameOptions sodiumOpts) {
        var fastBlockRenderer = OptionImpl.createBuilder(boolean.class, sodiumOpts)
                .setId(OptionIdentifier.create("celeritas", "fast_block_renderer", boolean.class))
                .setName(TextComponent.translatable("celeritas.options.fast_block_renderer.name"))
                .setTooltip(TextComponent.translatable("celeritas.options.fast_block_renderer.tooltip"))
                .setControl(TickBoxControl::new)
                .setImpact(OptionImpact.MEDIUM)
                .setBinding((opts, value) -> opts.performance.useFastBlockRenderer = value, opts -> opts.performance.useFastBlockRenderer)
                .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                .setDefaultValue(true)
                .build();
        return CommonOptionPages.performance(sodiumOpts, List.of(fastBlockRenderer, createDeferredBlocksScreenOption(sodiumOpts)));
    }

    public static OptionPage advanced() {
        return advanced(sodiumOpts, MultiDrawModeResolver::supportsMultiDrawIndirect,
                () -> MultiDrawModeResolver.resolve(MultiDrawMode.AUTO), GpuCulling::isAvailable,
                () -> GpuCulling.hardwareAvailability() == GpuCulling.Availability.AVAILABLE);
    }

    static OptionPage advanced(SodiumGameOptions sodiumOpts, BooleanSupplier supportsIndirect,
                               Supplier<MultiDrawMode> autoDrawMode,
                               BooleanSupplier cullingAvailable, BooleanSupplier supportsCulling) {
        List<OptionGroup> groups = new ObjectArrayList<>();

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Group.CPU_SAVING)
                .setName(TextComponent.translatable("options.actinium.group.cpu_saving"))
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(StandardOptions.Option.CPU_FRAMES_AHEAD.cast())
                        .setName(TextComponent.translatable("sodium.options.cpu_render_ahead_limit.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.cpu_render_ahead_limit.tooltip"))
                        .setControl(opt -> new SliderControl(opt, 0, 9, 1, ControlValueFormatter.translateVariable("sodium.options.cpu_render_ahead_limit.value")))
                        .setBinding((opts, value) -> opts.advanced.cpuRenderAheadLimit = value, opts -> opts.advanced.cpuRenderAheadLimit)
                        .setEnabledPredicate(() -> LWJGL.isOpenGLVersionSupported(3, 2))
                        .setDefaultValue(0)
                        .build()
                )
                .add(OptionImpl.createBuilder(MultiDrawMode.class, sodiumOpts)
                        .setId(StandardOptions.Option.MULTIDRAW_MODE.cast())
                        .setName(TextComponent.translatable("sodium.options.multidraw_mode.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.multidraw_mode.tooltip"))
                        .setControl(option -> new CyclingControl<>(option,
                                () -> allowedMultiDrawModes(supportsIndirect.getAsBoolean()),
                                mode -> mode == MultiDrawMode.AUTO
                                        ? TextComponent.translatable("sodium.options.multidraw_mode.auto_resolved",
                                                autoDrawMode.get().getLocalizedName())
                                        : mode.getLocalizedName()))
                        .setBinding((opts, value) -> opts.advanced.multiDrawMode = value, opts -> opts.advanced.multiDrawMode)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(MultiDrawMode.AUTO)
                        .build()
                )
                .add(OptionImpl.createBuilder(GpuCullingMode.class, sodiumOpts)
                        .setId(OptionIdentifier.create("actinium", "gpu_culling_mode", GpuCullingMode.class))
                        .setName(TextComponent.translatable("options.actinium.gpuCullingMode"))
                        .setTooltip(TextComponent.translatable("options.actinium.gpuCullingMode.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, GpuCullingMode.class,
                                new GpuCullingMode[] { GpuCullingMode.CPU_ONLY, GpuCullingMode.COMPUTE }))
                        .setBinding((opts, value) -> {
                            opts.performance.gpuCullingMode = value;
                            GpuCullingSettings.apply(opts);
                        }, opts -> opts.performance.gpuCullingMode)
                        .setEnabledPredicate(cullingAvailable)
                        .setDisabledDisplayValue(GpuCullingMode.CPU_ONLY)
                        .setImpact(OptionImpact.HIGH)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValueSupplier(() -> supportsCulling.getAsBoolean()
                                ? GpuCullingMode.COMPUTE : GpuCullingMode.CPU_ONLY)
                        .build()
                )
                .add(OptionImpl.createBuilder(SodiumGameOptions.StreamingUploadStrategy.class, sodiumOpts)
                        .setId(StandardOptions.Option.STREAMING_UPLOAD_STRATEGY.cast())
                        .setName(TextComponent.translatable("sodium.options.streaming_upload_strategy.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.streaming_upload_strategy.tooltip"))
                        .setControl(option -> new CyclingControl<>(option, SodiumGameOptions.StreamingUploadStrategy.class))
                        .setBinding((opts, value) -> opts.advanced.streamingUploadStrategy = value, opts -> opts.advanced.streamingUploadStrategy)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(SodiumGameOptions.StreamingUploadStrategy.MAP_BUFFER_RANGE)
                        .build()
                )
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.DEFERRED_PARTICLE_BATCHING.cast())
                        .setName(TextComponent.translatable("sodium.options.enable_deferred_batching.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.enable_deferred_batching.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.advanced.enableDeferredBatching = value, opts -> opts.advanced.enableDeferredBatching)
                        .setDefaultValue(true)
                        .build()
                )
                .add(createInstancedWeatherOption())
                .build());

        groups.add(OptionGroup.createBuilder()
                .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "entity_batching_group", Void.class))
                .setName(TextComponent.translatable("options.actinium.group.entity_batching"))
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "entity_batching", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.entity_batching.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.entity_batching.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.performance.enableEntityBatching = value, opts -> opts.performance.enableEntityBatching)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(true)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "cube_instancing", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.cube_instancing.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.cube_instancing.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.performance.enableCubeInstancing = value, opts -> opts.performance.enableCubeInstancing)
                        .setEnabledPredicate(AngelicaConfig::enableEntityBatching)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(true)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "gpu_cube_data", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.gpu_cube_data.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.gpu_cube_data.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.performance.enableGpuCubeData = value, opts -> opts.performance.enableGpuCubeData)
                        .setEnabledPredicate(() -> AngelicaConfig.enableEntityBatching() && RENDER_BACKEND.supportsGpuModelData())
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "entity_texture_atlas", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.entity_texture_atlas.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.entity_texture_atlas.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.performance.enableEntityTextureAtlas = value, opts -> opts.performance.enableEntityTextureAtlas)
                        .setEnabledPredicate(AngelicaConfig::enableEntityBatching)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(true)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "model_face_culling", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.model_face_culling.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.model_face_culling.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.performance.enableModelFaceCulling = value, opts -> opts.performance.enableModelFaceCulling)
                        .setEnabledPredicate(AngelicaConfig::enableEntityBatching)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "gpu_shadow_projection", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.gpu_shadow_projection.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.gpu_shadow_projection.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.performance.enableGpuShadowProjection = value, opts -> opts.performance.enableGpuShadowProjection)
                        .setEnabledPredicate(() -> AngelicaConfig.enableEntityBatching() && RENDER_BACKEND.supportsGpuModelData())
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "entity_shadow_replay", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.entity_shadow_replay.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.entity_shadow_replay.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.performance.enableEntityShadowReplay = value, opts -> opts.performance.enableEntityShadowReplay)
                        .setEnabledPredicate(AngelicaConfig::enableEntityBatching)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(false)
                        .build())
                .add(createShadowReplayExclusionsScreenOption())
                .add(createModelRendererBatchingOption(TextComponent.translatable("sodium.options.actinium.model_renderer_batching.tooltip")))
                .add(createModelRendererDisplayListsOption(TextComponent.translatable("sodium.options.model_renderer_display_lists.tooltip")))
                .add(createFastLitItemRenderingOption(TextComponent.translatable("sodium.options.fast_lit_item_rendering.tooltip")))
                .add(createFastLitItemDisplayListsOption(TextComponent.translatable("sodium.options.fast_lit_item_display_lists.tooltip")))
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "item_renderer_cache_size", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.item_renderer_cache_size.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.item_renderer_cache_size.tooltip"))
                        .setControl(option -> new SliderControl(option, 256, 1024, 64, ControlValueFormatter.number()))
                        .setBinding((opts, value) -> opts.performance.itemRendererCacheSize = value, opts -> opts.performance.itemRendererCacheSize)
                        .setImpact(OptionImpact.MEDIUM)
                        .setDefaultValue(512)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create("actinium", "dropped_item_limit", int.class))
                        .setName(TextComponent.translatable("sodium.options.dropped_item_limit.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.dropped_item_limit.tooltip"))
                        .setControl(option -> new SliderControl(option, 32, DroppedItemLimiter.UNLIMITED, 32,
                                value -> value == DroppedItemLimiter.UNLIMITED
                                        ? TextComponent.translatable("sodium.options.dropped_item_limit.unlimited")
                                        : TextComponent.literal(Integer.toString(value))))
                        .setBinding((opts, value) -> opts.performance.droppedItemLimit = value, opts -> opts.performance.droppedItemLimit)
                        .setImpact(OptionImpact.VARIES)
                        .setDefaultValue(256)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer", Void.class))
                .setName(TextComponent.translatable("options.actinium.group.fps_reducer"))
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer_enabled", boolean.class))
                        .setName(TextComponent.translatable("options.actinium.fpsReducer.enabled"))
                        .setTooltip(TextComponent.translatable("options.actinium.fpsReducer.enabled.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> {
                            opts.reducer.enabled = value;
                            FpsReducer.markConfigChanged();
                        }, opts -> opts.reducer.enabled)
                        .setImpact(OptionImpact.MEDIUM)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer_gui_world_limit", int.class))
                        .setName(TextComponent.translatable("options.actinium.fpsReducer.guiWorldLimit"))
                        .setTooltip(TextComponent.translatable("options.actinium.fpsReducer.guiWorldLimit.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 120, 5, ControlValueFormatter.fpsLimit()))
                        .setBinding((opts, value) -> opts.reducer.guiWorldFpsLimit = value, opts -> opts.reducer.guiWorldFpsLimit)
                        .setDefaultValue(15)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer_unfocused_limit", int.class))
                        .setName(TextComponent.translatable("options.actinium.fpsReducer.unfocusedLimit"))
                        .setTooltip(TextComponent.translatable("options.actinium.fpsReducer.unfocusedLimit.tooltip"))
                        .setControl(option -> new SliderControl(option, 5, 120, 5, ControlValueFormatter.fpsLimit()))
                        .setBinding((opts, value) -> {
                            opts.reducer.unfocusedFpsLimit = value;
                            FpsReducer.markConfigChanged();
                        }, opts -> opts.reducer.unfocusedFpsLimit)
                        .setDefaultValue(10)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer_unfocused_volume", int.class))
                        .setName(TextComponent.translatable("options.actinium.fpsReducer.unfocusedVolume"))
                        .setTooltip(TextComponent.translatable("options.actinium.fpsReducer.unfocusedVolume.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 100, 5, ControlValueFormatter.percentage()))
                        .setBinding((opts, value) -> {
                            opts.reducer.unfocusedVolume = value;
                            FpsReducer.markConfigChanged();
                        }, opts -> opts.reducer.unfocusedVolume)
                        .setDefaultValue(100)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer_idle_minutes", int.class))
                        .setName(TextComponent.translatable("options.actinium.fpsReducer.idleMinutes"))
                        .setTooltip(TextComponent.translatable("options.actinium.fpsReducer.idleMinutes.tooltip"))
                        .setControl(option -> new SliderControl(option, 1, 30, 1, ControlValueFormatter.number()))
                        .setBinding((opts, value) -> {
                            opts.reducer.idleTimeoutMinutes = value;
                            FpsReducer.markConfigChanged();
                        }, opts -> opts.reducer.idleTimeoutMinutes)
                        .setDefaultValue(5)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer_idle_limit", int.class))
                        .setName(TextComponent.translatable("options.actinium.fpsReducer.idleLimit"))
                        .setTooltip(TextComponent.translatable("options.actinium.fpsReducer.idleLimit.tooltip"))
                        .setControl(option -> new SliderControl(option, 5, 120, 5, ControlValueFormatter.fpsLimit()))
                        .setBinding((opts, value) -> {
                            opts.reducer.idleFpsLimit = value;
                            FpsReducer.markConfigChanged();
                        }, opts -> opts.reducer.idleFpsLimit)
                        .setDefaultValue(30)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer_idle_volume", int.class))
                        .setName(TextComponent.translatable("options.actinium.fpsReducer.idleVolume"))
                        .setTooltip(TextComponent.translatable("options.actinium.fpsReducer.idleVolume.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 100, 5, ControlValueFormatter.percentage()))
                        .setBinding((opts, value) -> {
                            opts.reducer.idleVolume = value;
                            FpsReducer.markConfigChanged();
                        }, opts -> opts.reducer.idleVolume)
                        .setDefaultValue(100)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "fps_reducer_minimized_volume", int.class))
                        .setName(TextComponent.translatable("options.actinium.fpsReducer.minimizedVolume"))
                        .setTooltip(TextComponent.translatable("options.actinium.fpsReducer.minimizedVolume.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 100, 5, ControlValueFormatter.percentage()))
                        .setBinding((opts, value) -> {
                            opts.reducer.minimizedVolume = value;
                            FpsReducer.markConfigChanged();
                        }, opts -> opts.reducer.minimizedVolume)
                        .setDefaultValue(100)
                        .build())
                .build());

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Option.ALLOW_DIRECT_MEMORY_ACCESS.cast())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ALLOW_DIRECT_MEMORY_ACCESS.cast())
                        .setName(TextComponent.translatable("sodium.options.allow_direct_memory_access.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.allow_direct_memory_access.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.advanced.allowDirectMemoryAccess = value, opts -> opts.advanced.allowDirectMemoryAccess)
                        .setDefaultValue(true)
                        .build()
                )
                .build());

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Option.ACTINIUM_IGNORE_FRAMEBUFFER_ERRORS.cast())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_IGNORE_FRAMEBUFFER_ERRORS.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.ignore_framebuffer_errors.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.ignore_framebuffer_errors.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.advanced.ignoreFramebufferErrors = value, opts -> opts.advanced.ignoreFramebufferErrors)
                        .setDefaultValue(false)
                        .build()
                )
                .build());

        return new OptionPage(StandardOptions.Pages.ADVANCED, TextComponent.translatable("sodium.options.pages.advanced"), ImmutableList.copyOf(groups));
    }

    private static MultiDrawMode[] allowedMultiDrawModes(boolean supportsIndirect) {
        return supportsIndirect
            ? MultiDrawMode.VALUES
                : new MultiDrawMode[] { MultiDrawMode.AUTO, MultiDrawMode.DIRECT, MultiDrawMode.INDIVIDUAL };
    }

    public static OptionStorage<GameSettings> getVanillaOpts() {
        return vanillaOpts;
    }

    public static OptionStorage<SodiumGameOptions> getSodiumOpts() {
        return sodiumOpts;
    }
}
