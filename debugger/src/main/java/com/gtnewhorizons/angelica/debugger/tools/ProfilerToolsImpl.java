package com.gtnewhorizons.angelica.debugger.tools;

import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import java.util.EnumMap;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import net.morphismmc.jgdt.itt.Itt;
import net.morphismmc.jgdt.itt.IttCounter;
import net.morphismmc.jgdt.itt.IttCounterType;
import net.morphismmc.jgdt.itt.IttProfilerBackend;
import net.morphismmc.jgdt.jfr.JfrProfilerBackend;
import net.morphismmc.jgdt.nvtx.NvtxProfilerBackend;
import net.morphismmc.jgdt.profiler.JvmMetricsMonitor;
import net.morphismmc.jgdt.profiler.Profiler;
import net.morphismmc.jgdt.profiler.ProfilerBackend;
import net.morphismmc.jgdt.signpost.SignpostProfilerBackend;
import net.morphismmc.jgdt.tracy.TracyProfilerBackend;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Owns selected JGDT outputs and the optional JVM monitor without implementing profiler dispatch. */
public final class ProfilerToolsImpl implements ProfilerTools {
    private static final Logger LOGGER = LogManager.getLogger("Actinium profiler tools");
    private final Function<ProfilerTool, ProfilerBackend> factory;
    private final Supplier<String> renderBackend;
    private final Map<ProfilerTool, ProfilerBackend> backends = new EnumMap<>(ProfilerTool.class);
    private final Map<ProfilerTool, ToolStatus> statuses = new EnumMap<>(ProfilerTool.class);
    private final Map<String, IttCounter> counters = new HashMap<>();
    private Set<ProfilerTool> selected = Set.of();
    private JvmMetricsMonitor monitor;
    private boolean closed;

    public ProfilerToolsImpl() {
        this(() -> "unspecified");
    }

    /** Creates outputs with renderer context for initialization failures. */
    public static ProfilerTools create(Supplier<String> renderBackend) {
        return new ProfilerToolsImpl(renderBackend);
    }

    private ProfilerToolsImpl(Supplier<String> renderBackend) {
        this(tool -> switch (tool) {
            case TRACY -> new TracyProfilerBackend();
            case ITT -> new IttProfilerBackend();
            case JFR -> new JfrProfilerBackend();
            case NVTX -> new NvtxProfilerBackend();
            case SIGNPOST -> new SignpostProfilerBackend();
        }, renderBackend);
    }

    public ProfilerToolsImpl(Function<ProfilerTool, ProfilerBackend> factory) {
        this(factory, () -> "unspecified");
    }

    private ProfilerToolsImpl(Function<ProfilerTool, ProfilerBackend> factory, Supplier<String> renderBackend) {
        JgdtBootstrap.initialize();
        this.factory = factory;
        this.renderBackend = renderBackend;
        for (ProfilerTool tool : ProfilerTool.values()) {
            statuses.put(tool, new ToolStatus(ToolStatus.State.DISABLED, ""));
        }
    }

    @Override
    public synchronized void configure(Set<ProfilerTool> requested, boolean jvmMetrics) {
        if (closed) throw new IllegalStateException("Profiler tools have been closed");
        Set<ProfilerTool> next = Set.copyOf(requested);
        for (ProfilerTool tool : ProfilerTool.values()) {
            if (next.contains(tool) == selected.contains(tool)) continue;
            if (next.contains(tool)) {
                activate(tool);
            } else {
                Profiler.unregisterBackend(backends.get(tool));
                statuses.put(tool, new ToolStatus(ToolStatus.State.DISABLED, ""));
                if (tool == ProfilerTool.ITT) closeCounters();
            }
        }
        if (!selected.equals(next)) JgdtBootstrap.outputsChanged();
        selected = next;
        if (jvmMetrics && monitor == null) {
            monitor = new JvmMetricsMonitor();
            monitor.start(250);
        } else if (!jvmMetrics && monitor != null) {
            monitor.close();
            monitor = null;
        }
    }

    private void activate(ProfilerTool tool) {
        try {
            ProfilerBackend backend = backends.computeIfAbsent(tool, factory);
            if (backend.isAvailable()) {
                Profiler.registerBackend(backend);
                statuses.put(tool, new ToolStatus(ToolStatus.State.ACTIVE, ""));
                LOGGER.info("Enabled profiler output {}", tool);
            } else {
                String reason = "JGDT backend unavailable";
                statuses.put(tool, new ToolStatus(ToolStatus.State.UNAVAILABLE, reason));
                LOGGER.warn("{}: {} os={} java={} backend={}", tool, reason,
                    System.getProperty("os.name"), System.getProperty("java.version"), renderBackend.get());
            }
        } catch (RuntimeException | LinkageError failure) {
            statuses.put(tool, new ToolStatus(ToolStatus.State.FAILED, failure.toString()));
            LOGGER.error("Profiler initialization failed: tool={} os={} java={} backend={}", tool,
                System.getProperty("os.name"), System.getProperty("java.version"), renderBackend.get(), failure);
        }
    }

    @Override
    public synchronized Map<ProfilerTool, ToolStatus> status() {
        return Map.copyOf(statuses);
    }

    @Override public synchronized boolean isActive(ProfilerTool tool) {
        return statuses.get(tool).state() == ToolStatus.State.ACTIVE;
    }

    @Override
    public synchronized void metrics(ProfileSnapshot snapshot) {
        if (statuses.get(ProfilerTool.ITT).state() != ToolStatus.State.ACTIVE) return;
        snapshot.counters().forEach((key, value) -> counter(key.name()).setValue(value));
        snapshot.gauges().forEach((key, value) -> counter(key.name()).setValue(value));
    }

    private IttCounter counter(String name) {
        return counters.computeIfAbsent(name, key -> {
            IttCounter counter = Itt.counter(key, "Actinium", IttCounterType.U64);
            if (!counter.isAvailable()) LOGGER.warn("ITT counter unavailable: {}", key);
            return counter;
        });
    }

    private void closeCounters() {
        counters.values().forEach(IttCounter::close);
        counters.clear();
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        configure(Set.of(), false);
        closeCounters();
        backends.clear();
        closed = true;
    }
}
