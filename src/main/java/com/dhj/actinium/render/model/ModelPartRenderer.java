package com.dhj.actinium.render.model;

import net.minecraft.client.model.ModelRenderer;
import org.joml.Matrix4fc;

/** Renders a model part while reusing geometry and explicit hierarchical poses. */
public interface ModelPartRenderer {
    /** Allocates the part's persistent geometry state once, when the part is constructed. */
    static ModelPartRenderer create(ModelRenderer part) {
        return new ModelPartRendererImpl(part);
    }

    /** Renders this part and its children from the current model-view matrix. */
    void render(float scale);

    /** Renders only this part using vanilla's Y-X-Z rotation order. */
    void renderWithRotation(float scale);

    /** Submits a child using its parent's pose without modifying GLSM matrices. */
    void renderPose(float scale, Matrix4fc parentPose, boolean single, boolean gibbed);

    /** Submits local transform snapshots and evaluates CPU matrices only when geometry requires them. */
    void renderLocalPose(float scale, ModelPoseBatch poses, int parent, int root, boolean single, boolean gibbed);

    /** Draws Gibbed geometry without retaining a display list. */
    void renderGibbed(float scale, boolean single);

    /** Releases the cached Actinium display list after a model mutation. */
    void resetDisplayList();

    /** Includes empty rendered parents so geometry consumers can visit their children. */
    boolean hasRenderedModel();

    /** Marks externally drawn CEM geometry for later model traversal. */
    void markRenderedModel();
}
