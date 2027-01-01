package net.coderbot.iris.uniforms;

import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import org.joml.Vector2i;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SystemTimeUniformsTest {
    @Test
    void localDateAndSecondsUntilNewYearIncludeLeapDay() {
        var builder = new CustomUniformFixedInputUniformsHolder.Builder();
        Clock clock = Clock.fixed(Instant.parse("2024-12-31T15:59:59Z"), ZoneOffset.ofHours(8));
        SystemTimeUniforms.addCalendarUniforms(builder, clock);
        var uniforms = builder.build();
        uniforms.updateAll();
        var value = new FunctionReturn();
        uniforms.getUniform("currentYearTime").writeTo(value);
        assertEquals(new Vector2i(31_622_399, 1), value.objectReturn);
        uniforms.getUniform("currentDate").writeTo(value);
        assertEquals(new Vector3i(2024, 12, 31), value.objectReturn);
        uniforms.getUniform("currentTime").writeTo(value);
        assertEquals(new Vector3i(23, 59, 59), value.objectReturn);
    }
}
