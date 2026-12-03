package me.flashyreese.mods.reeses_sodium_options.client.gui.frame;

import com.dhj.actinium.gui.rso.compat.ComponentPath;
import com.dhj.actinium.gui.rso.compat.ContainerEventHandler;
import com.dhj.actinium.gui.rso.compat.FocusNavigationEvent;
import com.dhj.actinium.gui.rso.compat.GuiEventListener;
import com.dhj.actinium.gui.rso.compat.GuiGraphicsExtractor;
import com.dhj.actinium.gui.rso.compat.KeyEvent;
import com.dhj.actinium.gui.rso.compat.MouseButtonEvent;
import com.dhj.actinium.gui.rso.compat.NarratableEntry;
import com.dhj.actinium.gui.rso.compat.Renderable;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.flashyreese.mods.reeses_sodium_options.client.gui.frame.option.OptionRow;
import me.flashyreese.mods.reeses_sodium_options.client.gui.layout.LayoutBounds;
import me.flashyreese.mods.reeses_sodium_options.client.gui.option.RsoModOptions;
import me.flashyreese.mods.reeses_sodium_options.client.gui.widget.BaseWidget;
import net.minecraft.client.gui.GuiScreen;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

public abstract class AbstractFrame extends BaseWidget implements ContainerEventHandler {
    protected final GuiScreen screen;
    protected final List<GuiEventListener> children = new ObjectArrayList<>();
    protected final List<OptionRow> optionRows = new ObjectArrayList<>();
    protected final RsoModOptions modOptions;
    protected boolean renderOutline;
    private GuiEventListener focused;
    private boolean dragging;
    private Consumer<GuiEventListener> focusListener;

