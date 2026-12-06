package com.dhj.actinium.render;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import org.junit.jupiter.api.Test;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EndPortalBlockEntityIdScopeTest {
    @Test
    void notifiesNeutralIdBeforeDrawAndRestoresPortalIdAfterward() {
        int[] currentId = {5025};
        IntList notifications = new IntArrayList();

        EndPortalBlockEntityIdScope.run(
            () -> currentId[0],
            id -> {
                currentId[0] = id;
                notifications.add(id);
            },
            () -> assertEquals(0, currentId[0])
        );

        assertEquals(new IntArrayList(new int[]{0, 5025}), notifications);
        assertEquals(5025, currentId[0]);
    }

    @Test
    void restoresPortalIdWhenDrawFails() {
        int[] currentId = {9000};
        IntList notifications = new IntArrayList();

        assertThrows(IllegalStateException.class, () -> EndPortalBlockEntityIdScope.run(
            () -> currentId[0],
            id -> {
                currentId[0] = id;
                notifications.add(id);
            },
            () -> {
                throw new IllegalStateException("draw failed");
            }
        ));

        assertEquals(new IntArrayList(new int[]{0, 9000}), notifications);
        assertEquals(9000, currentId[0]);
    }

    @Test
    void restoresPortalIdWhenNeutralIdNotificationFailsAfterAssignment() {
        int[] currentId = {119};
        IntList notifications = new IntArrayList();

        assertThrows(IllegalStateException.class, () -> EndPortalBlockEntityIdScope.run(
            () -> currentId[0],
            id -> {
                currentId[0] = id;
                notifications.add(id);
                if (id == 0) {
                    throw new IllegalStateException("neutral notification failed");
                }
            },
            () -> {
                throw new AssertionError("draw must not run after a notification failure");
            }
        ));

        assertEquals(new IntArrayList(new int[]{0, 119}), notifications);
        assertEquals(119, currentId[0]);
    }
}
