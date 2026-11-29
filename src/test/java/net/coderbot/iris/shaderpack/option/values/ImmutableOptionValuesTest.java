package net.coderbot.iris.shaderpack.option.values;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import it.unimi.dsi.fastutil.objects.Object2BooleanMap;
import net.coderbot.iris.shaderpack.OptionalBoolean;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.option.BooleanOption;
import net.coderbot.iris.shaderpack.option.OptionLocation;
import net.coderbot.iris.shaderpack.option.OptionSet;
import net.coderbot.iris.shaderpack.option.OptionType;
import net.coderbot.iris.shaderpack.option.StringOption;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImmutableOptionValuesTest {
    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/shaders/options.glsl"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "SHADOWS", null, false));
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, true));
        builder.addStringOption(location, StringOption.create(OptionType.DEFINE, "QUALITY", "[low medium high]", "medium"));
        return builder.build();
    }

    @Test
    void immutableSnapshotKeepsFalseDistinctFromMissingAfterSourceChanges() {
        MutableOptionValues source = new MutableOptionValues(options(),
            Map.of("SHADOWS", "true", "BLOOM", "false", "QUALITY", "high"));
        ImmutableOptionValues snapshot = source.toImmutable();
        source.getBooleanValues().clear();
        source.getStringValues().put("QUALITY", "low");

        assertEquals(OptionalBoolean.TRUE, snapshot.getBooleanValue("SHADOWS"));
        assertEquals(OptionalBoolean.FALSE, snapshot.getBooleanValue("BLOOM"));
        assertEquals(OptionalBoolean.DEFAULT, snapshot.getBooleanValue("UNKNOWN"));
        assertEquals("high", snapshot.getStringValue("QUALITY").orElseThrow());
        assertTrue(snapshot.getStringValue("UNKNOWN").isEmpty());
        assertEquals(3, snapshot.getOptionsChanged());
        assertSame(snapshot, snapshot.toImmutable());
    }

    @Test
    void mutableCopiesKeepEntryAndBulkWritesIndependentOfTheSnapshot() {
        ImmutableOptionValues snapshot = new MutableOptionValues(options(),
            Map.of("SHADOWS", "true", "BLOOM", "false", "QUALITY", "high")).toImmutable();
        MutableOptionValues copy = snapshot.mutableCopy();
        assertEquals(OptionalBoolean.FALSE, copy.getBooleanValue("BLOOM"));
        Object2BooleanMap<String> booleans = copy.getBooleanValues();
        var iterator = FastutilIterators.fastIterator(booleans);
        while (iterator.hasNext()) {
            Object2BooleanMap.Entry<String> entry = iterator.next();
            entry.setValue(!entry.getBooleanValue());
        }
        copy.getBooleanValues().replaceAll((key, value) -> false);
        copy.getStringValues().replaceAll((key, value) -> "low");
        copy.getBooleanValues().clear();
        copy.getStringValues().clear();

        MutableOptionValues another = snapshot.mutableCopy();
        assertEquals(OptionalBoolean.TRUE, another.getBooleanValue("SHADOWS"));
        assertEquals(OptionalBoolean.FALSE, another.getBooleanValue("BLOOM"));
        assertEquals("high", another.getStringValue("QUALITY").orElseThrow());
        assertEquals(3, snapshot.getOptionsChanged());
    }
}
