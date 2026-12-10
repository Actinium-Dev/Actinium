package com.dhj.actinium.debug;

import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import java.util.List;

/** Exposes optional diagnostics supplied by the Actinium debugger add-on. */
public interface DebugExtension {
    /** Installs diagnostic collectors after the main client initializes. */
    void initialize();

    /** Registers debugger startup actions after the client enters the main menu. */
    void registerStartupActions();

    /** Registers diagnostic hotkeys with the client input system. */
    void registerKeyBindings();

    /** Adds the debugger settings page to the Actinium options screen. */
    void addPages(List<OptionPage> pages);

    /** Starts frame-scoped diagnostic collection before rendering begins. */
    void beginFrame();

    /** Completes frame-scoped collection, including unsuccessful frames. */
    void endFrame(boolean successful);

    /** Releases active diagnostic sessions during client shutdown. */
    void shutdown();
}
