package com.dhj.actinium.debug;

import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import java.util.List;

/** Connects the main mod's optional diagnostics interface to its debugger implementation. */
public final class DebuggerExtensionProvider implements DebugExtension {
    @Override
    public void initialize() { DebuggerExtensionImpl.initialize(); }

    @Override
    public void registerStartupActions() { DebuggerExtensionImpl.registerStartupActions(); }

    @Override
    public void registerKeyBindings() { DebuggerExtensionImpl.registerKeyBindings(); }

    @Override
    public void addPages(List<OptionPage> pages) { DebuggerExtensionImpl.addPages(pages); }

    @Override
    public void beginFrame() { DebuggerExtensionImpl.beginFrame(); }

    @Override
    public void endFrame(boolean successful) { DebuggerExtensionImpl.endFrame(successful); }

    @Override
    public void shutdown() { DebuggerExtensionImpl.shutdown(); }
}
