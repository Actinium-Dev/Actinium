package dhj.embeddedt.embeddium.impl.render.chunk;

/** Free independent resources even if an earlier release fails. Preserve the first failure for the caller. */
public final class TerrainCleanup implements AutoCloseable {
    private Throwable first;

    /** Run immediately, deferring propagation until all remaining owners have been visited. */
    public void run(Runnable release) {
        try {
            release.run();
        } catch (RuntimeException | Error cause) {
            if (first == null) first = cause;
            else if (first != cause) first.addSuppressed(cause);
        }
    }

    @Override
    public void close() {
        var failure = first;
        first = null;
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
    }
}
