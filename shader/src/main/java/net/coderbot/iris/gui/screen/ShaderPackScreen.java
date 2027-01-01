package net.coderbot.iris.gui.screen;

import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.coderbot.iris.Iris;
import net.coderbot.iris.config.IrisConfig;
import net.coderbot.iris.gui.GuiUtil;
import net.coderbot.iris.gui.NavigationController;
import net.coderbot.iris.gui.ShaderLoadFailure;
import net.coderbot.iris.gui.element.ShaderPackOptionList;
import net.coderbot.iris.gui.element.ShaderPackSelectionList;
import net.coderbot.iris.gui.element.shaderselection.ShaderPackEntry;
import net.coderbot.iris.gui.element.widget.AbstractElementWidget;
import net.coderbot.iris.gui.element.widget.CommentedElementWidget;
import net.coderbot.iris.gui.element.widget.IrisButton;
import net.coderbot.iris.gui.element.widget.IrisImageButton;
import net.coderbot.iris.gui.element.widget.SliderElementWidget;
import net.coderbot.iris.screenshot.ShaderSettingsScreenshots;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.minecraftforge.client.ime.TextFieldHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.GuiYesNo;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.resources.I18n;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.Sys;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

public class ShaderPackScreen extends GuiScreen implements HudHideable {
    public static final Set<Runnable> TOP_LAYER_RENDER_QUEUE = new ObjectOpenHashSet<>();

    private static final String SELECT_TITLE = I18n.format("pack.iris.select.title");
    private static final String CONFIGURE_TITLE = I18n.format("pack.iris.configure.title");
    private static final int COMMENT_PANEL_WIDTH = 314;

    private final GuiScreen parent;
    private int guiScale;
    private long scrollStart;
    private final String title;

    private final String irisTextComponent;

    private ShaderPackSelectionList shaderPackList;

    private @Nullable ShaderPackOptionList shaderOptionList = null;
    private @Nullable NavigationController navigation = null;
    private GuiButton screenSwitchButton;
    private @Nullable GuiButton screenshotSettingsButton;
    private GuiButton searchButton;
    private @Nullable GuiTextField searchBox;
    private @Nullable SliderElementWidget draggedSlider;

    private String notificationDialog = null;
    private int notificationDialogTimer = 0;

    private @Nullable AbstractElementWidget<?> hoveredElement = null;
    private @Nullable String hoveredElementCommentTitle;
    private ObjectArrayList<String> hoveredElementCommentBody = new ObjectArrayList<>();
    private int hoveredElementCommentTimer = 0;

    private boolean optionMenuOpen = false;

    private String developmentComponent;
    private String updateComponent;

    private boolean guiHidden = false;
    private boolean dirty = false;
    private float guiButtonHoverTimer = 0.0f;

    public ShaderPackScreen(GuiScreen parent) {
        this.title = I18n.format("options.iris.shaderPackSelection.title");

        this.parent = parent;

        // Prime the shader transform executor so reloads from this screen don't pay thread spin-up costs.
        Iris.ShaderTransformExecutor.prepare();

        String irisName = Iris.MODNAME;

        if (Iris.INSTANCE.isDevelopmentEnvironment) {
            this.developmentComponent = "Development Environment";
            irisName = irisName.replace("-development-environment", "");
        }

        this.irisTextComponent = irisName;

        refreshForChangedPack();
    }

    public void startDrag(SliderElementWidget slider) {
        draggedSlider = slider;
        clearHoveredElement();
    }

    private SliderElementWidget takeDraggedSlider() {
        SliderElementWidget slider = draggedSlider;
        draggedSlider = null;
        return slider;
    }

