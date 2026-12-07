package com.dhj.actinium.debug;

import com.dhj.actinium.config.ActiniumRuntimeOptions;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebugHooks;
import dhj.embeddedt.embeddium.api.options.OptionIdentifier;
import dhj.embeddedt.embeddium.api.options.control.ControlValueFormatter;
import dhj.embeddedt.embeddium.api.options.control.SliderControl;
import dhj.embeddedt.embeddium.api.options.control.TickBoxControl;
import dhj.embeddedt.embeddium.api.options.structure.OptionFlag;
import dhj.embeddedt.embeddium.api.options.structure.OptionGroup;
import dhj.embeddedt.embeddium.api.options.structure.OptionImpact;
import dhj.embeddedt.embeddium.api.options.structure.OptionImpl;
import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import dhj.embeddedt.embeddium.api.options.structure.StandardOptions;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import dhj.embeddedt.embeddium.api.options.control.ExternalButtonControl;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerTool;
import com.gtnewhorizons.angelica.debugger.tools.ToolStatus;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;
import net.minecraft.client.Minecraft;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Builds the diagnostic controls shipped in DEBUG artifacts. */
public final class DebugOptionPage {
    private static final SodiumGameOptions sodiumOpts = ActiniumRuntime.options();

    private DebugOptionPage() {}

