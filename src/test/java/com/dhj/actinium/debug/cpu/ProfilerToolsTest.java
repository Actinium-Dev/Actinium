package com.dhj.actinium.debug.cpu;

import com.gtnewhorizons.angelica.debugger.tools.ProfilerTool;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerTools;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerToolsImpl;
import com.gtnewhorizons.angelica.debugger.tools.ToolStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.morphismmc.jgdt.profiler.Profiler;
import net.morphismmc.jgdt.profiler.ProfilerBackend;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProfilerToolsTest {
    @Test
    void selectionInitializesOnlyRequestedToolsAndReusesProvidersAcrossToggles() {
        List<ProfilerTool> created = new ArrayList<>();
        Backend backend = new Backend();
        try (ProfilerTools tools = new ProfilerToolsImpl(tool -> {
            created.add(tool);
            return backend;
        })) {
            tools.configure(Set.of(), false);
            assertTrue(created.isEmpty());
            tools.configure(Set.of(ProfilerTool.TRACY), false);
            try (var outer = Profiler.zone("world")) {
                tools.configure(Set.of(), false);
                assertFalse(Profiler.getActiveBackends().contains(backend));
            }
            assertEquals(1, backend.closed);
            tools.configure(Set.of(ProfilerTool.TRACY), false);
            tools.configure(Set.of(ProfilerTool.TRACY), false);
            assertEquals(List.of(ProfilerTool.TRACY), created);
            assertEquals(ToolStatus.State.ACTIVE, tools.status().get(ProfilerTool.TRACY).state());
            assertEquals(ToolStatus.State.DISABLED, tools.status().get(ProfilerTool.JFR).state());
        }
        assertFalse(Profiler.getActiveBackends().contains(backend));
    }

    @Test
    void unavailableAndFailedToolsReportTheirCauseWithoutRetryingEveryFrame() {
        List<ProfilerTool> attempts = new ArrayList<>();
        Backend unavailable = new Backend();
        unavailable.available = false;
        try (ProfilerTools tools = new ProfilerToolsImpl(tool -> {
            attempts.add(tool);
            if (tool == ProfilerTool.JFR) throw new UnsatisfiedLinkError("missing test runtime");
            return unavailable;
        })) {
            Set<ProfilerTool> selection = Set.of(ProfilerTool.JFR, ProfilerTool.TRACY);
            tools.configure(selection, false);
            tools.configure(selection, false);
            assertEquals(2, attempts.size());
            assertEquals(ToolStatus.State.FAILED, tools.status().get(ProfilerTool.JFR).state());
            assertTrue(tools.status().get(ProfilerTool.JFR).detail().contains("missing test runtime"));
            assertEquals(ToolStatus.State.UNAVAILABLE, tools.status().get(ProfilerTool.TRACY).state());
            assertFalse(Profiler.getActiveBackends().contains(unavailable));
        }
    }

    private static final class Backend implements ProfilerBackend {
        private boolean available = true;
        private int closed;
        @Override public String getName() { return "tools-test"; }
        @Override public boolean isAvailable() { return available; }
        @Override public Object pushZone(String name, int color) { return new Object(); }
        @Override public void popZone(Object token) { closed++; }
        @Override public void mark(String name, int color) {}
        @Override public void frameMark() {}
        @Override public void plot(String name, double value) {}
        @Override public void plot(String name, long value) {}
        @Override public void setThreadName(String name) {}
    }
}
