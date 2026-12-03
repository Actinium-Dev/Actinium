package com.gtnewhorizon.gtnhlib.util;

import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;

/**
 * Read-only integer set views that protect both primitive iterator accessors.
 */
public final class ReadOnlyIntSets {
    private ReadOnlyIntSets() {
    }

    /**
     * Keeps the delegate live; callers create a private copy when they need a snapshot.
     */
    public static IntSet view(IntSet delegate) {
        return new SetImpl(delegate);
    }

    private static final class SetImpl extends IntSets.UnmodifiableSet {
        private static final long serialVersionUID = 1L;

        private SetImpl(IntSet delegate) {
            super(delegate);
        }

        @Override
        public IntIterator intIterator() {
            return iterator();
        }
    }
}
