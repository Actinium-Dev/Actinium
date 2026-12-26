package com.dhj.actinium.command;

import net.coderbot.iris.Iris;
import net.coderbot.iris.config.IrisConfig;
import net.coderbot.iris.gui.ShaderLoadFailure;
import net.coderbot.iris.screenshot.ShaderSettingsScreenshots;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.option.OptionSet;
import net.coderbot.iris.shaderpack.option.Profile;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraftforge.client.IClientCommand;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

public final class ShaderSettingsCommand extends CommandBase implements IClientCommand {
    private static final List<String> ACTIONS = List.of("set", "get", "reset", "profile", "import", "pack",
            "debug", "cache", "screenshots", "reload", "error", "uniform");
    private static final String PREFIX = "/actinium shaders ";

    @Override
    public String getName() {
        return "actinium";
    }

    @Override
    public String getUsage(ICommandSender sender) {
        return PREFIX + "<" + String.join("|", ACTIONS) + ">";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 0;
    }

    @Override
    public boolean allowUsageWithoutPrefix(ICommandSender sender, String message) {
        return false;
    }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        if (args.length < 2 || !"shaders".equalsIgnoreCase(args[0])) {
            throw new WrongUsageException(getUsage(sender));
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        try {
            switch (action) {
                case "get", "set", "reset" -> option(sender, action, args);
                case "profile" -> {
                    if (args.length != 3) throw new WrongUsageException(PREFIX + "profile <name>");
                    var profiles = profiles(requirePack());
                    Profile profile = profiles.get(args[2]);
                    if (profile == null) {
                        if (profiles.isEmpty()) throw new CommandException("iris.command.noProfiles");
                        throw new CommandException("iris.command.unknownProfile", args[2], String.join(", ", profiles.keySet()));
                    }
                    Iris.queueShaderPackOptionsFromProfile(profile);
                    Iris.applySelection(Iris.getCurrentPackName(), true);
                    sender.sendMessage(new TextComponentTranslation("iris.command.profile", args[2]));
                }
                case "import" -> {
                    if (args.length < 3) throw new WrongUsageException(PREFIX + "import <file>");
                    importSettings(sender, buildString(args, 2));
                }
                case "pack" -> {
                    if (args.length < 3) throw new WrongUsageException(PREFIX + "pack <name|off>");
                    selectPack(sender, buildString(args, 2));
                }
                case "debug", "cache", "screenshots" -> toggle(sender, action, args);
                case "error" -> {
                    if (args.length != 2) throw new WrongUsageException(PREFIX + "error");
                    if (!ShaderLoadFailure.requestScreen()) sender.sendMessage(new TextComponentTranslation("iris.command.noError"));
                }
                case "uniform" -> uniform(sender, args);
                case "reload" -> {
                    if (args.length != 2) throw new WrongUsageException(PREFIX + "reload");
                    reload();
                    sender.sendMessage(new TextComponentTranslation("iris.command.reloaded"));
                }
                default -> throw new WrongUsageException(getUsage(sender));
            }
        } catch (IOException e) {
            Iris.logger.error("Failed to execute shader command " + action, e);
            throw new CommandException("options.iris.shaderPackSelection.applyFailed");
        }
    }

    private static void uniform(ICommandSender sender, String[] args) throws CommandException {
        boolean watch = args.length > 2 && "watch".equalsIgnoreCase(args[2]);
        int first = watch ? 3 : 2;
        if (args.length <= first) throw new WrongUsageException(PREFIX + "uniform [watch] <name>... | uniform watch off");
        if (watch && args.length == 4 && "off".equalsIgnoreCase(args[3])) {
            UniformReadout.watch(List.of());
            sender.sendMessage(new TextComponentTranslation("iris.command.watchOff"));
            return;
        }
        var uniforms = UniformReadout.current();
        if (uniforms == null) throw new CommandException("iris.command.noPack");
        var names = Arrays.asList(args).subList(first, args.length);
        if (watch) {
            UniformReadout.watch(names);
            sender.sendMessage(new TextComponentTranslation("iris.command.watching", String.join(", ", names)));
        } else {
            var values = UniformReadout.read(sender, uniforms, names);
            if (values != null) values.forEach((name, value) -> UniformReadout.report(sender, name, value));
        }
    }