    public AbstractFrame(LayoutBounds dim, GuiScreen screen, boolean renderOutline, RsoModOptions modOptions) {
        super(dim);
        this.screen = screen;
        this.renderOutline = renderOutline;
        this.modOptions = modOptions;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        // Option rows get first chance (e.g. shift-scroll slider adjustments); nested frames are
        // reached by recursion, so their rows and scroll handling run via the frame branch.
        final var elementTraversalSize = this.children.size();
        final Object[] elementTraversalArray = ((ObjectArrayList<GuiEventListener>) this.children).elements();
        for (int elementTraversalIndex = 0; elementTraversalIndex < elementTraversalSize; elementTraversalIndex++) {
            GuiEventListener element = (GuiEventListener) elementTraversalArray[elementTraversalIndex];
            if (element instanceof OptionRow optionRow) {
                if (optionRow.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)) {
                    return true;
                }
            } else if (element instanceof AbstractFrame frame && frame.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)) {
                return true;
            }
        }
        return false;
    }

    // The compat ContainerEventHandler default only forwards to the focused
    // child; frames must fan clicks out to every child, matching upstream
    // AbstractContainerEventHandler semantics. Hitting a child also claims
    // focus so subsequent drag/release events keep routing to it.
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        final var childTraversalSize = this.children.size();
        final Object[] childTraversalArray = ((ObjectArrayList<GuiEventListener>) this.children).elements();
        for (int childTraversalIndex = 0; childTraversalIndex < childTraversalSize; childTraversalIndex++) {
            GuiEventListener child = (GuiEventListener) childTraversalArray[childTraversalIndex];
            if (child.isMouseOver(event.x(), event.y()) && child.mouseClicked(event, doubleClick)) {
                this.setFocused(child);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        final var childTraversalSize = this.children.size();
        final Object[] childTraversalArray = ((ObjectArrayList<GuiEventListener>) this.children).elements();
        for (int childTraversalIndex = 0; childTraversalIndex < childTraversalSize; childTraversalIndex++) {
            GuiEventListener child = (GuiEventListener) childTraversalArray[childTraversalIndex];
            if (child.mouseReleased(event)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        final var childTraversalSize = this.children.size();
        final Object[] childTraversalArray = ((ObjectArrayList<GuiEventListener>) this.children).elements();
        for (int childTraversalIndex = 0; childTraversalIndex < childTraversalSize; childTraversalIndex++) {
            GuiEventListener child = (GuiEventListener) childTraversalArray[childTraversalIndex];
            if (child.mouseDragged(event, deltaX, deltaY)) {
                return true;
            }
        }
        return false;
    }

    public void buildFrame() {
        this.clearFocusIfFocusedChildRemoved();
        this.collectOptionRows();
    }

    public void rebuildFrameContent() {
        this.buildFrame();
    }

    public void updateFrameDim(LayoutBounds dim) {
        this.setDim(dim);
    }

    protected void collectOptionRows() {
        this.optionRows.clear();
        final var elementTraversalSize = this.children.size();
        final Object[] elementTraversalArray = ((ObjectArrayList<GuiEventListener>) this.children).elements();
        for (int elementTraversalIndex = 0; elementTraversalIndex < elementTraversalSize; elementTraversalIndex++) {
            GuiEventListener element = (GuiEventListener) elementTraversalArray[elementTraversalIndex];
            if (element instanceof AbstractFrame abstractFrame) {
                this.optionRows.addAll(abstractFrame.optionRows);
            }
            if (element instanceof OptionRow optionRow) {
                this.optionRows.add(optionRow);
            }
        }
    }

    protected void clearFocusIfFocusedChildRemoved() {
        GuiEventListener focused = this.getFocused();
        if (focused != null && !this.children.contains(focused)) {
            this.setFocused(null);
        }
    }

    public @Nullable OptionRow findFirstOptionRow(Predicate<OptionRow> predicate) {
        final var optionRowCount = this.optionRows.size();
        final Object[] optionRowArray = ((ObjectArrayList<OptionRow>) this.optionRows).elements();
        for (int i = 0; i < optionRowCount; i++) {
            OptionRow optionRow = (OptionRow) optionRowArray[i];
            if (predicate.test(optionRow)) {
                return optionRow;
            }
        }
        return null;
    }

    public @Nullable OptionRow findLastOptionRow(Predicate<OptionRow> predicate) {
        final var size = this.optionRows.size();
        final Object[] array = ((ObjectArrayList<OptionRow>) this.optionRows).elements();
        for (int i = size - 1; i >= 0; i--) {
            OptionRow optionRow = (OptionRow) array[i];
            if (predicate.test(optionRow)) {
                return optionRow;
            }
        }

        return null;
    }

    public boolean focusOptionRow(OptionRow optionRow) {
        final var childTraversalSize = this.children.size();
        final Object[] childTraversalArray = ((ObjectArrayList<GuiEventListener>) this.children).elements();
        for (int childTraversalIndex = 0; childTraversalIndex < childTraversalSize; childTraversalIndex++) {
            GuiEventListener child = (GuiEventListener) childTraversalArray[childTraversalIndex];
            if (child == optionRow) {
                this.setFocused(optionRow);
                return true;
            }

            if (child instanceof AbstractFrame frame && frame.focusOptionRow(optionRow)) {
                this.setFocused(frame);
                return true;
            }
        }

        return false;
    }

    public void releaseActionButtonLayoutHolds() {
        final var optionRowTraversalSize = this.optionRows.size();
        final Object[] optionRowTraversalArray = ((ObjectArrayList<OptionRow>) this.optionRows).elements();
        for (int optionRowTraversalIndex = 0; optionRowTraversalIndex < optionRowTraversalSize; optionRowTraversalIndex++) {
            OptionRow optionRow = (OptionRow) optionRowTraversalArray[optionRowTraversalIndex];
            optionRow.releaseActionButtonLayoutHold();
        }
    }

    @Override
    public void extractRenderState(@NotNull GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float delta) {
        if (this.renderOutline) {
            this.drawBorder(guiGraphics, this.getX(), this.getY(), this.getLimitX(), this.getLimitY(), 0xFFAAAAAA);
        }
        final var childTraversalSize = this.children.size();
        final Object[] childTraversalArray = ((ObjectArrayList<GuiEventListener>) this.children).elements();
        for (int childTraversalIndex = 0; childTraversalIndex < childTraversalSize; childTraversalIndex++) {
            GuiEventListener child = (GuiEventListener) childTraversalArray[childTraversalIndex];
            if (child instanceof Renderable renderable) {
                renderable.extractRenderState(guiGraphics, mouseX, mouseY, delta);
            }
        }
    }

    public void applyScissor(GuiGraphicsExtractor guiGraphics, int x, int y, int width, int height, Runnable action) {
        guiGraphics.enableScissor(x, y, width, height);
        try {
            guiGraphics.callback(action);
        } finally {
            guiGraphics.disableScissor();
        }
    }

    protected LayoutBounds getFrameDim() {
        return this.getDimensions();
    }

    public void registerFocusListener(Consumer<GuiEventListener> focusListener) {
        this.focusListener = focusListener;
    }

    @Override
    public boolean isDragging() {
        return this.dragging;
    }

    @Override
    public void setDragging(boolean dragging) {
        this.dragging = dragging;
    }

    @Nullable
    @Override
    public GuiEventListener getFocused() {
        return this.focused;
    }

    @Override
    public void setFocused(@Nullable GuiEventListener focused) {
        if (this.focused == focused) {
            return;
        }

        if (this.focused != null) {
            this.focused.setFocused(false);
        }
        this.focused = focused;
        if (focused != null) {
            focused.setFocused(true);
        }
        if (this.focusListener != null) {
            this.focusListener.accept(focused);
        }
    }

    @Override
    public @NotNull List<? extends GuiEventListener> children() {
        return this.children;
    }

    public Collection<? extends NarratableEntry> getNarratables() {
        List<NarratableEntry> narratables = new ObjectArrayList<>();
        final var childTraversalSize = this.children.size();
        final Object[] childTraversalArray = ((ObjectArrayList<GuiEventListener>) this.children).elements();
        for (int childTraversalIndex = 0; childTraversalIndex < childTraversalSize; childTraversalIndex++) {
            GuiEventListener child = (GuiEventListener) childTraversalArray[childTraversalIndex];
            if (child instanceof NarratableEntry narratable) {
                narratables.addAll(narratable.getNarratables());
            }
        }

        return narratables;
    }

    @Override
    public boolean keyPressed(@NotNull KeyEvent event) {
        GuiEventListener focused = this.getFocused();

        return focused != null && focused.keyPressed(event);
    }

    @Override
    public @Nullable ComponentPath nextFocusPath(@NotNull FocusNavigationEvent navigation) {
        return super.nextFocusPath(navigation);
    }
}
