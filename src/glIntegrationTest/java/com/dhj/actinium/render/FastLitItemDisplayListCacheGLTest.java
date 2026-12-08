package com.dhj.actinium.render;

import com.dhj.actinium.render.FastLitItemDisplayListCache.CacheKey;
import com.dhj.actinium.render.FastLitItemDisplayListCache.CachedDisplayList;
import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.recording.commands.DisplayListCommand;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FastLitItemDisplayListCacheGLTest extends GLStateManagerIntegrationFixture {
    private final IntList deleted = new IntArrayList();
    private final IBakedModel model = new SimpleBakedModel(List.of(), Map.of(), false, true, null,
        ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);

    @BeforeEach
    void setup() {
        installDefaultGlsmConfig();
        FastLitItemDisplayListCache.clear();
    }

    @AfterEach
    void clearCache() {
        FastLitItemDisplayListCache.clear();
    }

    private CacheKey key(int color) {
        return new CacheKey(model, new int[]{color});
    }

    private CachedDisplayList managed(Runnable deletion) {
        final int id = GLSMDraws.glGenLists(1);
        GLSMDraws.glNewList(id, GL11.GL_COMPILE);
        try {
            DisplayListManager.recordComplexCommand(new DisplayListCommand() {
                @Override
                public void execute() {
                    throw new AssertionError("A release-only list must not draw");
                }

                @Override
                public void delete() {
                    assertTrue(Thread.holdsLock(FastLitItemDisplayListCache.class));
                    deletion.run();
                }
            });
        } finally {
            GLSMDraws.glEndList();
        }
        return new CachedDisplayList(id, new ObjectArrayList<>());
    }

    @Test
    void managedListDeleteCanReenterTheCacheAndFailsBeforeTheNextDelete() {
        synchronized (FastLitItemDisplayListCache.class) {
            CacheKey firstKey = key(1), secondKey = key(2);
            CachedDisplayList first = managed(() -> {
                deleted.add(1);
                FastLitItemDisplayListCache.getCached(firstKey);
            });
            CachedDisplayList second = managed(() -> deleted.add(2));
            FastLitItemDisplayListCache.putCached(firstKey, first);
            FastLitItemDisplayListCache.putCached(secondKey, second);
            assertThrows(ConcurrentModificationException.class, FastLitItemDisplayListCache::clear);
            assertEquals(new IntArrayList(new int[]{1}), deleted);
            assertSame(first, FastLitItemDisplayListCache.getCached(firstKey));
            assertSame(second, FastLitItemDisplayListCache.getCached(secondKey));
            FastLitItemDisplayListCache.clear();
            assertEquals(new IntArrayList(new int[]{1, 2}), deleted);
            assertNull(FastLitItemDisplayListCache.getCached(firstKey));
            assertNull(FastLitItemDisplayListCache.getCached(secondKey));
        }
    }

    @Test
    void throwingManagedDeleteLeavesCachedEntriesAndPropagatesItsFailure() {
        synchronized (FastLitItemDisplayListCache.class) {
            CacheKey firstKey = key(1), secondKey = key(2);
            IllegalStateException failure = new IllegalStateException("managed delete failed");
            CachedDisplayList first = managed(() -> {
                deleted.add(1);
                throw failure;
            });
            CachedDisplayList second = managed(() -> deleted.add(2));
            FastLitItemDisplayListCache.putCached(firstKey, first);
            FastLitItemDisplayListCache.putCached(secondKey, second);
            assertSame(failure, assertThrows(IllegalStateException.class, FastLitItemDisplayListCache::clear));
            assertEquals(new IntArrayList(new int[]{1}), deleted);
            assertSame(first, FastLitItemDisplayListCache.getCached(firstKey));
            assertSame(second, FastLitItemDisplayListCache.getCached(secondKey));
            FastLitItemDisplayListCache.clear();
            assertEquals(new IntArrayList(new int[]{1, 2}), deleted);
        }
    }

    @Test
    void normalClearHandlesZeroSingleAndMultipleListsInAccessOrder() {
        synchronized (FastLitItemDisplayListCache.class) {
            FastLitItemDisplayListCache.clear();
            assertEquals(new IntArrayList(new int[]{}), deleted);
            FastLitItemDisplayListCache.putCached(key(1), managed(() -> deleted.add(1)));
            FastLitItemDisplayListCache.clear();
            assertEquals(new IntArrayList(new int[]{1}), deleted);
            deleted.clear();
            CacheKey first = key(1), second = key(2), third = key(3);
            FastLitItemDisplayListCache.putCached(first, managed(() -> deleted.add(1)));
            FastLitItemDisplayListCache.putCached(second, managed(() -> deleted.add(2)));
            FastLitItemDisplayListCache.putCached(third, managed(() -> deleted.add(3)));
            FastLitItemDisplayListCache.getCached(first);
            FastLitItemDisplayListCache.clear();
            assertEquals(new IntArrayList(new int[]{2, 3, 1}), deleted);
        }
    }

    @Test
    void accessOrderChangeInTheFinalDeleteNeedsNoFurtherIteratorCheck() {
        synchronized (FastLitItemDisplayListCache.class) {
            CacheKey first = key(1), second = key(2);
            FastLitItemDisplayListCache.putCached(first, managed(() -> deleted.add(1)));
            FastLitItemDisplayListCache.putCached(second, managed(() -> {
                deleted.add(2);
                FastLitItemDisplayListCache.getCached(first);
            }));
            FastLitItemDisplayListCache.clear();
            assertEquals(new IntArrayList(new int[]{1, 2}), deleted);
            assertNull(FastLitItemDisplayListCache.getCached(first));
        }
    }
}
