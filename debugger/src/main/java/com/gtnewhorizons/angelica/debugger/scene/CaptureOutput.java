package com.gtnewhorizons.angelica.debugger.scene;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/** Writes complete structured records and makes recording failures observable to the session. */
public interface CaptureOutput extends AutoCloseable {
    /** Identifies the destination shown to the user. */
    Path path();
    /** Writes one primitive-data record without retaining its supplied objects. */
    void append(Map<String, ?> record) throws IOException;
    /** Makes completed frame data available to readers. */
    void flush() throws IOException;
    /** Releases the writer even after a partial write. */
    @Override void close() throws IOException;
}
