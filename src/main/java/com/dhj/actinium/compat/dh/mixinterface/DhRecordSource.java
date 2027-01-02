package com.dhj.actinium.compat.dh.mixinterface;

/** Carries the terrain section across DH's asynchronous VBO upload. */
public interface DhRecordSource {
    /** Supplies the packed section position before the render thread receives the data. */
    void actinium$setRecordSection(long pos);
}
