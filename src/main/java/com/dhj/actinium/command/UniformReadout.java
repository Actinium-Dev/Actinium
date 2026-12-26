package com.dhj.actinium.command;

import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.text.TextComponentTranslation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Watches names across shader reloads without retaining the old pipeline. */
public final class UniformReadout {
    private static List<String> watched = List.of();
    private static Map<String, String> lastValues = Map.of();

    private UniformReadout() {}

    @Nullable
    static CustomUniforms current() {
        var manager = Iris.getPipelineManagerNullable();
        return manager != null && manager.getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline
                ? pipeline.getCustomUniforms() : null;
    }

    static void watch(List<String> names) {
        watched = List.copyOf(names);
        lastValues = Map.of();
    }

    static void report(ICommandSender sender, String name, @Nullable String value) {
        var message = value == null ? new TextComponentTranslation("iris.command.unknownUniform", name)
                : new TextComponentTranslation("iris.command.value", name, value);
        Iris.logger.info("Uniform: {}", message.getUnformattedText());
        sender.sendMessage(message);
    }

    @Nullable
    static Map<String, String> read(ICommandSender sender, CustomUniforms uniforms, List<String> names) {
        try {
            return uniforms.readValues(names);
        } catch (RuntimeException e) {
            Iris.logger.error("Failed to evaluate shader uniforms " + names, e);
            sender.sendMessage(new TextComponentTranslation("iris.command.uniformFailed", String.join(", ", names)));
            return null;
        }
    }

    public static void onClientTick(Minecraft client) {
        if (watched.isEmpty() || client.player == null) return;
        var uniforms = current();
        if (uniforms == null) return;
        var values = read(client.player, uniforms, watched);
        if (values == null) {
            watch(List.of());
            client.player.sendMessage(new TextComponentTranslation("iris.command.watchOff"));
            return;
        }
        values.forEach((name, value) -> {
            if (!lastValues.containsKey(name) || !Objects.equals(value, lastValues.get(name))) {
                report(client.player, name, value);
            }
        });
        lastValues = values;
    }
}
