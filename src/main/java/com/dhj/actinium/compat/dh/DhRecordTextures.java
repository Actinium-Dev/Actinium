package com.dhj.actinium.compat.dh;

import com.dhj.actinium.compat.dh.DhRecordPages.Slice;
import com.dhj.actinium.compat.dh.mixinterface.DhRecordSource;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileGauge;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainVertexFormat;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.AbstractDhApiRenderDefinition;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.objects.IDhApiVertexBufferWrapper;
import com.seibel.distanthorizons.common.render.openGl.GlDhRenderApiDefinition;
import com.seibel.distanthorizons.core.jar.EPlatform;
import com.seibel.distanthorizons.lwjgl.ILWJGLService;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.nio.ByteBuffer;

import static com.dhj.actinium.compat.dh.DhRecordPages.WIDTH;

/** Shared RGBA16 terrain records owned by DH's render-thread buffer ids. */
public final class DhRecordTextures {
    private static final int TEXEL_BYTES = 4 * Short.BYTES;
    private static final int CHUNK_BYTES = 256 * 1024;
    private static final DhRecordPages PAGES = new DhRecordPages(DhRecordTextures::create, GLSMTextures::glDeleteTextures);
    private static final Int2ObjectOpenHashMap<Slice> SLICES = new Int2ObjectOpenHashMap<>();
    private static int draws, binds, changes, lastTexture;

    private DhRecordTextures() {}

    public static void markSections(AbstractDhApiRenderDefinition definition, IDhApiVertexBufferWrapper[] wrappers, long pos) {
        if (wrappers.length == 0 || definition.getClass() != GlDhRenderApiDefinition.class
            || definition.getTerrainVertexFormat() != EDhApiTerrainVertexFormat.INDEXED_POS_TEXTURE_SIZE_COLORS_OFFSET_BLOCK_MATERIAL_META
            || !RenderSystem.vertexIdIncludesBaseVertex()
            || RenderSystem.isOpenGL() && (RenderSystem.isGLES() || !GLStateManager.capabilities.OpenGL32)) return;
        for (IDhApiVertexBufferWrapper wrapper : wrappers) {
            if (wrapper instanceof DhRecordSource source) source.actinium$setRecordSection(pos);
        }
    }

    public static boolean needsChunking(int bytes) {
        return bytes > CHUNK_BYTES && EPlatform.get() == EPlatform.MACOS;
    }

    private static int create(int height) {
        int texture = GLSMTextures.glGenTextures();
        if (texture == 0) throw new IllegalStateException("Failed to allocate DH record texture");
        try {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA16, WIDTH, height, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, (ByteBuffer) null);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            return texture;
        } catch (RuntimeException | Error failure) {
            GLSMTextures.glDeleteTextures(texture);
            throw failure;
        }
    }

    public static int upload(int buffer, long pos, ByteBuffer data, boolean chunked) {
        if (buffer == 0 || data.remaining() % TEXEL_BYTES != 0) throw new IllegalArgumentException("Invalid DH record upload");
        int previous = GLSMTextures.getBoundTextureForServerState();
        GLSMTextures.forcePixelUnpackState(PixelStoreState.DEFAULT);
        Slice next;
        try {
            next = PAGES.allocate(data.remaining() / TEXEL_BYTES, pos);
            try {
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, next.texture());
                write(next.firstTexel(), data.duplicate(), chunked);
            } catch (RuntimeException | Error failure) {
                PAGES.release(next);
                throw failure;
            }
        } finally {
            GLSMTextures.restorePixelUnpackState(PixelStoreState.DEFAULT);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        }
        Slice old = SLICES.put(buffer, next);
        if (old != null) PAGES.release(old);
        return next.texture();
    }

    private static void write(int texel, ByteBuffer data, boolean chunked) {
        int end = data.limit();
        while (data.position() < end) {
            int x = texel % WIDTH;
            int remaining = (end - data.position()) / TEXEL_BYTES;
            int width = Math.min(WIDTH - x, remaining);
            int rows = width == WIDTH ? remaining / WIDTH : 1;
            if (chunked) rows = Math.min(rows, CHUNK_BYTES / (WIDTH * TEXEL_BYTES));
            int count = width * rows;
            data.limit(data.position() + count * TEXEL_BYTES);
            GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, texel / WIDTH, width, rows,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, data);
            texel += count;
            data.position(data.limit());
            if (chunked && end - data.position() >= WIDTH * TEXEL_BYTES) GLSMDraws.glFlush();
        }
    }

    public static void release(int buffer) {
        Slice old = SLICES.remove(buffer);
        if (old == null) return;
        PAGES.release(old);
        if (SLICES.isEmpty()) RenderProfiling.removeGaugeOwner(PAGES);
    }

    static int baseVertex(int buffer) {
        Slice slice = SLICES.get(buffer);
        return slice == null ? 0 : slice.firstTexel();
    }

    public static void bind(int target, int texture) {
        boolean bound = GLSMTextures.bindTextureIfChanged(target, texture);
        if (!RenderProfiling.isEnabled()) return;
        draws++;
        if (bound) binds++;
        if (lastTexture != 0 && lastTexture != texture) changes++;
        lastTexture = texture;
    }

    public static void draw(ILWJGLService gl, int mode, int count, int type, int indices, int buffer) {
        // DH decodes the corner from the low two vertex bits and fetches four texels per quad.
        int first = baseVertex(buffer);
        if (first == 0) gl.glDrawElements(mode, count, type, indices);
        else GLSMDraws.glDrawElementsBaseVertex(mode, count, type, indices, first);
    }

    public static void endPass() {
        if (RenderProfiling.isEnabled()) {
            RenderProfiling.add(ProfileCounter.DH_RECORD_DRAWS, draws);
            RenderProfiling.add(ProfileCounter.DH_RECORD_BINDS, binds);
            RenderProfiling.add(ProfileCounter.DH_RECORD_PAGE_CHANGES, changes);
            RenderProfiling.set(ProfileGauge.DH_RECORD_PAGES, PAGES, PAGES.pageCount());
            RenderProfiling.set(ProfileGauge.DH_RECORD_USED_TEXELS, PAGES, PAGES.usedTexels());
            RenderProfiling.set(ProfileGauge.DH_RECORD_CAPACITY_TEXELS, PAGES, PAGES.capacityTexels());
        }
        draws = binds = changes = lastTexture = 0;
    }
}