    private void finishDragBeforeRebuild() {
        if (draggedSlider != null) {
            takeDraggedSlider().finishDrag(true);
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float delta) {
        GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
        try {
            if (draggedSlider != null && draggedSlider.isRealtimeDrag() && mc.world != null) {
                draggedSlider.drawDragged(mouseX);
            } else {
                drawMenu(mouseX, mouseY, delta);
            }
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
    }

    private void drawMenu(int mouseX, int mouseY, float delta) {
        if(dirty) {
            dirty = false;
            this.initGui();
        }

        if (draggedSlider == null) {
            handleDroppedFiles();
        }

        if (this.mc.world == null) {
            super.drawDefaultBackground();
        } else if (!this.guiHidden) {
            this.drawGradientRect(0, 0, width, height, 0x4F232323, 0x4F232323);
        }

        if (!this.guiHidden) {
            if (optionMenuOpen && this.shaderOptionList != null) {
                this.shaderOptionList.drawScreen(mouseX, mouseY, delta);
            } else {
                this.shaderPackList.drawScreen(mouseX, mouseY, delta);
            }
        }

        final float previousHoverTimer = this.guiButtonHoverTimer;
        super.drawScreen(mouseX, mouseY, delta);
        if (previousHoverTimer == this.guiButtonHoverTimer) {
            this.guiButtonHoverTimer = 0.0f;
        }

        if (!this.guiHidden) {
            if (searchBox != null) {
                searchBox.drawTextBox();
                if (shaderOptionList.hasNoResults()) {
                    drawCenteredString(I18n.format("options.iris.search.empty"), width / 2, 48, 0xAAAAAA);
                }
            } else {
                drawCenteredString(this.title, width / 2, 8, 0xFFFFFF);
                String subtitle = optionMenuOpen ? CONFIGURE_TITLE : SELECT_TITLE;
                drawCenteredString(notificationDialogTimer > 0 ? notificationDialog : subtitle, width / 2, 21, 0xFFFFFF);
            }

            if (screenshotSettingsButton != null && screenshotSettingsButton.isMouseOver()) {
                String tooltip = I18n.format("options.iris.shaderSettingsInScreenshots.tooltip");
                drawHoveringText(fontRenderer.listFormattedStringToWidth(tooltip, 200), mouseX, mouseY + 44);
            }

            if (this.isDisplayingComment()) {
                final int panelHeight = Math.max(50, 18 + (this.hoveredElementCommentBody.size() * 10));
                int x = mouseX + 5;
                if (x + 314 >= (this.width - 4)) x = this.width - (318);
                int y = mouseY + 8;
                if (y + panelHeight >= (this.height - 4)) y = this.height - (panelHeight + 4);
                GuiUtil.drawPanel(x, y, COMMENT_PANEL_WIDTH, panelHeight);
                this.fontRenderer.drawStringWithShadow(this.hoveredElementCommentTitle == null ? "" : this.hoveredElementCommentTitle, x + 4, y + 4, 0xFFFFFF);
                final var hoveredElementCommentBodySize = this.hoveredElementCommentBody.size();
                final Object[] hoveredElementCommentBodyArray = this.hoveredElementCommentBody.elements();
                for (int i = 0; i < hoveredElementCommentBodySize; i++) {
                    this.fontRenderer.drawStringWithShadow(((String) hoveredElementCommentBodyArray[i]), x + 4, (y + 16) + (i * 10), 0xFFFFFF);
                }
            }
        }

        for (Runnable render : TOP_LAYER_RENDER_QUEUE) {
            render.run();
        }
        TOP_LAYER_RENDER_QUEUE.clear();

        if (this.developmentComponent != null) {
            this.fontRenderer.drawStringWithShadow(developmentComponent, 2, this.height - 10, 0xFFFFFF);
            this.fontRenderer.drawStringWithShadow(irisTextComponent, 2, this.height - 20, 0xFFFFFF);
        } else if (this.updateComponent != null) {
            this.fontRenderer.drawStringWithShadow(updateComponent, 2, this.height - 10, 0xFFFFFF);
            this.fontRenderer.drawStringWithShadow(irisTextComponent, 2, this.height - 20, 0xFFFFFF);
        } else {
            this.fontRenderer.drawStringWithShadow(irisTextComponent, 2, this.height - 10, 0xFFFFFF);
        }
    }

    @Override
    public void initGui() {
        finishDragBeforeRebuild();
        super.initGui();
        guiScale = new ScaledResolution(mc).getScaleFactor();
        scrollStart = Minecraft.getSystemTime();

        BackendManager.RENDER_BACKEND.startFileDrop();

        final int bottomCenter = this.width / 2 - 50;
        final int topCenter = this.width / 2 - 76;
        final boolean inWorld = this.mc.world != null;

        if (shaderPackList == null) {
            shaderPackList = new ShaderPackSelectionList(this, mc, width, height, 32, height - 58, 0, width);
        } else {
            shaderPackList.setDimensions(width, height, 32, height - 58);
            shaderPackList.refresh();
        }
        this.buttonList.clear();
        this.screenshotSettingsButton = null;
        String previousQuery = searchBox == null ? null : searchBox.getText();
        closeSearch();

        if (Iris.getCurrentPack().isPresent() && this.navigation != null) {
            final ShaderPack currentPack = Iris.getCurrentPack().get();

            this.shaderOptionList = new ShaderPackOptionList(this, this.navigation, currentPack, this.mc, this.width, this.height, 32, this.height - 58, 0, this.width);
            this.navigation.setActiveOptionList(this.shaderOptionList);
            if (optionMenuOpen && !guiHidden) {
                int listWidth = shaderOptionList.getListWidth();
                String label = searchButtonLabel();
                int buttonWidth = Math.max(fontRenderer.getStringWidth(label),
                    fontRenderer.getStringWidth(I18n.format("options.iris.clear.button"))) + 12;
                searchButton = new IrisButton((width - listWidth) / 2, 6, buttonWidth, 20,
                    label, button -> toggleSearch());
                if (previousQuery != null) {
                    openSearch(previousQuery);
                }
            }
            this.shaderOptionList.rebuild();
        } else {
            optionMenuOpen = false;
            this.shaderOptionList = null;
        }

        shaderPackList.setRenderBackground(!inWorld);
        if (inWorld && shaderOptionList != null) {
            shaderOptionList.setRenderBackground(false);
        }

        if (!this.guiHidden) {

            this.buttonList.add(new IrisButton(bottomCenter + 104, this.height - 27, 100, 20,
                I18n.format("gui.done"), button -> this.onClose()));

            this.buttonList.add(new IrisButton(bottomCenter, this.height - 27, 100, 20,
                I18n.format("options.iris.apply"), button -> this.applyChanges()));

            this.buttonList.add(new IrisButton(bottomCenter - 104, this.height - 27, 100, 20,
                I18n.format("gui.cancel"), button -> this.dropChangesAndClose()));

            this.buttonList.add(new IrisButton(topCenter - 78, this.height - 51, 152, 20,
                I18n.format("options.iris.openShaderPackFolder"), button -> this.openShaderPackFolder()));

            this.screenSwitchButton = new IrisButton(topCenter + 78, this.height - 51, 152, 20,
                I18n.format("options.iris.shaderPackList"), button -> {
                    if (tryApplyChanges()) {
                        this.optionMenuOpen = !this.optionMenuOpen;
                        initGui();
                    }
                }
            );
            this.buttonList.add(this.screenSwitchButton);
            // GuiScreen continues iterating the rebuilt button list after the switch handler returns.
            if (optionMenuOpen) {
                this.buttonList.add(searchButton);
            } else {
                addScreenshotSettingsButton();
            }

            refreshScreenSwitchButton();
        }

        if (inWorld) {
            final float endOfLastButton = this.width / 2.0f + 154.0f;
            final float freeSpace = this.width - endOfLastButton;
            final int x;
            if (freeSpace > 100.0f) {
                x = this.width - 50;
            } else if (freeSpace < 20.0f) {
                x = this.width - 20;
            } else {
                x = (int) (endOfLastButton + (freeSpace / 2.0f)) - 10;
            }

            this.buttonList.add(new IrisImageButton(
                x, this.height - 39,
                20, 20,
                this.guiHidden ? 20 : 0, 146, 20,
                GuiUtil.IRIS_WIDGETS_TEX,
                button -> {
                    this.guiHidden = !this.guiHidden;
                    this.dirty = true;
                }
            ));
        }

        clearHoveredElement();
    }

    private void addScreenshotSettingsButton() {
        String on = I18n.format("options.iris.shaderSettingsInScreenshots", I18n.format("options.on"));
        String off = I18n.format("options.iris.shaderSettingsInScreenshots", I18n.format("options.off"));
        int buttonWidth = Math.max(fontRenderer.getStringWidth(on), fontRenderer.getStringWidth(off)) + 12;
        IrisConfig config = Iris.getIrisConfig();
        this.screenshotSettingsButton = new IrisButton(width - buttonWidth - 6, 1, buttonWidth, 20,
            config.shouldEmbedShaderSettingsInScreenshots() ? on : off, button -> {
                boolean embed = !config.shouldEmbedShaderSettingsInScreenshots();
                try {
                    config.setShaderSettingsInScreenshots(embed);
                    button.displayString = embed ? on : off;
                } catch (IOException e) {
                    Iris.logger.error("Failed to save shader settings screenshot option", e);
                    displayNotification(I18n.format("options.iris.shaderSettingsInScreenshots.saveFailed"));
                }
            });
        this.buttonList.add(this.screenshotSettingsButton);
    }

    private static String searchButtonLabel() {
        return I18n.format("options.iris.search.button", Minecraft.IS_RUNNING_ON_MAC ? "Cmd" : "Ctrl");
    }

    private void openSearch(String query) {
        int x = searchButton.x + searchButton.width + 5;
        searchBox = new GuiTextField(0, fontRenderer, x, 7, width - searchButton.x - x, 18) {
            // Outlands sends IME commits directly to writeText, bypassing GuiScreen.keyTyped.
            @Override
            public void setResponderEntryValue(int id, String text) {
                super.setResponderEntryValue(id, text);
                if (isFocused()) {
                    navigation.rebuild();
                }
            }
        };
        searchBox.setMaxStringLength(64);
        searchBox.setText(query);
        searchBox.setFocused(true);
        searchBox.setCanLoseFocus(false);
        searchButton.displayString = I18n.format("options.iris.clear.button");
        Keyboard.enableRepeatEvents(true);
    }

    private void closeSearch() {
        if (searchBox != null) {
            OutlandsTextField.clearFocusedField();
            searchBox.setFocused(false);
            searchBox = null;
            searchButton.displayString = searchButtonLabel();
            Keyboard.enableRepeatEvents(false);
        }
    }

    private void toggleSearch() {
        if (searchBox == null) {
            openSearch("");
        } else {
            closeSearch();
            shaderOptionList.rebuild();
        }
    }

    public String getOptionSearchQuery() {
        return searchBox == null ? "" : searchBox.getText().strip();
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (draggedSlider != null) {
            return;
        }
        if (searchBox != null && searchBox.mouseClicked(mouseX, mouseY, mouseButton)) {
            return;
        }
        boolean handled = false;
        if (!this.guiHidden) {
            if (optionMenuOpen && this.shaderOptionList != null ) {
                handled = this.shaderOptionList.mouseClicked(mouseX, mouseY, mouseButton);
            } else {
                handled = this.shaderPackList.mouseClicked(mouseX, mouseY, mouseButton);
            }
        }
        if(!handled) {
            super.mouseClicked(mouseX, mouseY, mouseButton);
        }
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        // A threshold crossing can rebuild the option list during the release handler.
        if (state == 0 && draggedSlider != null) {
            takeDraggedSlider().mouseReleased(mouseX, mouseY, state);
            return;
        }
        boolean handled = false;
        if (!this.guiHidden) {
            if (optionMenuOpen && this.shaderOptionList != null) {
                handled = this.shaderOptionList.mouseReleased(mouseX, mouseY, state);
            } else {
                handled = this.shaderPackList.mouseReleased(mouseX, mouseY, state);
            }
        }
        if(!handled) {
            super.mouseReleased(mouseX, mouseY, state);
        }
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();

        if (this.guiHidden || draggedSlider != null) {
            return;
        }

        int wheelDelta = Mouse.getEventDWheel();
        if (wheelDelta == 0) {
            return;
        }

        int mouseX = Mouse.getEventX() * this.width / this.mc.displayWidth;
        int mouseY = this.height - Mouse.getEventY() * this.height / this.mc.displayHeight - 1;

        if (optionMenuOpen && this.shaderOptionList != null) {
            this.shaderOptionList.mouseScrolled(mouseX, mouseY, wheelDelta);
        } else {
            this.shaderPackList.mouseScrolled(mouseX, mouseY, wheelDelta);
        }
    }


    @Override
    protected void actionPerformed(GuiButton guiButton) {
        if(guiButton.enabled) {
            if(guiButton instanceof IrisButton irisButton) {
                irisButton.onPress();
            }
        }
    }

    public void refreshForChangedPack() {
        if (Iris.getCurrentPack().isPresent()) {
            final ShaderPack currentPack = Iris.getCurrentPack().get();

            if (this.navigation == null) {
                this.navigation = new NavigationController();
            } else if (optionMenuOpen && this.shaderOptionList != null) {
                this.shaderOptionList.applyShaderPack(currentPack);
                this.shaderOptionList.rebuild();
            }
        } else {
            this.navigation = null;
            if (optionMenuOpen) {
                this.initGui();
            }
        }

        if (shaderPackList != null) {
            shaderPackList.getTopButtonRow().setShadersEnabled(Iris.getIrisConfig().areShadersEnabled());
        }
    }

    public void refreshScreenSwitchButton() {
        if (this.screenSwitchButton != null) {
            this.screenSwitchButton.displayString = optionMenuOpen ? I18n.format("options.iris.shaderPackList") : I18n.format("options.iris.shaderPackSettings");
            this.screenSwitchButton.enabled = optionMenuOpen || shaderPackList.getTopButtonRow().shadersEnabled;
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (draggedSlider != null) {
            if (keyCode == Keyboard.KEY_ESCAPE) {
                takeDraggedSlider().cancelDrag();
                navigation.refresh();
            }
            return;
        }
        if (!guiHidden && keyCode == Keyboard.KEY_G && isCtrlKeyDown()) {
            if (!Keyboard.isRepeatEvent()) chooseUnknownShaders();
            return;
        }
        if (optionMenuOpen && !guiHidden && keyCode == Keyboard.KEY_F && isCtrlKeyDown()) {
            if (!Keyboard.isRepeatEvent()) {
                toggleSearch();
                GuiUtil.playButtonClickSound();
            }
            return;
        }
        if (searchBox != null) {
            if (keyCode == Keyboard.KEY_ESCAPE) {
                toggleSearch();
            } else {
                searchBox.textboxKeyTyped(typedChar, keyCode);
            }
            return;
        }
        if (keyCode == Keyboard.KEY_ESCAPE) {
            if (this.guiHidden) {
                this.guiHidden = false;
                this.initGui();
            } else if (this.optionMenuOpen && this.navigation != null && this.navigation.hasHistory()) {
                this.navigation.back();
            } else if (this.optionMenuOpen) {
                this.optionMenuOpen = false;
                this.initGui();
            } else {
                this.onClose();
            }
            return;
        }
        super.keyTyped(typedChar, keyCode);
    }

    private void chooseUnknownShaders() {
        IrisConfig config = Iris.getIrisConfig();
        String on = I18n.format("options.on");
        String off = I18n.format("options.off");
        mc.displayGuiScreen(new GuiYesNo((allowed, id) -> {
            try {
                if (allowed != config.shouldAllowUnknownShaders()) config.setUnknown(allowed);
            } catch (IOException e) {
                Iris.logger.error("Failed to save the unknown shader preference", e);
                displayNotification(I18n.format("options.iris.unknownShaders.saveFailed"));
            }
            mc.displayGuiScreen(this);
        }, I18n.format("options.iris.unknownShaders", config.shouldAllowUnknownShaders() ? on : off),
            I18n.format("options.iris.unknownShaders.description"), on, off, 0) {
            @Override
            protected void keyTyped(char typedChar, int keyCode) throws IOException {
                if (keyCode == Keyboard.KEY_ESCAPE) mc.displayGuiScreen(ShaderPackScreen.this);
                else super.keyTyped(typedChar, keyCode);
            }
        });
    }

    public void displayNotification(String String) {
        if (searchBox != null) {
            toggleSearch();
        }
        this.notificationDialog = String;
        this.notificationDialogTimer = 100;
    }

    @Override
    public void updateScreen() {
        super.updateScreen();
        if (this.hoveredElement != null) {
            this.hoveredElementCommentTimer++;
        }

        if (searchBox != null) {
            searchBox.updateCursorCounter();
        }

        if (this.notificationDialogTimer > 0) {
            this.notificationDialogTimer--;
        } else if (this.notificationDialog != null) {
            this.notificationDialog = null;
        }
    }

    private void handleDroppedFiles() {
        final List<String> dropped = BackendManager.RENDER_BACKEND.pollDroppedFiles();
        if (dropped.isEmpty()) {
            return;
        }

        final List<Path> paths = dropped.stream().map(Paths::get).collect(Collectors.toList());
        if (this.optionMenuOpen) {
            onOptionMenuFilesDrop(paths);
        } else {
            onPackListFilesDrop(paths);
        }
    }

    public void onPackListFilesDrop(List<Path> paths) {
        final ShaderPackEntry selected = this.shaderPackList.getSelected();
        if (paths.size() == 1 && selected != null && selected.getPackName().equals(Iris.getCurrentPackName())
                && Iris.getCurrentPack().isPresent()) {
            final Path file = paths.getFirst();
            if (Files.isRegularFile(file)) {
                final String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (name.endsWith(".png") || name.endsWith(".txt")) {
                    importPackOptions(file);
                    return;
                }
            }
        }

        final List<Path> packs = paths.stream().filter(Iris::isValidShaderpack).collect(Collectors.toList());

        for (Path pack : packs) {
            final String fileName = pack.getFileName().toString();
            try {
                Iris.getShaderpacksDirectoryManager().copyPackIntoDirectory(fileName, pack);
            } catch (FileAlreadyExistsException e) {
                displayNotification(I18n.format("options.iris.shaderPackSelection.copyErrorAlreadyExists", fileName));
                this.shaderPackList.refresh();
                return;
            } catch (IOException e) {
                Iris.logger.warn("Error copying dragged shader pack", e);
                displayNotification(I18n.format("options.iris.shaderPackSelection.copyError", fileName));
                this.shaderPackList.refresh();
                return;
            }
        }

        this.shaderPackList.refresh();

        if (packs.isEmpty()) {
            if (paths.size() == 1) {
                displayNotification(I18n.format("options.iris.shaderPackSelection.failedAddSingle", paths.get(0).getFileName().toString()));
            } else {
                displayNotification(I18n.format("options.iris.shaderPackSelection.failedAdd"));
            }
        } else if (packs.size() == 1) {
            final String packName = packs.get(0).getFileName().toString();
            displayNotification(I18n.format("options.iris.shaderPackSelection.addedPack", packName));
            this.shaderPackList.select(packName);
        } else {
            displayNotification(I18n.format("options.iris.shaderPackSelection.addedPacks", packs.size()));
        }
    }

    public void onOptionMenuFilesDrop(List<Path> paths) {
        if (paths.size() != 1) {
            displayNotification(I18n.format("options.iris.shaderPackOptions.tooManyFiles"));
            return;
        }
        importPackOptions(paths.getFirst());
    }

    public void importPackOptions(Path settingFile) {
        final String fileName = settingFile.getFileName().toString();
        try {
            final ShaderPack currentPack = Iris.getCurrentPack().orElseThrow(() -> new IOException("No shader pack is loaded"));
            final Properties properties = ShaderSettingsScreenshots.readImport(settingFile, currentPack.getShaderPackOptions().getOptionSet());
            Iris.queueShaderPackOptionsFromProperties(properties);

            displayNotification(I18n.format("options.iris.shaderPackOptions.importedSettings", fileName));

            if (this.navigation != null) {
                this.navigation.refresh();
            }
        } catch (IOException e) {
            Iris.logger.error("Error importing shader settings file \"" + settingFile + "\"", e);
            displayNotification(I18n.format("options.iris.shaderPackOptions.failedImport", fileName));
        }
    }

    @Override
    public void onGuiClosed() {
        finishDragBeforeRebuild();
        closeSearch();
        BackendManager.RENDER_BACKEND.stopFileDrop();

        super.onGuiClosed();
    }

    public void onClose() {
        if (tryApplyChanges()) {
            this.mc.displayGuiScreen(parent);
        }
    }

    private void dropChangesAndClose() {
        if (draggedSlider != null) {
            takeDraggedSlider().cancelDrag();
        }
        Iris.clearShaderPackOptionQueue();
        this.mc.displayGuiScreen(parent);
    }

    public void applyChanges() {
        tryApplyChanges();
    }

    private boolean tryApplyChanges() {
        finishDragBeforeRebuild();
        final ShaderPackEntry entry = this.shaderPackList.getSelected();
        final boolean enabled = this.shaderPackList.getTopButtonRow().shadersEnabled;
        if (entry == null && enabled) {
            return true;
        }

        final String name = entry != null ? entry.getPackName() : Iris.getIrisConfig().getShaderPackName().orElse(null);
        if (entry != null && !name.equals(Iris.getCurrentPackName())) {
            this.navigation = null;
        }

        try {
            Iris.applySelection(name, enabled);
            this.shaderPackList.setApplied(entry);
        } catch (IOException e) {
            Iris.logger.error("Failed to apply shader pack selection", e);
            refreshForChangedPack();
            // Returning from the error screen must use the restored or retried selection.
            shaderPackList.setSelected(null);
            this.mc.displayGuiScreen(ShaderLoadFailure.screenOver(this));
            return false;
        }

        refreshForChangedPack();
        return true;
    }

    private void openShaderPackFolder() {
        CompletableFuture.runAsync(() -> openUri(Iris.getShaderpacksDirectoryManager().getDirectoryUri()));
    }

    private void openUri(URI uri) {
        switch (net.minecraft.util.Util.getOSType()) {
            case OSX -> {
                try {
                    Runtime.getRuntime().exec(new String[] { "/usr/bin/open", uri.toString() });
                    return;
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
            case WINDOWS -> {
                try {
                    Runtime.getRuntime().exec(new String[] { "rundll32", "url.dll,FileProtocolHandler", uri.toString() });
                    return;
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
            case LINUX -> {
                try {
                    Runtime.getRuntime().exec(new String[] { "xdg-open", uri.toString() });
                    return;
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
            default -> {
            }
        }
        boolean openViaSystemClass = false;

        try {
            final Class<?> aClass = Class.forName("java.awt.Desktop");
            final Object getDesktop = aClass.getMethod("getDesktop").invoke((Object) null);
            aClass.getMethod("browse", URI.class).invoke(getDesktop, uri);
        } catch (Exception e) {
            e.printStackTrace();
            openViaSystemClass = true;
        }

        if (openViaSystemClass) {
            AngelicaMod.LOGGER.debug("Opening via system class!");
            Sys.openURL("file://" + uri);
        }
    }

    public void clearHoveredElement() {
        this.hoveredElement = null;
        this.hoveredElementCommentTimer = 0;
    }

    public void setElementHoveredStatus(AbstractElementWidget<?> widget, boolean hovered) {
        if (hovered && widget != this.hoveredElement) {
            this.hoveredElement = widget;

            if (widget instanceof CommentedElementWidget) {
                this.hoveredElementCommentTitle = ((CommentedElementWidget<?>) widget).getCommentTitle().orElse(null);

                Optional<String> commentBody = ((CommentedElementWidget<?>) widget).getCommentBody();
                if (!commentBody.isPresent()) {
                    this.hoveredElementCommentBody.clear();
                } else {
                    String rawCommentBody = commentBody.get();

                    if (rawCommentBody.endsWith(".")) {
                        rawCommentBody = rawCommentBody.substring(0, rawCommentBody.length() - 1);
                    }
                    List<String> splitByPeriods = Arrays.stream(rawCommentBody.split("\\. [ ]*")).map(String::new).collect(Collectors.toList());
                    this.hoveredElementCommentBody = new ObjectArrayList<>();
                    for (String text : splitByPeriods) {
                        this.hoveredElementCommentBody.addAll(this.fontRenderer.listFormattedStringToWidth(text, COMMENT_PANEL_WIDTH - 8));
                    }
                }
            } else {
                this.hoveredElementCommentTitle = null;
                this.hoveredElementCommentBody.clear();
            }

            this.hoveredElementCommentTimer = 0;
        } else if (!hovered && widget == this.hoveredElement) {
            this.hoveredElement = null;
            this.hoveredElementCommentTitle = null;
            this.hoveredElementCommentBody.clear();
            this.hoveredElementCommentTimer = 0;
        }
    }

    public boolean isDisplayingComment() {
        return this.hoveredElementCommentTimer > 10 &&
            this.hoveredElementCommentTitle != null &&
            !this.hoveredElementCommentBody.isEmpty();
    }
    public void drawScrollingText(String text, int centerX, int left, int right, int y, int color) {
        if (right <= left) return;
        int textWidth = fontRenderer.getStringWidth(text);
        int x = GuiUtil.scrollingTextX(centerX, left, right, textWidth, Minecraft.getSystemTime() - scrollStart);
        if (textWidth <= right - left) {
            fontRenderer.drawStringWithShadow(text, x, y, color);
            return;
        }

        int minX = left * guiScale;
        int maxX = right * guiScale;
        int bottom = 0;
        int height = mc.displayHeight;
        if (GLSMRasterizer.getScissorTest().isEnabled()) {
            var parent = GLSMRasterizer.getScissorState();
            minX = Math.max(minX, parent.x);
            maxX = Math.min(maxX, parent.x + parent.width);
            bottom = parent.y;
            height = parent.height;
        }
        if (maxX <= minX) return;

        GLSMAttribStack.glPushAttrib(GL11.GL_SCISSOR_BIT);
        try {
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(minX, bottom, maxX - minX, height);
            fontRenderer.drawStringWithShadow(text, x, y, color);
        } finally {
            GLSMAttribStack.glPopAttrib();
        }
    }

    public void drawCenteredString(String text, int x, int y, int color) {
        this.drawCenteredString(this.fontRenderer, text, x, y, color);
    }
    public void drawString(String text, int x, int y, int color) {
        this.drawString(this.fontRenderer, text, x, y, color);
    }


    public FontRenderer getFontRenderer() {
        return this.fontRenderer;
    }

    private static final class OutlandsTextField {
        private static final boolean AVAILABLE = ShaderPackScreen.class.getResource("/net/minecraftforge/client/ime/TextFieldHandler.class") != null;

        private static void clearFocusedField() {
            if (AVAILABLE) {
                TextFieldHandler.setFocusedTextField(null);
            }
        }
    }
}
