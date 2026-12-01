package com.dhj.actinium.mixinterface.vintage.core;

/** Tracks replacement and removal of live player information in one connection. */
public interface PlayerInfoRevision {
    /** Returns the revision needed to validate a previously resolved player-info reference. */
    long actinium$getPlayerInfoRevision();
}
