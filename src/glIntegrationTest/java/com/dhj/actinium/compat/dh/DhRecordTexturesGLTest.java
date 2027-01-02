package com.dhj.actinium.compat.dh;

import com.gtnewhorizons.angelica.debugger.cpu.JgdtCpuProfileOutputImpl;
import com.gtnewhorizons.angelica.debugger.cpu.JgdtRenderProfilerImpl;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileGauge;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DhRecordTexturesGLTest extends GLStateManagerIntegrationFixture {
    private static final int TEXEL_BYTES = 4 * Short.BYTES;

    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("DhRecordTexturesGLTest");
        RenderProfiling.install(new JgdtRenderProfilerImpl(() -> true, System::nanoTime, new JgdtCpuProfileOutputImpl()));
    }

    @Test
    void countsBackendBindsAndClearsUsageWhenTheWorldCloses() {
        long section = DhSectionPos.encode((byte) 7, 1, 2);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE4);
        try {
            int page = DhRecordTextures.upload(1, section, records(4, 5), false);
            int samePage = DhRecordTextures.upload(2, section, records(8, 9), false);
            DhRecordTextures.bind(GL11.GL_TEXTURE_2D, page);
            DhRecordTextures.bind(GL11.GL_TEXTURE_2D, samePage);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            DhRecordTextures.bind(GL11.GL_TEXTURE_2D, page);
            DhRecordTextures.endPass();
            var sample = RenderProfiling.snapshot();
            assertEquals(3L, sample.counters().get(ProfileCounter.DH_RECORD_DRAWS));
            assertEquals(2L, sample.counters().get(ProfileCounter.DH_RECORD_BINDS));
            assertEquals(0L, sample.counters().get(ProfileCounter.DH_RECORD_PAGE_CHANGES));
            assertEquals(12L, sample.gauges().get(ProfileGauge.DH_RECORD_USED_TEXELS));
        } finally {
            DhRecordTextures.release(1);
            DhRecordTextures.release(2);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        }
        var gauges = RenderProfiling.snapshot().gauges();
        assertEquals(0L, gauges.get(ProfileGauge.DH_RECORD_PAGES));
        assertEquals(0L, gauges.get(ProfileGauge.DH_RECORD_USED_TEXELS));
        assertEquals(0L, gauges.get(ProfileGauge.DH_RECORD_CAPACITY_TEXELS));
    }

    @Test
    void reusingAShortRangeAcrossRowsPreservesAdjacentChunkedUploads() {
        long section = DhSectionPos.encode((byte) 8, -2, 1);
        int caller = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, caller);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 8);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 1);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 2);
        try {
            ByteBuffer left = records(DhRecordPages.WIDTH - 4, 11);
            ByteBuffer right = records(DhRecordPages.WIDTH * 34 + 8, 23);
            ByteBuffer replacement = records(8, 47);
            int page = DhRecordTextures.upload(1, section, left, false);
            assertEquals(page, DhRecordTextures.upload(2, section, records(8, 31), false));
            int gap = DhRecordTextures.baseVertex(2);
            assertEquals(left.remaining(), gap * TEXEL_BYTES);
            int start = right.position();
            int end = right.limit();
            assertEquals(page, DhRecordTextures.upload(3, section, right, true));
            assertEquals(left.remaining() + replacement.remaining(), DhRecordTextures.baseVertex(3) * TEXEL_BYTES);
            assertEquals(start, right.position());
            assertEquals(end, right.limit());
            DhRecordTextures.release(2);
            assertEquals(page, DhRecordTextures.upload(2, section, replacement, false));
            assertEquals(gap, DhRecordTextures.baseVertex(2));
            assertEquals(caller, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(caller, GLSMTextures.getBoundTextureForServerState());
            assertEquals(8, GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT));
            assertEquals(1, GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS));
            assertEquals(2, GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS));

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, page);
            int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            ByteBuffer pixels = BufferUtils.createByteBuffer(DhRecordPages.WIDTH * height * TEXEL_BYTES);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, pixels);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertEquals(left, pixels.slice(0, left.remaining()));
            assertEquals(replacement, pixels.slice(left.remaining(), replacement.remaining()));
            assertEquals(right, pixels.slice(left.remaining() + replacement.remaining(), right.remaining()));
        } finally {
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            for (int id = 1; id <= 3; id++) DhRecordTextures.release(id);
            GLSMTextures.glDeleteTextures(caller);
        }
    }

    private static ByteBuffer records(int texels, int seed) {
        ByteBuffer data = BufferUtils.createByteBuffer((texels + 2) * TEXEL_BYTES);
        for (int i = 0; i < texels; i++) data.putLong((i + 1) * TEXEL_BYTES, ((long) seed << 32) | i);
        return data.position(TEXEL_BYTES).limit(data.capacity() - TEXEL_BYTES);
    }
}