    public static OptionPage create() {
        List<OptionGroup> groups = new ObjectArrayList<>();

        groups.add(OptionGroup.createBuilder()
            .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "low_frame_monitoring_group"))
            .add(toggleOption("low_frame_monitoring", (opts, value) -> opts.lowFrameMonitoring = value,
                opts -> opts.lowFrameMonitoring))
            .add(toggleOption("jfr_recording", (opts, value) -> opts.jfrRecording = value, opts -> opts.jfrRecording))
            .add(numberOption("low_frame_spike_ms", 10, 1000, 10, 100,
                (opts, value) -> opts.lowFrameSpikeMillis = value, opts -> opts.lowFrameSpikeMillis))
            .add(numberOption("low_frame_ms", 1, 200, 1, 33,
                (opts, value) -> opts.lowFrameMillis = value, opts -> opts.lowFrameMillis))
            .add(numberOption("low_frame_relative", 110, 500, 10, 150,
                (opts, value) -> opts.lowFrameRelativePercent = value, opts -> opts.lowFrameRelativePercent))
            .add(numberOption("low_frame_window", 1, 60, 1, 10,
                (opts, value) -> opts.lowFrameWindowSeconds = value, opts -> opts.lowFrameWindowSeconds))
            .add(numberOption("low_frame_sustained", 1, 30, 1, 2,
                (opts, value) -> opts.lowFrameSustainedSeconds = value, opts -> opts.lowFrameSustainedSeconds))
            .add(numberOption("low_frame_before", 0, 60, 1, 10,
                (opts, value) -> opts.lowFrameBeforeSeconds = value, opts -> opts.lowFrameBeforeSeconds))
            .add(numberOption("low_frame_after", 1, 60, 1, 5,
                (opts, value) -> opts.lowFrameAfterSeconds = value, opts -> opts.lowFrameAfterSeconds))
            .add(numberOption("low_frame_cooldown", 0, 300, 5, 30,
                (opts, value) -> opts.lowFrameCooldownSeconds = value, opts -> opts.lowFrameCooldownSeconds))
            .add(numberOption("low_frame_warmup", 0, 60, 1, 10,
                (opts, value) -> opts.lowFrameWarmupSeconds = value, opts -> opts.lowFrameWarmupSeconds))
            .add(numberOption("low_frame_history", 16, 1024, 16, 64,
                (opts, value) -> opts.lowFrameHistoryMiB = value, opts -> opts.lowFrameHistoryMiB))
            .add(numberOption("low_frame_disk", 128, 8192, 128, 1024,
                (opts, value) -> opts.lowFrameDiskMiB = value, opts -> opts.lowFrameDiskMiB))
            .add(numberOption("low_frame_gpu_wait", 0, 5000, 100, 500,
                (opts, value) -> opts.lowFrameGpuWaitMillis = value, opts -> opts.lowFrameGpuWaitMillis))
            .add(numberOption("jfr_history_seconds", 10, 600, 10, 120,
                (opts, value) -> opts.jfrHistorySeconds = value, opts -> opts.jfrHistorySeconds))
            .add(numberOption("jfr_history_mib", 16, 1024, 16, 256,
                (opts, value) -> opts.jfrHistoryMiB = value, opts -> opts.jfrHistoryMiB))
            .add(OptionImpl.createBuilder(Void.class, sodiumOpts)
                .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "jfr_export", Void.class))
                .setName(TextComponent.translatable("sodium.options.actinium.jfr_export.name"))
                .setTooltip(statusText(DebugEntrypoint.recordings().status()))
                .setControl(option -> new ExternalButtonControl(option, screen -> DebugEntrypoint.recordings().export(),
                    TextComponent.translatable("sodium.options.actinium.jfr_export.button")))
                .setBinding((opts, value) -> {}, opts -> null)
                .build())
            .build());

        groups.add(OptionGroup.createBuilder()
            .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "profiler_tools"))
            .add(toolOption(ProfilerTool.TRACY, (opts, value) -> opts.profilerTracy = value, opts -> opts.profilerTracy))
            .add(toggleOption("profiler_tracy_gpu", (opts, value) -> opts.profilerTracyGpu = value, opts -> opts.profilerTracyGpu))
            .add(toolOption(ProfilerTool.ITT, (opts, value) -> opts.profilerItt = value, opts -> opts.profilerItt))
            .add(libraryOption("profiler_itt_path", () -> sodiumOpts.debug.profilerIttPath,
                value -> sodiumOpts.debug.profilerIttPath = value))
            .add(toolOption(ProfilerTool.JFR, (opts, value) -> opts.profilerJfr = value, opts -> opts.profilerJfr))
            .add(toolOption(ProfilerTool.NVTX, (opts, value) -> opts.profilerNvtx = value, opts -> opts.profilerNvtx))
            .add(toolOption(ProfilerTool.SIGNPOST, (opts, value) -> opts.profilerSignpost = value, opts -> opts.profilerSignpost))
            .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "profiler_jvm_metrics", boolean.class))
                .setName(TextComponent.translatable("sodium.options.actinium.profiler_jvm_metrics.name"))
                .setTooltip(TextComponent.translatable("sodium.options.actinium.profiler_jvm_metrics.tooltip"))
                .setControl(TickBoxControl::new)
                .setBinding((opts, value) -> opts.debug.profilerJvmMetrics = value, opts -> opts.debug.profilerJvmMetrics)
                .setDefaultValue(false)
                .build())
            .build());

        groups.add(OptionGroup.createBuilder()
            .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "render_doc_group"))
            .add(startupOption("render_doc", (opts, value) -> opts.renderDoc = value, opts -> opts.renderDoc))
            .add(startupOption("render_doc_vulkan_layer", (opts, value) -> opts.renderDocVulkanLayer = value,
                opts -> opts.renderDocVulkanLayer))
            .add(libraryOption("render_doc_path", () -> sodiumOpts.debug.renderDocPath, value -> sodiumOpts.debug.renderDocPath = value))
            .add(OptionImpl.createBuilder(Void.class, sodiumOpts)
                .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "render_doc_capture", Void.class))
                .setName(TextComponent.translatable("sodium.options.actinium.render_doc_capture.name"))
                .setTooltip(statusText(DebugEntrypoint.capture().status()))
                .setControl(option -> new ExternalButtonControl(option, screen -> DebugEntrypoint.capture().request(),
                    TextComponent.translatable("sodium.options.actinium.render_doc_capture.button")))
                .setBinding((opts, value) -> {}, opts -> null)
                .build())
            .build());

        groups.add(OptionGroup.createBuilder()
                .setId(StandardOptions.Group.ACTINIUM_DEBUG)
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "crash_recording", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.crash_recording.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.crash_recording.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setBinding((opts, value) -> opts.debug.enableCrashRecording = value,
                            opts -> opts.debug.enableCrashRecording)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "auto_enter_recent_world", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.auto_enter_recent_world.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.auto_enter_recent_world.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.LOW)
                        .setBinding((opts, value) -> opts.debug.autoEnterRecentWorld = value, opts -> opts.debug.autoEnterRecentWorld)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "benchmark_warmup_seconds", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.benchmark_warmup_seconds.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.benchmark_warmup_seconds.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 300, 5, ControlValueFormatter.number()))
                        .setImpact(OptionImpact.LOW)
                        .setBinding((opts, value) -> opts.debug.benchmarkWarmupSeconds = value, opts -> opts.debug.benchmarkWarmupSeconds)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(30)
                        .build())
                .add(OptionImpl.createBuilder(int.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "benchmark_duration_seconds", int.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.benchmark_duration_seconds.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.benchmark_duration_seconds.tooltip"))
                        .setControl(option -> new SliderControl(option, 0, 3600, 10, ControlValueFormatter.number()))
                        .setImpact(OptionImpact.LOW)
                        .setBinding((opts, value) -> opts.debug.benchmarkDurationSeconds = value, opts -> opts.debug.benchmarkDurationSeconds)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(0)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_PRODUCTION_DIAGNOSTICS.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.production_diagnostics.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.production_diagnostics.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.LOW)
                        .setBinding((opts, value) -> opts.debug.enableProductionDiagnostics = value, opts -> opts.debug.enableProductionDiagnostics)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "entity_render_diagnostics", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.entity_render_diagnostics.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.entity_render_diagnostics.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.debug.enableEntityRenderDiagnostics = value, opts -> opts.debug.enableEntityRenderDiagnostics)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "render_inventory", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.render_inventory.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.render_inventory.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.debug.enableRenderInventory = value, opts -> opts.debug.enableRenderInventory)
                        .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_GL_DEBUG.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.gl_debug.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.gl_debug.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.debug.enableActiniumGlDebug = value, opts -> opts.debug.enableActiniumGlDebug)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "texture_unit_debug", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.texture_unit_debug.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.texture_unit_debug.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.debug.enableTextureUnitDebug = value,
                            opts -> opts.debug.enableTextureUnitDebug)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(OptionIdentifier.create(ActiniumRuntime.MODID, "portal_render_debug", boolean.class))
                        .setName(TextComponent.translatable("sodium.options.actinium.portal_render_debug.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.portal_render_debug.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.debug.enablePortalRenderDebug = value,
                            opts -> opts.debug.enablePortalRenderDebug)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_LWJGL_DEBUG.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.lwjgl_debug.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.lwjgl_debug.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.debug.enableLwjglDebug = value, opts -> opts.debug.enableLwjglDebug)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_PBR_DEBUG.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.pbr_debug.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.pbr_debug.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.debug.enablePbrDebug = value, opts -> opts.debug.enablePbrDebug)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_CLOUD_CONTROL_DEBUG.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.cloud_control_debug.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.cloud_control_debug.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.debug.enableCloudControlDebug = value, opts -> opts.debug.enableCloudControlDebug)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_PERF_DEBUG.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.perf_debug.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.perf_debug.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> {
                            opts.debug.enableActiniumPerfDebug = value;
                            GLSMPerfDebugHooks.setConfiguredEnabled(
                                ActiniumRuntimeOptions.resolvePerfDebugEnabled(value)
                            );
                        }, opts -> opts.debug.enableActiniumPerfDebug)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_GPU_PERF_DEBUG.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.gpu_perf_debug.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.gpu_perf_debug.tooltip",
                            TextComponent.translatable("sodium.options.actinium.gpu_perf_debug.status."
                                + GpuTimings.status().capability().name().toLowerCase(Locale.ROOT))))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.debug.enableActiniumGpuPerfDebug = value, opts -> opts.debug.enableActiniumGpuPerfDebug)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_FRAME_GL_ERROR_CHECK.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.frame_gl_error_check.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.frame_gl_error_check.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.debug.enableFrameGlErrorCheck = value, opts -> opts.debug.enableFrameGlErrorCheck)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_POST_RENDER_GL_ERROR_CHECK.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.post_render_gl_error_check.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.post_render_gl_error_check.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.debug.enablePostRenderGlErrorCheck = value, opts -> opts.debug.enablePostRenderGlErrorCheck)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_DISABLE_ERROR_CHECKS.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.disable_error_checks.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.disable_error_checks.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.debug.disableErrorChecks = value, opts -> opts.debug.disableErrorChecks)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_REDIRECTOR_DEBUG.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.redirector_debug.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.redirector_debug.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.MEDIUM)
                        .setBinding((opts, value) -> opts.debug.enableRedirectorDebug = value, opts -> opts.debug.enableRedirectorDebug)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_REDIRECTOR_LOG_SPAM.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.redirector_log_spam.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.redirector_log_spam.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.debug.enableRedirectorLogSpam = value, opts -> opts.debug.enableRedirectorLogSpam)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(false)
                        .build())
                .add(OptionImpl.createBuilder(boolean.class, sodiumOpts)
                        .setId(StandardOptions.Option.ACTINIUM_REDIRECTOR_CLASS_DUMP.cast())
                        .setName(TextComponent.translatable("sodium.options.actinium.redirector_class_dump.name"))
                        .setTooltip(TextComponent.translatable("sodium.options.actinium.redirector_class_dump.tooltip"))
                        .setControl(TickBoxControl::new)
                        .setImpact(OptionImpact.HIGH)
                        .setBinding((opts, value) -> opts.debug.enableRedirectorClassDump = value, opts -> opts.debug.enableRedirectorClassDump)
                        .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
                        .setDefaultValue(false)
                        .build())
                .build());

        return new OptionPage(StandardOptions.Pages.DEBUG, TextComponent.translatable("sodium.options.pages.debug"), ImmutableList.copyOf(groups));
    }

    private static OptionImpl<SodiumGameOptions, Integer> numberOption(String id, int min, int max, int step, int initial,
            BiConsumer<SodiumGameOptions.DebugSettings, Integer> setter, ToIntFunction<SodiumGameOptions.DebugSettings> getter) {
        return OptionImpl.createBuilder(int.class, sodiumOpts)
            .setId(OptionIdentifier.create(ActiniumRuntime.MODID, id, int.class))
            .setName(TextComponent.translatable("sodium.options.actinium." + id + ".name"))
            .setTooltip(TextComponent.translatable("sodium.options.actinium." + id + ".name"))
            .setControl(option -> new SliderControl(option, min, max, step, ControlValueFormatter.number()))
            .setBinding((opts, value) -> setter.accept(opts.debug, value), opts -> getter.applyAsInt(opts.debug))
            .setDefaultValue(initial)
            .build();
    }

    private static TextComponent statusText(ToolStatus status) {
        return TextComponent.translatable("sodium.options.actinium.tool_status",
            TextComponent.translatable("sodium.options.actinium.profiler_status."
                + status.state().name().toLowerCase(Locale.ROOT)), status.detail());
    }

    private static OptionImpl<SodiumGameOptions, Void> libraryOption(String id, Supplier<String> value, Consumer<String> save) {
        String key = "sodium.options.actinium." + id + ".name";
        return OptionImpl.createBuilder(Void.class, sodiumOpts)
            .setId(OptionIdentifier.create(ActiniumRuntime.MODID, id, Void.class))
            .setName(TextComponent.translatable(key))
            .setTooltip(TextComponent.translatable("sodium.options.actinium.library_path.tooltip"))
            .setControl(option -> new ExternalButtonControl(option, screen -> Minecraft.getMinecraft().displayGuiScreen(
                new DiagnosticLibraryScreen(screen, key, value.get(), save)),
                TextComponent.translatable("sodium.options.actinium.library_path.button")))
            .setBinding((opts, ignored) -> {}, opts -> null)
            .build();
    }

    private static OptionImpl<SodiumGameOptions, Boolean> startupOption(String id,
            BiConsumer<SodiumGameOptions.DebugSettings, Boolean> setter, Predicate<SodiumGameOptions.DebugSettings> getter) {
        return OptionImpl.createBuilder(boolean.class, sodiumOpts)
            .setId(OptionIdentifier.create(ActiniumRuntime.MODID, id, boolean.class))
            .setName(TextComponent.translatable("sodium.options.actinium." + id + ".name"))
            .setTooltip(TextComponent.translatable("sodium.options.actinium." + id + ".tooltip"))
            .setControl(TickBoxControl::new)
            .setBinding((opts, value) -> setter.accept(opts.debug, value), opts -> getter.test(opts.debug))
            .setFlags(OptionFlag.REQUIRES_GAME_RESTART)
            .setDefaultValue(false).build();
    }

    private static OptionImpl<SodiumGameOptions, Boolean> toggleOption(String id,
            BiConsumer<SodiumGameOptions.DebugSettings, Boolean> setter, Predicate<SodiumGameOptions.DebugSettings> getter) {
        return OptionImpl.createBuilder(boolean.class, sodiumOpts)
            .setId(OptionIdentifier.create(ActiniumRuntime.MODID, id, boolean.class))
            .setName(TextComponent.translatable("sodium.options.actinium." + id + ".name"))
            .setTooltip(TextComponent.translatable("sodium.options.actinium." + id + ".tooltip"))
            .setControl(TickBoxControl::new)
            .setBinding((opts, value) -> setter.accept(opts.debug, value), opts -> getter.test(opts.debug))
            .setDefaultValue(false)
            .build();
    }

    private static OptionImpl<SodiumGameOptions, Boolean> toolOption(ProfilerTool tool,
            BiConsumer<SodiumGameOptions.DebugSettings, Boolean> setter,
            Predicate<SodiumGameOptions.DebugSettings> getter) {
        String id = "profiler_" + tool.name().toLowerCase(Locale.ROOT);
        ToolStatus status = DebugEntrypoint.profilerTools().status().get(tool);
        return OptionImpl.createBuilder(boolean.class, sodiumOpts)
            .setId(OptionIdentifier.create(ActiniumRuntime.MODID, id, boolean.class))
            .setName(TextComponent.translatable("sodium.options.actinium." + id + ".name"))
            .setTooltip(TextComponent.translatable("sodium.options.actinium." + id + ".tooltip",
                TextComponent.translatable("sodium.options.actinium.profiler_status."
                    + status.state().name().toLowerCase(Locale.ROOT)), status.detail()))
            .setControl(TickBoxControl::new)
            .setBinding((opts, value) -> setter.accept(opts.debug, value), opts -> getter.test(opts.debug))
            .setDefaultValue(false)
            .build();
    }
}
