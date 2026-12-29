package net.coderbot.iris.gbuffer_overrides.matching;

import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;

import java.util.function.BiFunction;
import java.util.function.Consumer;

public class ProgramTable<T> {
    private final ObjectArrayList<T> table = new ObjectArrayList<>(RenderCondition.VALUES.length * InputAvailability.NUM_VALUES);

	public ProgramTable(BiFunction<RenderCondition, InputAvailability, T> constructor) {
        for (RenderCondition condition : RenderCondition.VALUES) {
			for (int packedAvailability = 0; packedAvailability < InputAvailability.NUM_VALUES; packedAvailability++) {
				InputAvailability availability = InputAvailability.unpack(packedAvailability);

				table.add(constructor.apply(condition, availability));
			}
		}
        if (GLSMPerfDebug.isEnabled()) {
            Iris.logger.info("[IrisProgramTable] conditions={} inputs={} entries={}",
                RenderCondition.VALUES.length, InputAvailability.NUM_VALUES, table.size());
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
