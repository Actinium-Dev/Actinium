package net.coderbot.batchedentityrendering.impl.ordering;

import com.gtnewhorizons.angelica.compat.mojang.RenderLayer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import net.coderbot.batchedentityrendering.impl.TransparencyType;

import java.util.EnumMap;
import java.util.List;
import java.util.Set;

public class TranslucencyRenderOrderManager implements RenderOrderManager {
    private final EnumMap<TransparencyType, Set<RenderLayer>> renderTypes;

    public TranslucencyRenderOrderManager() {
        renderTypes = new EnumMap<>(TransparencyType.class);

        for (TransparencyType type : TransparencyType.VALUES) {
            renderTypes.put(type, new ObjectLinkedOpenHashSet<>());
        }
    }

    public void begin(RenderLayer type) {
        renderTypes.get(type.getTransparencyType()).add(type);
    }

    public void startGroup() {
        // no-op
    }

    public boolean maybeStartGroup() {
        // no-op
        return false;
    }

    public void endGroup() {
        // no-op
    }

    @Override
    public void reset() {
        renderTypes.forEach((type, set) -> {
            set.clear();
        });
    }

    public Iterable<RenderLayer> getRenderOrder() {
        int layerCount = 0;

        for (Set<RenderLayer> set : renderTypes.values()) {
            layerCount += set.size();
        }

        List<RenderLayer> allRenderTypes = new ObjectArrayList<>(layerCount);

        for (Set<RenderLayer> set : renderTypes.values()) {
            allRenderTypes.addAll(set);
        }

        return allRenderTypes;
    }
}
