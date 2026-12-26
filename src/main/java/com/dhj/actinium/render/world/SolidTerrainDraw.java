package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.terrain.SolidTerrainPass;
import com.dhj.actinium.api.render.terrain.SolidTerrainPass.Attachment;
import com.dhj.actinium.api.render.terrain.SolidTerrainPass.ColorAttachment;
import com.dhj.actinium.api.render.upscaling.SolidTerrainSession;
import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import net.coderbot.iris.celeritas.CeleritasTerrainPipeline.PassInfo;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Keeps the addon's bindings active across the terrain draw and restores the original state on exit. */
public final class SolidTerrainDraw {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/WorldRendering");

    private final SolidTerrainSession session;
    private final SolidTerrainPass pass;
    private final WorldFramebufferState state;

    private SolidTerrainDraw(SolidTerrainSession session, SolidTerrainPass pass, WorldFramebufferState state) {
        this.session = session;
        this.pass = pass;
        this.state = state;
    }

    static @Nullable SolidTerrainDraw begin(SolidTerrainSession session, String shaderPack, PassInfo info) {
        GlFramebuffer framebuffer = info.framebuffer();
        if (framebuffer == null || framebuffer.getId() != GLSMFramebuffer.getDrawFramebuffer()) return null;

        WorldFramebufferState state = new WorldFramebufferState();
        boolean accepted = false;
        try {
            List<ColorAttachment> colors = new ArrayList<>(info.colorAttachmentCount());
            for (int slot = 0; slot < info.colorAttachmentCount(); slot++) {
                colors.add(new ColorAttachment(info.colorTargetIndex(slot), attachment(framebuffer.getColorAttachment(slot))));
            }
            SolidTerrainPass pass = new SolidTerrainPass(shaderPack, info.sourceName(), framebuffer.getId(), colors,
                attachment(framebuffer.getDepthAttachment()));
            SolidTerrainDraw draw = new SolidTerrainDraw(session, pass, state);
            accepted = session.beforeSolid(pass);
            return accepted ? draw : null;
        } catch (RuntimeException | Error failure) {
            WorldFrameDispatch.propagateFatal(failure);
            LOGGER.error("Failed to prepare solid terrain for {}", shaderPack, failure);
            return null;
        } finally {
            if (!accepted) state.close();
        }
    }

    private static Attachment attachment(int texture) {
        if (texture == 0) {
            throw new IllegalStateException("Missing texture attachment on the solid terrain framebuffer");
        }
        TextureInfo info = TextureInfoCache.INSTANCE.getInfo(texture);
        return new Attachment(texture, info.getResolvedInternalFormat(), new RenderSize(info.getWidth(), info.getHeight()));
    }

    /** Call from finally so a fatal callback error takes precedence over a failed draw. */
    public void finish(boolean completed) {
        try {
            session.afterSolid(pass, completed);
        } catch (RuntimeException | Error failure) {
            WorldFrameDispatch.propagateFatal(failure);
            LOGGER.error("Failed to finish solid terrain for {}", pass.shaderPack(), failure);
        } finally {
            state.close();
        }
    }
}
