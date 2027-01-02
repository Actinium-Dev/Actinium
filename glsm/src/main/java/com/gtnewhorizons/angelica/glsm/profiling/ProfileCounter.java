package com.gtnewhorizons.angelica.glsm.profiling;

/** Cumulative work quantities; consumers compute deltas from independent snapshots. */
public enum ProfileCounter {
    CHUNK_JOBS_SUBMITTED, CHUNK_JOBS_COMPLETED, CHUNK_JOBS_FAILED, CHUNK_JOBS_CANCELLED,
    CHUNK_UPLOAD_BYTES, CHUNK_UPLOAD_SECTIONS,
    DH_RECORD_DRAWS, DH_RECORD_BINDS, DH_RECORD_PAGE_CHANGES,
    TESR_MESH_CACHE_HITS, TESR_MESH_CACHE_MISSES
}
