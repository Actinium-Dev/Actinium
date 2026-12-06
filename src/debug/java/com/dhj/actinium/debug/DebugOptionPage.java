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
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;

/** Builds the diagnostic controls shipped in DEBUG artifacts. */
public final class DebugOptionPage {
    private static final SodiumGameOptions sodiumOpts = ActiniumRuntime.options();

    private DebugOptionPage() {}

    public static OptionPage create() {
        List<OptionGroup> groups = new ObjectArrayList<>();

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

}
