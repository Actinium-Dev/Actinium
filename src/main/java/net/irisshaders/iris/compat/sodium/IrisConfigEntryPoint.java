package net.irisshaders.iris.compat.sodium;

import net.coderbot.iris.Iris;
import net.coderbot.iris.config.IrisConfig;
import net.coderbot.iris.gui.option.DisplayColorSpace;
import net.coderbot.iris.gui.option.IrisVideoSettings;
import net.coderbot.iris.gui.screen.PrecompileScreen;
import net.coderbot.iris.gui.screen.ShaderPackScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import dhj.embeddedt.embeddium.api.options.OptionIdentifier;
import dhj.embeddedt.embeddium.api.options.control.ControlValueFormatter;
import dhj.embeddedt.embeddium.api.options.control.CyclingControl;
import dhj.embeddedt.embeddium.api.options.control.ExternalButtonControl;
import dhj.embeddedt.embeddium.api.options.control.SliderControl;
import dhj.embeddedt.embeddium.api.options.control.TickBoxControl;
import dhj.embeddedt.embeddium.api.options.structure.ExternalPage;
import dhj.embeddedt.embeddium.api.options.structure.OptionFlag;
import dhj.embeddedt.embeddium.api.options.structure.OptionGroup;
import dhj.embeddedt.embeddium.api.options.structure.OptionImpl;
import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import dhj.embeddedt.embeddium.api.options.structure.OptionStorage;
import dhj.embeddedt.embeddium.impl.gui.framework.TextComponent;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Exposes Iris settings and shader pack selection through Embeddium. */
public final class IrisConfigEntryPoint {
    private static final Logger LOGGER = LogManager.getLogger("Actinium-Iris-Config");
    private static final String MOD_ID = "iris";
    private static final int SHADOW_DISTANCE_MIN = 0;
    private static final int SHADOW_DISTANCE_MAX = 256;
    private static final int SHADOW_DISTANCE_DEFAULT = 32;

    private final Consumer<Integer> shadowSaver;
    private final Supplier<Integer> shadowLoader;
    private final Consumer<Boolean> shaderCacheSaver;
    private final Supplier<Boolean> shaderCacheLoader;
    private final Consumer<GuiScreen> shaderPackOpener;

    /** Creates the production entrypoint backed by Iris' legacy settings and screen. */
    public IrisConfigEntryPoint() {
        this(value -> IrisVideoSettings.shadowDistance = value, () -> IrisVideoSettings.shadowDistance,
                IrisConfigEntryPoint::setSaveCompiledShaders,
                () -> Iris.getIrisConfig().shouldSaveCompiledShaders(),
                parent -> Minecraft.getMinecraft().displayGuiScreen(new ShaderPackScreen(parent)));
    }

    /** Allows direct logic tests to supply persistence and screen boundaries without client bootstrapping. */
    public IrisConfigEntryPoint(Consumer<Integer> shadowSaver, Supplier<Integer> shadowLoader,
                                Consumer<GuiScreen> shaderPackOpener) {
        this(shadowSaver, shadowLoader, value -> { }, () -> false, shaderPackOpener);
    }

    /** Variant that also wires the compiled shader cache toggle. */
    public IrisConfigEntryPoint(Consumer<Integer> shadowSaver, Supplier<Integer> shadowLoader,
                                Consumer<Boolean> shaderCacheSaver, Supplier<Boolean> shaderCacheLoader,
                                Consumer<GuiScreen> shaderPackOpener) {
        this.shadowSaver = Objects.requireNonNull(shadowSaver, "Iris shadow saver must not be null");
        this.shadowLoader = Objects.requireNonNull(shadowLoader, "Iris shadow loader must not be null");
        this.shaderCacheSaver = Objects.requireNonNull(shaderCacheSaver, "Iris shader cache saver must not be null");
        this.shaderCacheLoader = Objects.requireNonNull(shaderCacheLoader, "Iris shader cache loader must not be null");
        this.shaderPackOpener = Objects.requireNonNull(shaderPackOpener, "Iris shader pack opener must not be null");
    }

