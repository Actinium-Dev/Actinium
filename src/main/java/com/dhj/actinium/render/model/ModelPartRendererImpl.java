package com.dhj.actinium.render.model;

import com.dhj.actinium.compat.gibbed.ActiniumModelRenderer;
import com.dhj.actinium.render.world.DynamicMotion;
import com.dhj.actinium.resourcepack.cem.CemDraw;
import com.dhj.actinium.resourcepack.cem.ResourcePackModels;
import com.dhj.actinium.resourcepack.entity.IndependentEmissiveDraw;
import com.dhj.actinium.resourcepack.entity.ResourcePackEntities;
import com.dhj.actinium.config.ActiniumRuntimeOptions;
import com.dhj.actinium.mixinterface.features.iris.ModelBoxAccess;
import com.dhj.actinium.mixinterface.features.iris.ModelPartAccess;
import com.dhj.actinium.mixinterface.features.iris.TexturedQuadAccess;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.List;

final class ModelPartRendererImpl implements ModelPartRenderer {
    private static Matrix4f[] poses = createPoses(16);
    private static int poseDepth;
    private static final FloatBuffer matrixBuffer = BufferUtils.createFloatBuffer(16);

    private final ModelRenderer part;
    private int displayList;
    private int displayListScaleBits;
    private boolean rendered;

    ModelPartRendererImpl(ModelRenderer part) {
        this.part = part;
    }

    @Override
    public void render(float scale) {
        renderEntry(scale, false, false);
    }

    @Override
    public void renderWithRotation(float scale) {
        renderEntry(scale, true, false);
    }

    @Override
    public void renderGibbed(float scale, boolean single) {
        renderEntry(scale, single, true);
    }

    private void renderEntry(float scale, boolean single, boolean gibbed) {
        if (part.isHidden || !part.showModel) return;
        if (!gibbed && CemDraw.render(part, scale, single)) return;
        final boolean batching = !IndependentEmissiveDraw.active()
            && ModelPartBatcher.isBatchingActive() && BatchEligibility.batchingAllowed();
        if (batching && !DisplayListManager.isRecording()) {
            final GLContextState ctx = GLStateManager.ctx();
            if (ctx.matrixMode.getMode() == GL11.GL_MODELVIEW) {
                final ModelPoseBatch local = ModelPartBatcher.INSTANCE.localPoseBatch(ctx);
                if (local != null) {
                    renderLocalPose(scale, local, -1, local.addRoot(ctx.modelViewMatrix, ctx, ctx.mvGeneration), single, gibbed);
                } else renderPose(scale, ctx.modelViewMatrix, single, gibbed, ctx);
                return;
            }
        }
        renderLegacy(scale, single, gibbed, batching);
    }

    @Override
    public void renderLocalPose(float scale, ModelPoseBatch local, int parent, int root, boolean single, boolean gibbed) {
        if (part.isHidden || !part.showModel) return;
        final int node = local.addNode(part, scale, single, parent, root);
        rendered = true;
        Matrix4f cpuPose = null;
        try {
            if (!part.cubeList.isEmpty() && DynamicMotion.tracking()) {
                cpuPose = reservePose();
                local.pose(node, cpuPose);
                DynamicMotion.model(part, scale, cpuPose);
            }
            if (!part.cubeList.isEmpty() && !ModelPartBatcher.partDrawLocal(part, scale, local, node)) {
                if (cpuPose == null) {
                    cpuPose = reservePose();
                    local.pose(node, cpuPose);
                }
                if (!ModelPartBatcher.partDraw(part, scale, null, cpuPose)) {
                    GLSMMatrices.glPushMatrix();
                    try {
                        loadPose(cpuPose);
                        drawGeometry(scale, gibbed);
                    } finally {
                        GLSMMatrices.glPopMatrix();
                    }
                }
            }
            if (single || part.childModels == null) return;
            for (int index = 0; index < part.childModels.size(); index++) {
                final ModelRenderer child = part.childModels.get(index);
                if (child.getClass() == ModelRenderer.class && ResourcePackModels.part(child) == null) {
                    ((ModelPartAccess) child).actinium$modelPartRenderer().renderLocalPose(scale, local, node, root, false, gibbed);
                } else {
                    if (cpuPose == null) {
                        cpuPose = reservePose();
                        local.pose(node, cpuPose);
                    }
                    GLSMMatrices.glPushMatrix();
                    try {
                        loadPose(cpuPose);
                        if (gibbed) ((ActiniumModelRenderer) child).actinium$renderGibbedModel(scale);
                        else child.render(scale);
                    } finally {
                        GLSMMatrices.glPopMatrix();
                    }
                }
            }
        } finally {
            if (cpuPose != null) poseDepth--;
        }
    }

