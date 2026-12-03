package dhj.embeddedt.embeddium.impl.gui.frame;

import dhj.embeddedt.embeddium.api.options.control.ControlElement;
import dhj.embeddedt.embeddium.impl.gui.framework.DrawContext;
import dhj.embeddedt.embeddium.impl.gui.framework.Interactable;
import dhj.embeddedt.embeddium.impl.gui.framework.InteractableContainer;
import dhj.embeddedt.embeddium.impl.gui.framework.Renderable;
import dhj.embeddedt.embeddium.impl.gui.widgets.AbstractWidget;
import dhj.embeddedt.embeddium.impl.util.Dim2i;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public abstract class AbstractFrame extends AbstractWidget implements InteractableContainer {
    protected Dim2i dim;
    protected final List<AbstractWidget> children = new ObjectArrayList<>();
    protected final List<Renderable> drawable = new ObjectArrayList<>();
    protected final List<ControlElement<?>> controlElements = new ObjectArrayList<>();
    protected boolean renderOutline;
    private Interactable capturedChild;

    public AbstractFrame(Dim2i dim, boolean renderOutline) {
        this.dim = dim;
        this.renderOutline = renderOutline;
    }

    public void buildFrame() {
        final var elementCount = this.children.size();
        final Object[] elementArray = ((ObjectArrayList<AbstractWidget>) this.children).elements();
        for (int i = 0; i < elementCount; i++) {
            AbstractWidget element = (AbstractWidget) elementArray[i];
            if (element instanceof AbstractFrame) {
                this.controlElements.addAll(((AbstractFrame) element).controlElements);
            }
            if (element instanceof ControlElement<?>) {
                this.controlElements.add((ControlElement<?>) element);
            }
            if (element instanceof Renderable) {
                this.drawable.add((Renderable) element);
            }
        }
    }

    @Override
    public void render(DrawContext drawContext, int mouseX, int mouseY, float delta) {
        if (this.renderOutline) {
            drawContext.drawBorder(this.dim.x(), this.dim.y(), this.dim.getLimitX(), this.dim.getLimitY(), 0xFFAAAAAA);
        }
        final var drawableCount = this.drawable.size();
        final Object[] drawableArray = ((ObjectArrayList<Renderable>) this.drawable).elements();
        for (int i = 0; i < drawableCount; i++) {
            Renderable drawable = (Renderable) drawableArray[i];
            // While a child is captured (mid-drag), don't let the cursor also "hover" its siblings.
            boolean isOtherWhileCapturing = this.capturedChild != null && drawable != this.capturedChild;
            drawable.render(drawContext, isOtherWhileCapturing ? -1 : mouseX, isOtherWhileCapturing ? -1 : mouseY, delta);
        }
    }

    @Override
    public Stream<? extends Interactable> interactableChildren() {
        final var size = this.children.size();
        final Object[] array = ((ObjectArrayList<AbstractWidget>) this.children).elements();
        return Arrays.stream(array, 0, size).map(element -> (AbstractWidget) element);
    }

    @Override
    public Interactable getCapturedChild() {
        return this.capturedChild;
    }

    @Override
    public void setCapturedChild(Interactable child) {
        this.capturedChild = child;
    }

    public Dim2i getDimensions() {
        return this.dim;
    }
}
