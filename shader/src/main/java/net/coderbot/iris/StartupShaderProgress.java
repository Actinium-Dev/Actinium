package net.coderbot.iris;

import net.minecraftforge.fml.common.ProgressManager;
import net.minecraftforge.fml.common.ProgressManager.ProgressBar;

/** Only the client thread compiling the selected pack may advance Forge's splash bars. */
public final class StartupShaderProgress implements AutoCloseable {
    private static final ThreadLocal<StartupShaderProgress> ACTIVE = new ThreadLocal<>();
    private final ProgressBar pack;
    private ProgressBar programs;

    StartupShaderProgress(String name) {
        pack = ProgressManager.push("Shader pack", 1);
        pack.step(name.endsWith(".zip") ? name.substring(0, name.length() - 4) : name);
        ACTIVE.set(this);
    }

    public static boolean isOpen() {
        return ACTIVE.get() != null;
    }

    public static void start(int count) {
        final StartupShaderProgress active = ACTIVE.get();
        if (active == null) return;
        active.finishPrograms();
        if (count > 0) active.programs = ProgressManager.push("Compiling shaders", count);
    }

    public static void program(String name) {
        final StartupShaderProgress active = ACTIVE.get();
        if (active == null) return;
        final ProgressBar bar = active.programs;
        if (bar != null && bar.getStep() < bar.getSteps()) bar.step(name);
    }

    private void finishPrograms() {
        if (programs == null) return;
        // Forge rejects unfinished bars, including when compilation failed.
        while (programs.getStep() < programs.getSteps()) programs.step("");
        ProgressManager.pop(programs);
        programs = null;
    }

    @Override
    public void close() {
        ACTIVE.remove();
        try {
            finishPrograms();
        } finally {
            ProgressManager.pop(pack);
        }
    }
}