    @Override
    public void renderPose(float scale, Matrix4fc parentPose, boolean single, boolean gibbed) {
        renderPose(scale, parentPose, single, gibbed, null);
    }

    private void renderPose(float scale, Matrix4fc parentPose, boolean single, boolean gibbed, GLContextState context) {
        if (part.isHidden || !part.showModel) return;
        final Matrix4f pose = reservePose();
        try {
            ModelPartPose.compose(parentPose, pose, part, scale, single);
            rendered = true;
            DynamicMotion.model(part, scale, pose);
            if (!part.cubeList.isEmpty() && !ModelPartBatcher.partDraw(part, scale, null, pose, context)) {
                GLSMMatrices.glPushMatrix();
                try {
                    loadPose(pose);
                    drawGeometry(scale, gibbed);
                } finally {
                    GLSMMatrices.glPopMatrix();
                }
            }
            if (!single) renderChildren(scale, pose, gibbed);
        } finally {
            poseDepth--;
        }
    }

    private void renderChildren(float scale, Matrix4fc parentPose, boolean gibbed) {
        final List<ModelRenderer> children = part.childModels;
        if (children == null) return;
        for (int i = 0; i < children.size(); i++) {
            final ModelRenderer child = children.get(i);
            if (child.getClass() == ModelRenderer.class && ResourcePackModels.part(child) == null) {
                ((ModelPartAccess) child).actinium$modelPartRenderer().renderPose(scale, parentPose, false, gibbed);
            } else {
                GLSMMatrices.glPushMatrix();
                try {
                    loadPose(parentPose);
                    if (gibbed) ((ActiniumModelRenderer) child).actinium$renderGibbedModel(scale);
                    else child.render(scale);
                } finally {
                    GLSMMatrices.glPopMatrix();
                }
            }
        }
    }

    private void renderLegacy(float scale, boolean single, boolean gibbed, boolean batching) {
        if (!single) GLSMMatrices.glTranslatef(part.offsetX, part.offsetY, part.offsetZ);
        final boolean pushed = single || part.rotateAngleX != 0 || part.rotateAngleY != 0 || part.rotateAngleZ != 0;
        if (pushed) GLSMMatrices.glPushMatrix();
        try {
            GLSMMatrices.glTranslatef(part.rotationPointX * scale, part.rotationPointY * scale, part.rotationPointZ * scale);
            if (single) {
                rotate(part.rotateAngleY, 0, 1, 0);
                rotate(part.rotateAngleX, 1, 0, 0);
                rotate(part.rotateAngleZ, 0, 0, 1);
            } else {
                rotate(part.rotateAngleZ, 0, 0, 1);
                rotate(part.rotateAngleY, 0, 1, 0);
                rotate(part.rotateAngleX, 1, 0, 0);
            }
            rendered = true;
            if (DynamicMotion.tracking()) DynamicMotion.model(part, scale, GLStateManager.ctx().modelViewMatrix);
            if (!part.cubeList.isEmpty()
                && (!batching || !ModelPartBatcher.partDraw(part, scale, null))) {
                drawGeometry(scale, gibbed);
            }
            if (!single && part.childModels != null) {
                for (int i = 0; i < part.childModels.size(); i++) {
                    final ModelRenderer child = part.childModels.get(i);
                    if (gibbed) ((ActiniumModelRenderer) child).actinium$renderGibbedModel(scale);
                    else child.render(scale);
                }
            }
        } finally {
            if (pushed) GLSMMatrices.glPopMatrix();
            else GLSMMatrices.glTranslatef(-part.rotationPointX * scale, -part.rotationPointY * scale, -part.rotationPointZ * scale);
            if (!single) GLSMMatrices.glTranslatef(-part.offsetX, -part.offsetY, -part.offsetZ);
        }
    }

    private static void rotate(float radians, float x, float y, float z) {
        if (radians != 0) GLSMMatrices.glRotatef(radians * (180.0F / (float) Math.PI), x, y, z);
    }

