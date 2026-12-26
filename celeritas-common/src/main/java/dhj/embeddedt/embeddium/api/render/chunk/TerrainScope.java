package dhj.embeddedt.embeddium.api.render.chunk;

/** Releases state borrowed by a terrain operation, including on exceptional exits. */
@FunctionalInterface
public interface TerrainScope extends AutoCloseable {
    /** Close on the entering thread, except for output lifetimes returned by {@link TerrainJob#delivered}. */
    @Override
    void close();
}
