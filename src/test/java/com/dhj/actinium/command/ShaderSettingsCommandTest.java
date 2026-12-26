package com.dhj.actinium.command;

import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.option.BooleanOption;
import net.coderbot.iris.shaderpack.option.OptionLocation;
import net.coderbot.iris.shaderpack.option.OptionSet;
import net.coderbot.iris.shaderpack.option.OptionType;
import net.coderbot.iris.shaderpack.option.StringOption;
import net.minecraft.command.CommandException;
import net.minecraft.command.WrongUsageException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderSettingsCommandTest {
    private final ShaderSettingsCommand command = new ShaderSettingsCommand();

    @Test
    void completesOnlyTheCurrentArgumentAndRequiresTheSlash() {
        assertFalse(command.allowUsageWithoutPrefix(null, "actinium shaders reload"));
        assertEquals(List.of("shaders"), complete("sha"));
        assertEquals(List.of("set", "screenshots"), complete("shaders", "s"));
        assertEquals(List.of("off"), complete("shaders", "screenshots", "of"));
        assertEquals(List.of("watch"), complete("shaders", "uniform", "wa"));
        assertEquals(List.of("off"), complete("shaders", "uniform", "watch", "of"));
        assertTrue(complete("shaders", "reload", "").isEmpty());
        assertTrue(complete("other", "s").isEmpty());
    }

    @Test
    void completesTheRestOfAPackNameAfterSpaces() {
        var packs = List.of("My Fancy Pack.zip", "Other Fancy Pack.zip", "My Pack.zip");
        assertEquals(List.of("Fancy Pack.zip"),
                ShaderSettingsCommand.completePacks(new String[]{"shaders", "pack", "My", "f"}, packs));
        assertEquals(List.of("Fancy Pack.zip", "Pack.zip"),
                ShaderSettingsCommand.completePacks(new String[]{"shaders", "pack", "My", ""}, packs));
        assertTrue(ShaderSettingsCommand.completePacks(new String[]{"shaders", "pack", "Missing", ""}, packs).isEmpty());
    }

    @Test
    void checksSyntaxBeforeAccessingThePack() {
        assertThrows(WrongUsageException.class, () -> execute("shaders", "error", "extra"));
        assertThrows(WrongUsageException.class, () -> execute("shaders", "uniform"));
        assertThrows(WrongUsageException.class, () -> execute("shaders", "uniform", "watch"));
        assertThrows(WrongUsageException.class, () -> execute("shaders", "debug", "yes"));
        assertThrows(WrongUsageException.class, () -> execute("shaders", "set", "QUALITY"));
        assertThrows(WrongUsageException.class, () -> execute("shaders", "reset", "QUALITY", "extra"));
        CommandException error = assertThrows(CommandException.class, () -> execute("shaders", "get", "QUALITY"));
        assertEquals("iris.command.noPack", error.getMessage());
    }

    @Test
    void usesThePacksChoicesForValidationAndCompletion() {
        var options = OptionSet.builder();
        var location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/options.glsl"), 0);
        options.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        options.addStringOption(location, StringOption.create(OptionType.DEFINE, "QUALITY", "[1 2 4]", "2"));
        var pack = options.build();
        assertEquals(List.of("true", "false"), ShaderSettingsCommand.allowedValues(pack, "BLOOM"));
        assertEquals(List.of("1", "2", "4"), ShaderSettingsCommand.allowedValues(pack, "QUALITY"));
        assertTrue(ShaderSettingsCommand.allowedValues(pack, "UNKNOWN").isEmpty());
    }

    private List<String> complete(String... args) {
        return command.getTabCompletions(null, null, args, null);
    }

    private void execute(String... args) throws CommandException {
        command.execute(null, null, args);
    }
}
