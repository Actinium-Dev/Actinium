package net.coderbot.iris.gui.element.widget;

import net.coderbot.iris.shaderpack.option.RealtimeSettings;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/** Keeps the last committed value separate from the uniform used for drag previews. */
final class ShaderOptionEdit {
    private final RealtimeSettings settings;
    private final String name;
    private final String original;
    private final boolean canPreview;
    private String current;

    ShaderOptionEdit(RealtimeSettings settings, String name, String original) {
        this.settings = settings;
        this.name = name;
        this.original = original;
        this.current = original;
        // A custom profile may supply a value the slider cannot restore through set().
        this.canPreview = settings.canApplyLive(name, original);
    }

    boolean canPreview() {
        return canPreview;
    }

    void preview(String value) {
        if (canPreview) {
            settings.setPreviewing(true);
            setLive(settings.canApplyLive(name, value) ? value : original);
        }
    }

    void cancel() {
        if (canPreview) settings.setPreviewing(false);
        setLive(original);
    }

    private void setLive(String value) {
        if (current.equals(value)) {
            return;
        }
        if (!settings.set(name, value)) {
            throw new IllegalArgumentException("Invalid realtime shader option " + name + "=" + value);
        }
        current = value;
    }

    void commit(String value, Map<String, String> queue, Runnable save, @Nullable Runnable reload) {
        if (canPreview) settings.setPreviewing(false);
        if (!settings.isRealtime(name)) {
            queue.put(name, value);
            return;
        }

        // A profile or an imported configuration may already have queued this option.
        queue.remove(name);
        if (original.equals(value)) {
            cancel();
            return;
        }
        if (settings.canApplyLive(name, value)) {
            setLive(value);
            save.run();
            return;
        }

        cancel();
        if (reload == null) {
            queue.put(name, value);
            return;
        }

        // Iris consumes the entire queue synchronously during reload.
        Map<String, String> pending = Map.copyOf(queue);
        queue.clear();
        queue.put(name, value);
        try {
            reload.run();
        } finally {
            queue.putAll(pending);
        }
    }
}
