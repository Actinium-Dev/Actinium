package com.dhj.actinium.mixinterface.features.events;

/** Exposes the bus identity and lifecycle needed to query its current event listeners. */
public interface EventBusAccess {
    /** Selects this bus's listener array without assuming a global bus ID. */
    int actinium$getBusId();

    /** Prevents querying listener storage after the bus has released it. */
    boolean actinium$isShutdown();
}
