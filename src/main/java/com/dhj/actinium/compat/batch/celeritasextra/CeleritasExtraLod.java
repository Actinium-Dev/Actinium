package com.dhj.actinium.compat.batch.celeritasextra;

import com.sumirelabs.celeritasextra.client.ItemFrameLodState;

/**
 * Isolates optional Celeritas Extra classes from ordinary item loading.
 */
final class CeleritasExtraLod {
    private CeleritasExtraLod() {
    }

    static boolean active() {
        return ItemFrameLodState.active;
    }

}