    public List<OptionPage> createPages() {
        IrisStorage shadowStorage = new IrisStorage();
        var colorSpace = OptionImpl.createBuilder(DisplayColorSpace.class, shadowStorage)
                .setId(OptionIdentifier.create(MOD_ID, "color_space", DisplayColorSpace.class))
                .setName(TextComponent.translatable("options.iris.colorSpace"))
                .setTooltip(TextComponent.translatable("options.iris.colorSpace.sodium_tooltip"))
                .setControl(option -> new CyclingControl<>(option, DisplayColorSpace::values,
                        space -> TextComponent.literal(space.displayName())))
                .setBinding((ignored, value) -> IrisVideoSettings.colorSpace = value, ignored -> IrisVideoSettings.colorSpace)
                .setDefaultValue(DisplayColorSpace.SRGB)
                .setEnabledPredicate(() -> Iris.enabled)
                .build();
        var outputGroup = OptionGroup.createBuilder()
                .setId(OptionIdentifier.create(MOD_ID, "output"))
                .setName(TextComponent.translatable("options.iris.output"))
                .add(colorSpace)
                .build();

        OptionImpl<Object, Integer> shadow = OptionImpl.createBuilder(int.class, shadowStorage)
                .setId(OptionIdentifier.create(MOD_ID, "shadow_distance", int.class))
                .setName(TextComponent.translatable("options.iris.shadowDistance"))
                .setTooltip(TextComponent.translatable(IrisVideoSettings.isShadowDistanceSliderEnabled()
                        ? "options.iris.shadowDistance.enabled"
                        : "options.iris.shadowDistance.disabled"))
                .setControl(option -> new SliderControl(option,
                        SHADOW_DISTANCE_MIN, SHADOW_DISTANCE_MAX, 1, ControlValueFormatter.number()))
                .setBinding((ignored, value) -> this.shadowSaver.accept(value), ignored -> this.shadowLoader.get())
                .setFlags(OptionFlag.REQUIRES_RENDERER_UPDATE)
                .setDefaultValue(SHADOW_DISTANCE_DEFAULT)
                .setEnabledPredicate(() -> Iris.enabled)
                .build();

        OptionImpl<Object, Integer> angle = OptionImpl.createBuilder(int.class, shadowStorage)
                .setId(OptionIdentifier.create(MOD_ID, "shadow_graph_angle", int.class))
                .setName(TextComponent.translatable("options.iris.shadowGraphAngle"))
                .setTooltip(TextComponent.translatable("options.iris.shadowGraphAngle.tooltip"))
                .setControl(option -> new SliderControl(option, 0, 100, 1, value -> value == 0
                        ? TextComponent.translatable("options.iris.shadowGraphAngle.everyFrame")
                        : TextComponent.literal(String.format(Locale.ROOT, "0.%03d°", value))))
                .setBinding((ignored, value) -> IrisVideoSettings.shadowGraphAngleMilliDegrees = value,
                        ignored -> IrisVideoSettings.shadowGraphAngleMilliDegrees)
                .setDefaultValue(IrisVideoSettings.DEFAULT_SHADOW_GRAPH_ANGLE_MILLI_DEGREES)
                .setEnabledPredicate(IrisVideoSettings::isShadowGraphTuningEnabled)
                .build();

        OptionImpl<Object, Integer> horizon = OptionImpl.createBuilder(int.class, shadowStorage)
                .setId(OptionIdentifier.create(MOD_ID, "shadow_graph_horizon", int.class))
                .setName(TextComponent.translatable("options.iris.shadowGraphHorizon"))
                .setTooltip(TextComponent.translatable("options.iris.shadowGraphHorizon.tooltip"))
                .setControl(option -> new SliderControl(option, 0, 100, 1, value -> value == 100
                        ? TextComponent.translatable("options.off")
                        : TextComponent.literal(value + "%")))
                .setBinding((ignored, value) -> IrisVideoSettings.shadowGraphHorizonPercent = value,
                        ignored -> IrisVideoSettings.shadowGraphHorizonPercent)
                .setDefaultValue(IrisVideoSettings.DEFAULT_SHADOW_GRAPH_HORIZON_PERCENT)
                .setEnabledPredicate(() -> angle.isAvailable() && angle.getValue() != 0)
                .build();

        OptionGroup group = OptionGroup.createBuilder()
                .setId(OptionIdentifier.create(MOD_ID, "shadow"))
                .setName(TextComponent.translatable("options.actinium.group.shadow"))
                .add(shadow)
                .add(angle)
                .add(horizon)
                .build();

        OptionImpl<Object, Boolean> saveCompiled = OptionImpl.createBuilder(boolean.class, new IrisStorage())
                .setId(OptionIdentifier.create(MOD_ID, "save_compiled_shaders", boolean.class))
                .setName(TextComponent.translatable("options.iris.saveCompiledShaders"))
                .setTooltip(TextComponent.translatable("options.iris.saveCompiledShaders.tooltip"))
                .setControl(TickBoxControl::new)
                .setBinding((ignored, value) -> this.shaderCacheSaver.accept(value), ignored -> this.shaderCacheLoader.get())
                .setDefaultValue(false)
                .setEnabledPredicate(() -> Iris.enabled)
                .build();

        OptionImpl<Object, Void> precompile = OptionImpl.createBuilder(Void.class, new IrisStorage())
                .setId(OptionIdentifier.create(MOD_ID, "precompile_shaders", Void.class))
                .setName(TextComponent.translatable("options.actinium.precompile.name"))
                .setTooltip(TextComponent.translatable("options.actinium.precompile.tooltip"))
                .setControl(option -> new ExternalButtonControl(option,
                        parent -> Minecraft.getMinecraft().displayGuiScreen(new PrecompileScreen(parent)),
                        TextComponent.translatable("options.actinium.precompile.button")))
                .setBinding((ignored, value) -> { }, ignored -> null)
                .setEnabledPredicate(() -> Iris.enabled)
                .build();

        OptionGroup cacheGroup = OptionGroup.createBuilder()
                .setId(OptionIdentifier.create(MOD_ID, "shader_cache"))
                .setName(TextComponent.translatable("options.actinium.group.shader_cache"))
                .add(saveCompiled)
                .add(precompile)
                .build();

        OptionPage page = new OptionPage(
                OptionIdentifier.create(MOD_ID, "video_settings"),
                TextComponent.translatable("options.iris.title"),
                List.of(group, outputGroup, cacheGroup));

        ExternalPage shaderPacks = new ExternalPage(
                OptionIdentifier.create(MOD_ID, "shader_pack_selection"),
                TextComponent.translatable("options.iris.shaderPackSelection"),
                this::openShaderPackScreen);

        return List.of(page, shaderPacks);
    }

    private void openShaderPackScreen(GuiScreen parent) {
        this.shaderPackOpener.accept(parent);
    }

    private static void saveIrisConfig() {
        try {
            Iris.getIrisConfig().save();
        } catch (IOException exception) {
            LOGGER.error("Failed to save Iris configuration after applying options", exception);
        }
    }

    private static void setSaveCompiledShaders(boolean save) {
        applySaveCompiledShaders(save, Iris.getIrisConfig());
    }

    /** Saves the cache preference. Disabling clears every cached program through IrisConfig. */
    static void applySaveCompiledShaders(boolean save, IrisConfig config) {
        try {
            config.setSaveCompiledShaders(save);
        } catch (IOException exception) {
            LOGGER.error("Failed to save the compiled shader cache setting", exception);
        }
    }

    private static final class IrisStorage implements OptionStorage<Object> {
        @Override
        public Object getData() {
            return this;
        }

        @Override
        public void save() {
            saveIrisConfig();
        }
    }
}
