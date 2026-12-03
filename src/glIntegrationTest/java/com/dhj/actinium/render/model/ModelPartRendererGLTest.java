package com.dhj.actinium.render.model;

import com.dhj.actinium.mixinterface.features.iris.ModelPartAccess;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelPartRendererGLTest extends GLStateManagerIntegrationFixture {
    private boolean previousBatching;
    private int list;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ModelPartRendererGLTest");
    }

    @BeforeEach
    void setUp() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glTranslatef(2, -3, 5);
        ModelPartBatcher.INSTANCE.clear();
        previousBatching = ActiniumRuntime.options().advanced.useModelRendererBatching;
        ActiniumRuntime.options().advanced.useModelRendererBatching = false;
        list = GLSMDraws.glGenLists(1);
        GLSMDraws.glNewList(list, GL11.GL_COMPILE);
        GLSMDraws.glEndList();
    }

    @AfterEach
    void tearDown() {
        ActiniumRuntime.options().advanced.useModelRendererBatching = previousBatching;
        GLSMDraws.glDeleteLists(list, 1);
        ModelPartBatcher.INSTANCE.clear();
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
    }

    @Test
    void emptyParentUsesItsPoseForCustomVirtualChildrenAndRestoresCallerMatrix() {
        final Part parent = part(false);
        final Spy child = new Spy();
        parent.addChild(child);
        final Matrix4f entry = new Matrix4f(GLSMMatrices.getModelViewMatrix());
        final Matrix4f expected = new Matrix4f(entry);
        ModelPartPose.apply(expected, parent, 0.0625f, false);

        parent.renderer.renderPose(0.0625f, entry, false, false);

        assertEquals(1, child.calls);
        assertTrue(expected.equals(child.observed, 1.0e-6f));
        assertTrue(entry.equals(GLSMMatrices.getModelViewMatrix(), 1.0e-6f));
        assertTrue(parent.renderer.hasRenderedModel());
        assertEquals(0, parent.listReads);
    }

    @Test
    void hiddenParentSkipsChildrenAndSinglePartOmitsChildren() {
        final Part parent = part(false);
        final Spy child = new Spy();
        parent.addChild(child);
        final Matrix4f entry = new Matrix4f(GLSMMatrices.getModelViewMatrix());
        parent.isHidden = true;
        parent.renderer.renderPose(0.0625f, entry, false, false);
        assertEquals(0, child.calls);
        assertFalse(parent.renderer.hasRenderedModel());
        parent.isHidden = false;
        parent.showModel = false;
        parent.renderer.renderPose(0.0625f, entry, false, false);
        assertEquals(0, child.calls);
        assertFalse(parent.renderer.hasRenderedModel());
        parent.showModel = true;
        parent.renderer.renderPose(0.0625f, entry, true, false);
        assertEquals(0, child.calls);
        assertTrue(parent.renderer.hasRenderedModel());
        assertTrue(entry.equals(GLSMMatrices.getModelViewMatrix(), 1.0e-6f));
    }

    @Test
    void rejectedPartsDrawEachGeometryOnceAndContinueWithTheirChildren() {
        final Part parent = part(true);
        final Part child = part(true);
        final Spy grandchild = new Spy();
        parent.addChild(child);
        child.addChild(grandchild);
        final Matrix4f entry = new Matrix4f(GLSMMatrices.getModelViewMatrix());
        final Matrix4f expected = new Matrix4f(entry);
        ModelPartPose.apply(expected, parent, 0.0625f, false);
        ModelPartPose.apply(expected, child, 0.0625f, false);

        parent.renderer.renderPose(0.0625f, entry, false, false);

        assertEquals(1, parent.listReads);
        assertEquals(1, child.listReads);
        assertEquals(1, grandchild.calls);
        assertTrue(expected.equals(grandchild.observed, 1.0e-6f));
        assertTrue(entry.equals(GLSMMatrices.getModelViewMatrix(), 1.0e-6f));
    }

    @Test
    void localEmptyParentRetainsItsNodeAndUsesTheCustomChildVirtualCall() {
        final ModelPoseBatch poses = ModelPoseBatch.create();
        try {
            final Part parent = part(false);
            final Spy first = new Spy();
            final Spy second = new Spy();
            parent.addChild(first);
            parent.addChild(second);
            final Matrix4f entry = new Matrix4f(GLSMMatrices.getModelViewMatrix());
            final Matrix4f expected = new Matrix4f(entry);
            ModelPartPose.apply(expected, parent, .0625F, false);
            final int root = poses.addRoot(entry);

            parent.renderer.renderLocalPose(.0625F, poses, -1, root, false, false);

            assertEquals(1, poses.nodeCount());
            assertEquals(1, first.calls);
            assertEquals(1, second.calls);
            assertTrue(expected.equals(first.observed, 1.0e-6F));
            assertTrue(expected.equals(second.observed, 1.0e-6F));
            assertTrue(entry.equals(GLSMMatrices.getModelViewMatrix(), 1.0e-6F));
            assertTrue(parent.renderer.hasRenderedModel());
            assertEquals(0, parent.listReads);
        } finally {
            poses.delete();
        }
    }

    @Test
    void rejectedLocalGeometryDrawsOnceAndSingleAndHiddenRulesRemainInEffect() {
        final ModelPoseBatch poses = ModelPoseBatch.create();
        try {
            final Part parent = part(true);
            final Spy child = new Spy();
            parent.addChild(child);
            final Matrix4f entry = new Matrix4f(GLSMMatrices.getModelViewMatrix());
            final int root = poses.addRoot(entry);
            parent.isHidden = true;
            parent.renderer.renderLocalPose(.0625F, poses, -1, root, false, false);
            assertEquals(0, poses.nodeCount());
            assertEquals(0, child.calls);
            parent.isHidden = false;
            parent.renderer.renderLocalPose(.0625F, poses, -1, root, true, false);
            assertEquals(1, parent.listReads);
            assertEquals(0, child.calls);
            parent.renderer.renderLocalPose(.0625F, poses, -1, root, false, false);
            assertEquals(2, parent.listReads);
            assertEquals(1, child.calls);
            assertEquals(2, poses.nodeCount());
            final Matrix4f expected = new Matrix4f(entry);
            ModelPartPose.apply(expected, parent, .0625F, false);
            assertTrue(expected.equals(child.observed, 1.0e-6F));
            assertTrue(entry.equals(GLSMMatrices.getModelViewMatrix(), 1.0e-6F));
        } finally {
            poses.delete();
        }
    }

    private Part part(boolean geometry) {
        final Part part = new Part(list);
        part.offsetX = 0.1f;
        part.offsetZ = -0.3f;
        part.rotationPointY = 9;
        part.rotateAngleX = 0.7f;
        part.rotateAngleZ = -0.4f;
        if (geometry) part.addBox(-1, -1, -1, 2, 2, 2);
        return part;
    }

    private static final class Spy extends ModelRenderer {
        private int calls;
        private final Matrix4f observed = new Matrix4f();

        Spy() {
            super(new ModelBase() {});
        }

        @Override
        public void render(float scale) {
            calls++;
            observed.set(GLSMMatrices.getModelViewMatrix());
        }
    }

    private static final class Part extends ModelRenderer implements ModelPartAccess {
        private final ModelPartRenderer renderer = ModelPartRenderer.create(this);
        private final int list;
        private int listReads;

        Part(int list) {
            super(new ModelBase() {});
            this.list = list;
        }

        @Override
        public void render(float scale) {
            renderer.render(scale);
        }

        @Override
        public ModelPartRenderer actinium$modelPartRenderer() {
            return renderer;
        }

        @Override
        public boolean actinium$isVanillaCompiled() {
            return true;
        }

        @Override
        public int actinium$getVanillaDisplayList() {
            listReads++;
            return list;
        }

        @Override
        public void actinium$compileVanillaDisplayList(float scale) {
            throw new AssertionError("fixture geometry is already compiled");
        }
    }
}