    private void drawGeometry(float scale, boolean gibbed) {
        final long drawsBefore = GLSMDraws.drawCalls;
        boolean isolated = false;
        try {
            final boolean batchQuads = ActiniumRuntimeOptions.useModelRendererBatching();
            if (!gibbed && (!batchQuads || IrisApi.getInstance().isShaderPackInUse())) {
                final ModelPartAccess access = (ModelPartAccess) part;
                if (!access.actinium$isVanillaCompiled()) access.actinium$compileVanillaDisplayList(scale);
                IndependentEmissiveDraw.callList(access.actinium$getVanillaDisplayList());
                return;
            }
            if (batchQuads) {
                final var color = GLStateManager.getColor();
                GLSMCurrentAttribs.glColor4f(color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha());
            }
            if (!gibbed && batchQuads && ActiniumRuntimeOptions.useModelRendererDisplayLists()) {
                final int scaleBits = Float.floatToIntBits(scale);
                if (displayList != 0 && displayListScaleBits != scaleBits) resetDisplayList();
                if (displayList == 0) {
                    compileDisplayList(scale, scaleBits);
                } else if (ModelPartBatcher.isBatchingActive() && !ModelPartBatcher.INSTANCE.entitiesActive()
                    && IndependentEmissiveDraw.active() && ResourcePackEntities.renderingTile()) {
                    // Only our compiled geometry is known to be free of foreign draws. The
                    // companion flushes earlier parts before drawing its base and overlay.
                    BatchEligibility.beginIsolated(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls);
                    isolated = true;
                }
                IndependentEmissiveDraw.callList(displayList);
                return;
            }
            if (!gibbed) resetDisplayList();
            final Tessellator tessellator = Tessellator.getInstance();
            final BufferBuilder buffer = tessellator.getBuffer();
            if (batchQuads) {
                appendGeometry(buffer, scale);
                tessellator.draw();
            } else {
                for (int i = 0; i < part.cubeList.size(); i++) part.cubeList.get(i).render(buffer, scale);
            }
        } finally {
            try {
                BatchEligibility.onPartFallback(drawsBefore, GLSMDraws.drawCalls);
            } finally {
                if (isolated) BatchEligibility.endIsolated(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls);
            }
        }
    }

    private void compileDisplayList(float scale, int scaleBits) {
        final int list = GLSMDraws.glGenLists(1);
        if (list == 0) throw new IllegalStateException("glGenLists returned 0 while compiling a ModelRenderer display list");
        GLSMDraws.glNewList(list, GL11.GL_COMPILE);
        try {
            appendGeometry(Tessellator.getInstance().getBuffer(), scale);
            Tessellator.getInstance().draw();
        } finally {
            GLSMDraws.glEndList();
        }
        displayList = list;
        displayListScaleBits = scaleBits;
    }

    private void appendGeometry(BufferBuilder buffer, float scale) {
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.OLDMODEL_POSITION_TEX_NORMAL);
        for (int i = 0; i < part.cubeList.size(); i++) {
            final ModelBox box = part.cubeList.get(i);
            for (TexturedQuad quad : ((ModelBoxAccess) box).actinium$getQuadList()) appendQuad(buffer, quad, scale);
        }
    }

    private static void appendQuad(BufferBuilder buffer, TexturedQuad quad, float scale) {
        final var a = quad.vertexPositions[0].vector3D;
        final var b = quad.vertexPositions[1].vector3D;
        final var c = quad.vertexPositions[2].vector3D;
        final double ax = a.x - b.x, ay = a.y - b.y, az = a.z - b.z;
        final double bx = c.x - b.x, by = c.y - b.y, bz = c.z - b.z;
        double nx = by * az - bz * ay, ny = bz * ax - bx * az, nz = bx * ay - by * ax;
        final double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (length < 1.0E-4) {
            nx = ny = nz = 0;
        } else {
            final double direction = ((TexturedQuadAccess) quad).actinium$isInvertNormal() ? -1.0 / length : 1.0 / length;
            nx *= direction;
            ny *= direction;
            nz *= direction;
        }
        for (int i = 0; i < quad.nVertices; i++) {
            final PositionTextureVertex vertex = quad.vertexPositions[i];
            buffer.pos(vertex.vector3D.x * scale, vertex.vector3D.y * scale, vertex.vector3D.z * scale)
                .tex(vertex.texturePositionX, vertex.texturePositionY)
                .normal((float) nx, (float) ny, (float) nz).endVertex();
        }
    }

    @Override
    public void resetDisplayList() {
        if (displayList > 0) GLSMDraws.glDeleteLists(displayList, 1);
        displayList = 0;
        displayListScaleBits = 0;
    }

    @Override
    public void markRenderedModel() { rendered = true; }

    @Override
    public boolean hasRenderedModel() {
        return rendered;
    }

    private static Matrix4f[] createPoses(int count) {
        final Matrix4f[] result = new Matrix4f[count];
        for (int i = 0; i < count; i++) result[i] = new Matrix4f();
        return result;
    }

    private static Matrix4f reservePose() {
        if (poseDepth == poses.length) {
            final int previous = poses.length;
            poses = Arrays.copyOf(poses, previous * 2);
            for (int i = previous; i < poses.length; i++) poses[i] = new Matrix4f();
        }
        return poses[poseDepth++];
    }

    private static void loadPose(Matrix4fc pose) {
        pose.get(matrixBuffer);
        GLSMMatrices.glLoadMatrix(matrixBuffer);
    }
}
