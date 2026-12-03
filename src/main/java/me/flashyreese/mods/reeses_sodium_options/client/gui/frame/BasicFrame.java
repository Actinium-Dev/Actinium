package me.flashyreese.mods.reeses_sodium_options.client.gui.frame;

import com.dhj.actinium.gui.rso.compat.GuiEventListener;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.flashyreese.mods.reeses_sodium_options.client.gui.layout.LayoutBounds;
import net.minecraft.client.gui.GuiScreen;
import org.apache.commons.lang3.Validate;

import java.util.List;
import java.util.function.Supplier;

public class BasicFrame extends AbstractFrame {

    protected List<Supplier<GuiEventListener>> functions;

    public BasicFrame(LayoutBounds dim, GuiScreen screen, boolean renderOutline, List<Supplier<GuiEventListener>> functions) {
        super(dim, screen, renderOutline, null);
        this.functions = functions;
        this.buildFrame();
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public void buildFrame() {
        this.children.clear();
        this.optionRows.clear();

        final var functionSize = this.functions.size();
        final Object[] functionArray = this.functions instanceof ObjectArrayList<?> list ? list.elements() : null;
        for (int functionIndex = 0; functionIndex < functionSize; functionIndex++) {
            Supplier<GuiEventListener> function = functionArray == null ? this.functions.get(functionIndex) : (Supplier<GuiEventListener>) functionArray[functionIndex];
            this.children.add(function.get());
        }

        super.buildFrame();
    }

    @Override
    public void updateFrameDim(LayoutBounds dim) {
        this.setDim(dim);
        this.buildFrame();
    }

    public static class Builder {
        private final List<Supplier<GuiEventListener>> functions = new ObjectArrayList<>();
        private LayoutBounds dim;
        private boolean renderOutline;
        private GuiScreen screen;

        public Builder withDimension(LayoutBounds dim) {
            this.dim = dim;
            return this;
        }

        public Builder withRenderOutline(boolean renderOutline) {
            this.renderOutline = renderOutline;
            return this;
        }

        public Builder withScreen(GuiScreen screen) {
            this.screen = screen;
            return this;
        }

        public Builder addChild(Supplier<GuiEventListener> function) {
            this.functions.add(function);
            return this;
        }

        public BasicFrame build() {
            Validate.notNull(this.dim, "Dimension must be specified");
            Validate.notNull(this.screen, "Screen must be specified");

            return new BasicFrame(this.dim, this.screen, this.renderOutline, this.functions);
        }
    }
}
