package dhj.embeddedt.embeddium.api.render.chunk;

import dhj.embeddedt.embeddium.impl.render.chunk.map.ChunkStatus;

/**
 * An exclusive registration for the terrain columns of one client world.
 * The client-world thread owns the registration and its source.
 */
public interface TerrainColumns extends AutoCloseable {
    /** The column has its own block data. */
    int FLAG_HAS_BLOCK_DATA = ChunkStatus.FLAG_HAS_BLOCK_DATA;

    /** The column has its own light data. */
    int FLAG_HAS_LIGHT_DATA = ChunkStatus.FLAG_HAS_LIGHT_DATA;

    /** The column has both inputs required to become a render center. */
    int FLAG_ALL = FLAG_HAS_BLOCK_DATA | FLAG_HAS_LIGHT_DATA;

    /**
     * Replaces the column's registration if {@code expected} is the current generation by
     * reference identity. A null {@code expected} matches an unregistered coordinate.
     * Use a distinct generation object for each lifetime of a column. Pass a null
     * {@code generation} with zero flags to remove the registration.
     *
     * @param flags the complete set of block and light flags for the new registration
     * @return whether the registration matched and the operation succeeded, including an
     *         unchanged registration. A stale generation or closed registration returns false.
     */
    boolean replace(int x, int z, Object expected, Object generation, int flags);

    /**
     * Rechecks readiness for centers that can use this coordinate as a neighbor.
     * Call after the result of {@link Source#supplies(int, int, int, int)} changes for this
     * neighbor. Calls after closing the registration have no effect.
     */
    void inputChanged(int x, int z);

    /**
     * Releases the registration and queues removals for its ready columns. The world's
     * ordinary column events and reconciliation resume after the first call.
     */
    @Override
    void close();

    /** Supplies authoritative registrations and optional inputs at the terrain boundary. */
    interface Source {
        /**
         * Republishes missing or changed registrations and removes stale ones when the
         * client world reconciles its loaded columns.
         */
        void reconcile();

        /**
         * Indicates whether the specified neighbor supplies the inputs required by this
         * render center. This query runs only for neighbors without both registered flags.
         * The render center must always supply both of its own flags.
         * Implementations must leave the tracker's state unchanged during the query.
         */
        default boolean supplies(int centerX, int centerZ, int neighborX, int neighborZ) {
            return false;
        }

        /**
         * Keep a ready render center when its neighbors lose inputs, while the center's own
         * generation and both flags remain present. Initial readiness and later center
         * generations still require all neighbor inputs. Sampled when the source is installed.
         */
        default boolean retainReadyCenter() {
            return false;
        }
    }
}
