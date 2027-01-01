package net.coderbot.iris.gbuffer_overrides.matching;

import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;

import java.util.function.BiFunction;
import java.util.function.Consumer;

public class ProgramTable<T> {
    private final ObjectArrayList<T> table = new ObjectArrayList<>(RenderCondition.VALUES.length * InputAvailability.NUM_VALUES);

    private ProgramTable() {
        table.size(RenderCondition.VALUES.length * InputAvailability.NUM_VALUES);
    }

    public ProgramTable(BiFunction<RenderCondition, InputAvailability, T> constructor) {
        this();
        populate(false, constructor);
        populate(true, constructor);
    }

    /** Shadow programs depend on the active samplers of the linked world programs. */
    public static <T> ProgramTable<T> gbuffers(BiFunction<RenderCondition, InputAvailability, T> constructor) {
        var result = new ProgramTable<T>();
        result.populate(false, constructor);
        return result;
    }

    public void populateShadows(BiFunction<RenderCondition, InputAvailability, T> constructor) {
        populate(true, constructor);
    }

    private void populate(boolean shadow, BiFunction<RenderCondition, InputAvailability, T> constructor) {
        int entries = 0;
        for (RenderCondition condition : RenderCondition.VALUES) {
            if (condition.isShadow() != shadow) continue;
            int offset = condition.ordinal() * InputAvailability.NUM_VALUES;
            for (int packed = 0; packed < InputAvailability.NUM_VALUES; packed++) {
                table.set(offset + packed, constructor.apply(condition, InputAvailability.unpack(packed)));
                entries++;
            }
        }
        if (GLSMPerfDebug.isEnabled()) {
            Iris.logger.info("[IrisProgramTable] shadow={} conditions={} inputs={} entries={}",
                shadow, entries / InputAvailability.NUM_VALUES, InputAvailability.NUM_VALUES, entries);
        }
    }

	public T match(RenderCondition condition, InputAvailability availability) {
		int index = (condition.ordinal() * InputAvailability.NUM_VALUES) + availability.pack();

		return table.get(index);
	}

    @SuppressWarnings("unchecked")
	public void forEach(Consumer<T> consumer) {
        final var size = table.size();
        final Object[] array = table.elements();
        for (int i = 0; i < size; i++) {
            consumer.accept((T) array[i]);
        }
	}
}