    private static ShaderPack requirePack() throws CommandException {
        return Iris.getCurrentPack().orElseThrow(() -> new CommandException("iris.command.noPack"));
    }

    private static void option(ICommandSender sender, String action, String[] args) throws CommandException, IOException {
        if ("reset".equals(action) && args.length == 2) {
            requirePack();
            Iris.resetShaderPackOptionsOnNextReload();
            Iris.applySelection(Iris.getCurrentPackName(), true);
            sender.sendMessage(new TextComponentTranslation("iris.command.reset"));
            return;
        }
        if ("set".equals(action)) {
            if (args.length != 4) throw new WrongUsageException(PREFIX + "set <option> <value>");
        } else if (args.length != 3) {
            throw new WrongUsageException(PREFIX + ("get".equals(action) ? "get <option>" : "reset [option]"));
        }

        var settings = requirePack().getShaderPackOptions();
        OptionSet options = settings.getOptionSet();
        String name = args[2];
        List<String> allowed = allowedValues(options, name);
        if (allowed.isEmpty()) throw new CommandException("iris.command.unknownOption", name);
        if ("get".equals(action)) {
            var values = settings.getOptionValues();
            String current = options.isBooleanOption(name) ? Boolean.toString(values.getBooleanValueOrDefault(name))
                    : values.getStringValueOrDefault(name);
            String pending = Iris.getShaderPackOptionQueue().get(name);
            sender.sendMessage(pending != null && !pending.equals(current)
                    ? new TextComponentTranslation("iris.command.pending", name, current, pending)
                    : new TextComponentTranslation("iris.command.value", name, current));
            return;
        }

        String value;
        if ("reset".equals(action)) {
            value = options.isBooleanOption(name)
                    ? Boolean.toString(options.getBooleanOptions().get(name).getOption().getDefaultValue())
                    : options.getStringOptions().get(name).getOption().getDefaultValue();
        } else {
            value = args[3];
            if (!allowed.contains(value)) {
                throw new CommandException("iris.command.invalidValue", name, value, String.join(", ", allowed));
            }
        }
        boolean live = Iris.setShaderPackOption(name, value);
        if (!live) Iris.applySelection(Iris.getCurrentPackName(), true);
        sender.sendMessage(new TextComponentTranslation(live ? "iris.command.live" : "iris.command.applied", name, value));
    }

    static List<String> allowedValues(OptionSet options, String name) {
        if (options.isBooleanOption(name)) return List.of("true", "false");
        var option = options.getStringOptions().get(name);
        return option == null ? List.of() : option.getOption().getAllowedValues();
    }

    private static Map<String, Profile> profiles(ShaderPack pack) {
        Map<String, Profile> profiles = new LinkedHashMap<>();
        pack.getMenuContainer().getProfiles().forEach(profiles::putIfAbsent);
        pack.getMenuContainer().getProfiles2().forEach(profiles::putIfAbsent);
        return profiles;
    }

    private static void importSettings(ICommandSender sender, String file) throws CommandException, IOException {
        OptionSet options = requirePack().getShaderPackOptions().getOptionSet();
        Path path;
        try {
            path = Minecraft.getMinecraft().gameDir.toPath().resolve(file);
            Iris.queueShaderPackOptionsFromProperties(ShaderSettingsScreenshots.readImport(path, options));
        } catch (InvalidPathException | IOException e) {
            Iris.logger.warn("Failed to import shader settings from " + file, e);
            throw new CommandException("options.iris.shaderPackOptions.failedImport", file);
        }
        Iris.applySelection(Iris.getCurrentPackName(), true);
        sender.sendMessage(new TextComponentTranslation("options.iris.shaderPackOptions.importedSettings", path.getFileName()));
    }

    private static void selectPack(ICommandSender sender, String name) throws CommandException, IOException {
        if ("off".equals(name)) {
            Iris.applySelection(Iris.getIrisConfig().getShaderPackName().orElse(null), false);
            sender.sendMessage(new TextComponentTranslation("iris.shaders.disabled"));
            return;
        }
        var packs = Iris.getShaderpacksDirectoryManager().enumerate();
        if (packs.isEmpty()) throw new CommandException("options.iris.shaders.nonePresent");
        if (!packs.contains(name)) {
            throw new CommandException("iris.command.unknownPack", name, String.join(", ", packs));
        }
        boolean changed = Iris.applySelection(name, true);
        sender.sendMessage(new TextComponentTranslation(changed ? "iris.shaders.toggled" : "iris.command.active", name));
    }

