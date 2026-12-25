package com.dhj.actinium.render.world;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import org.lwjgl.input.Keyboard;

import java.nio.file.Path;

/** Registers the world comparison shortcut and reports export results in chat. */
public final class ComparisonKey {
    private static final KeyBinding KEY = new KeyBinding(
        "key.actinium.world_comparison", Keyboard.KEY_NONE, "key.categories.misc");

    private ComparisonKey() {}

    public static void register() {
        ClientRegistry.registerKeyBinding(KEY);
    }

    public static void handleInput() {
        boolean pressed = false;
        while (KEY.isPressed()) {
            pressed = true;
        }
        if (!pressed) return;

        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.world != null && minecraft.player != null && minecraft.getRenderViewEntity() != null
            && minecraft.currentScreen == null && minecraft.inGameHasFocus && !minecraft.skipRenderWorld) {
            if (minecraft.gameSettings.anaglyph) {
                failed("Disable anaglyph mode before exporting a comparison");
            } else {
                WorldComparison.request();
            }
        }
    }

    static void saved(Path directory) {
        report("actinium.world_comparison.saved", directory.toAbsolutePath().toString());
    }

    static void failed(String reason) {
        report("actinium.world_comparison.failed", reason);
    }

    private static void report(String translationKey, String detail) {
        Minecraft minecraft = Minecraft.getMinecraft();
        minecraft.addScheduledTask(() -> minecraft.ingameGUI.getChatGUI()
            .printChatMessage(new TextComponentTranslation(translationKey, detail)));
    }
}
