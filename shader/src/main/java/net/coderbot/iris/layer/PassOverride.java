package net.coderbot.iris.layer;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.gbuffer_overrides.matching.RenderCondition;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.pipeline.WorldRenderingPhase;

import java.util.Locale;
import java.util.Objects;

public final class PassOverride {

    public static final PassOverride NONE = new PassOverride(null, null, null);

    private static final ObjectArrayList<PassOverride> INTERNED = new ObjectArrayList<>();
    private static final ByteArrayList translucencyStack = new ByteArrayList();

    private final SpecialCondition special;
    private final Boolean translucent;
    private final WorldRenderingPhase phase;

    private PassOverride(SpecialCondition special, Boolean translucent, WorldRenderingPhase phase) {
        this.special = special;
        this.translucent = translucent;
        this.phase = phase;
    }

    public static PassOverride of(SpecialCondition special, Boolean translucent, WorldRenderingPhase phase) {
        if (special == null && translucent == null && phase == null) {
            return NONE;
        }
        final var size = INTERNED.size();
        final Object[] array = INTERNED.elements();
        for (int i = 0; i < size; i++) {
            final PassOverride candidate = ((PassOverride) array[i]);
            if (candidate.special == special && candidate.phase == phase && Objects.equals(candidate.translucent, translucent)) {
                return candidate;
            }
        }
        final PassOverride created = new PassOverride(special, translucent, phase);
        INTERNED.add(created);
        return created;
    }

    public static PassOverride capture() {
        return of(GbufferPrograms.getSpecialCondition(), GbufferPrograms.getDeclaredTranslucency(), GbufferPrograms.getOverridePhase());
    }

    public void apply() {
        GbufferPrograms.setupSpecialRenderCondition(special);
        translucencyStack.add(GbufferPrograms.beginTranslucencyDeclarationToken(translucent));
        GbufferPrograms.pushOverridePhase(phase);
    }

    public void clear() {
        GbufferPrograms.popOverridePhase();
        GbufferPrograms.endTranslucencyDeclarationToken(translucencyStack.popByte());
        GbufferPrograms.teardownSpecialRenderCondition();
    }

    public boolean isEntityPhase() {
        return phase == WorldRenderingPhase.ENTITIES;
    }

    public RenderCondition entityCondition(boolean defaultTranslucent) {
        if (special != null || phase != null && phase != WorldRenderingPhase.ENTITIES) return null;
        return (translucent != null ? translucent : defaultTranslucent) ? RenderCondition.ENTITIES_TRANSLUCENT : RenderCondition.ENTITIES;
    }

    public String nameSuffix() {
        if (special == null && translucent == null && phase == null) {
            return "";
        }
        return "_" + (special == null ? "plain" : special.name().toLowerCase(Locale.ROOT))
            + (translucent == null ? "" : (translucent ? "_translucent" : "_opaque"))
            + (phase == null ? "" : "_" + phase.name().toLowerCase(Locale.ROOT));
    }
}