    private static void toggle(ICommandSender sender, String action, String[] args) throws CommandException, IOException {
        if (args.length != 3 || !("on".equalsIgnoreCase(args[2]) || "off".equalsIgnoreCase(args[2]))) {
            throw new WrongUsageException(PREFIX + action + " <on|off>");
        }
        boolean enabled = "on".equalsIgnoreCase(args[2]);
        IrisConfig config = Iris.getIrisConfig();
        switch (action) {
            case "debug" -> {
                config.setDebugOptionsEnabled(enabled);
                reload();
            }
            case "cache" -> {
                config.setSaveCompiledShaders(enabled);
                if (enabled && config.areShadersEnabled()) reload();
            }
            case "screenshots" -> config.setShaderSettingsInScreenshots(enabled);
        }
        sender.sendMessage(new TextComponentTranslation("iris.command." + action,
                new TextComponentTranslation(enabled ? "options.on" : "options.off")));
    }

    private static void reload() throws IOException, CommandException {
        Iris.reload();
        if (Iris.isFallback()) throw new CommandException("options.iris.shaderPackSelection.applyFailed");
    }

    @Override
    public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, @Nullable BlockPos pos) {
        if (args.length == 1) return getListOfStringsMatchingLastWord(args, "shaders");
        if (args.length == 0 || !"shaders".equalsIgnoreCase(args[0])) return List.of();
        if (args.length == 2) return getListOfStringsMatchingLastWord(args, ACTIONS);
        String action = args[1].toLowerCase(Locale.ROOT);
        if ("uniform".equals(action)) {
            var uniforms = UniformReadout.current();
            var names = new TreeSet<String>();
            if (uniforms != null) names.addAll(uniforms.names());
            if (args.length == 3) names.add("watch");
            if (args.length == 4 && "watch".equalsIgnoreCase(args[2])) names.add("off");
            return getListOfStringsMatchingLastWord(args, names);
        }
        if ("pack".equals(action)) {
            try {
                return completePacks(args, Iris.getShaderpacksDirectoryManager().enumerate());
            } catch (IOException e) {
                Iris.logger.warn("Failed to list shader packs for tab completion", e);
                return completePacks(args, List.of());
            }
        }
        if (args.length == 3) {
            switch (action) {
                case "cache", "debug", "screenshots" -> {
                    return getListOfStringsMatchingLastWord(args, "on", "off");
                }
                case "profile" -> {
                    return Iris.getCurrentPack().map(pack -> getListOfStringsMatchingLastWord(args, profiles(pack).keySet()))
                            .orElse(List.of());
                }
                case "set", "get", "reset" -> {
                    var names = new TreeSet<String>();
                    Iris.getCurrentPack().ifPresent(pack -> {
                        var options = pack.getShaderPackOptions().getOptionSet();
                        names.addAll(options.getBooleanOptions().keySet());
                        names.addAll(options.getStringOptions().keySet());
                    });
                    return getListOfStringsMatchingLastWord(args, names);
                }
            }
        }
        if (args.length == 4 && "set".equals(action)) {
            return Iris.getCurrentPack().map(pack -> getListOfStringsMatchingLastWord(args,
                    allowedValues(pack.getShaderPackOptions().getOptionSet(), args[2]))).orElse(List.of());
        }
        return List.of();
    }

    static List<String> completePacks(String[] args, Collection<String> packs) {
        // The client replaces only the word after the last space.
        String typed = buildString(args, 2);
        String prefix = typed.substring(0, typed.length() - args[args.length - 1].length());
        List<String> names = new ArrayList<>();
        if (prefix.isEmpty()) names.add("off");
        for (String pack : packs) {
            if (pack.startsWith(prefix)) names.add(pack.substring(prefix.length()));
        }
        return getListOfStringsMatchingLastWord(args, names);
    }
}
