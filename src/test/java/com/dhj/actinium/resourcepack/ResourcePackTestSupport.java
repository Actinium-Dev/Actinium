package com.dhj.actinium.resourcepack;

import java.util.List;

import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourcePack;

/** Builds pack indexes for module tests without a running Minecraft client. */
public final class ResourcePackTestSupport {
    private ResourcePackTestSupport() {
    }

    public static ResourcePackIndex index(IResourceManager manager, List<IResourcePack> packs) {
        return new ResourcePackIndex(manager, packs, List.of());
    }
}
