package com.gtnewhorizons.angelica.debugger.gpu;

import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Uses the selected backend so SDL cannot accidentally issue emulated timer queries. */
public final class BackendGpuQueryAccessImpl implements GpuQueryAccess {
    public Object context() { return RENDER_BACKEND.timestampContext(); }
    public int counterBits() { return RENDER_BACKEND.timestampCounterBits(); }
    public long currentTimestamp() { return RENDER_BACKEND.currentTimestamp(); }
    public int create() { return RENDER_BACKEND.genQueries(); }
    public void timestamp(int query) { RENDER_BACKEND.queryCounter(query, GL33.GL_TIMESTAMP); }
    public boolean available(int query) { return RENDER_BACKEND.getQueryObjecti(query, GL15.GL_QUERY_RESULT_AVAILABLE) != 0; }
    public long result(int query) { return RENDER_BACKEND.getQueryObjectui64(query, GL15.GL_QUERY_RESULT); }
    public void delete(int query) { RENDER_BACKEND.deleteQueries(query); }
}
