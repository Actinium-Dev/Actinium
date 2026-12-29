package net.coderbot.iris.uniforms;

import lombok.Getter;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import org.joml.Vector2i;
import org.joml.Vector3i;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.OptionalLong;
import java.util.function.IntSupplier;

public final class SystemTimeUniforms {
	public static final Timer TIMER = new Timer();
	public static final FrameCounter COUNTER = new FrameCounter();

	private SystemTimeUniforms() {
	}

	public static void addSystemTimeUniforms(UniformHolder uniforms) {
		addCalendarUniforms(uniforms, Clock.systemDefaultZone());
		uniforms
			.uniform1i(UniformUpdateFrequency.PER_FRAME, "frameCounter", COUNTER)
			.uniform1f(UniformUpdateFrequency.PER_FRAME, "frameTime", TIMER::getLastFrameTime)
			.uniform1f(UniformUpdateFrequency.PER_FRAME, "frameTimeCounter", TIMER::getFrameTimeCounter);
	}

	static void addCalendarUniforms(UniformHolder uniforms, Clock clock) {
		var calendar = new CalendarSnapshot(clock);
		uniforms.uniform3i(UniformUpdateFrequency.PER_TICK, "currentDate", () -> calendar.current().date);
		uniforms.uniform3i(UniformUpdateFrequency.PER_TICK, "currentTime", () -> calendar.current().time);
		uniforms.uniform2i(UniformUpdateFrequency.PER_TICK, "currentYearTime", () -> calendar.current().yearTime);
	}

	// The three inputs must agree at midnight regardless of uniform update order.
	private static final class CalendarSnapshot {
		private final Clock clock;
		private final Vector3i date = new Vector3i();
		private final Vector3i time = new Vector3i();
		private final Vector2i yearTime = new Vector2i();
		private long frame = -1;
		private long second = Long.MIN_VALUE;

		private CalendarSnapshot(Clock clock) {
			this.clock = clock;
		}

		private CalendarSnapshot current() {
			if (frame == COUNTER.getFrameId()) return this;
			frame = COUNTER.getFrameId();
			long now = Math.floorDiv(clock.millis(), 1000L);
			if (now == second) return this;
			second = now;
			LocalDateTime local = LocalDateTime.ofInstant(Instant.ofEpochSecond(now), clock.getZone());
			date.set(local.getYear(), local.getMonthValue(), local.getDayOfMonth());
			time.set(local.getHour(), local.getMinute(), local.getSecond());
			int elapsed = (local.getDayOfYear() - 1) * 86400 + local.toLocalTime().toSecondOfDay();
			yearTime.set(elapsed, local.toLocalDate().lengthOfYear() * 86400 - elapsed);
			return this;
		}
	}

	public static void addFloatFrameMod8Uniform(UniformHolder uniforms) {
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "framemod8", () -> COUNTER.getAsInt() % 8);
	}

	public static class FrameCounter implements IntSupplier {
		private int count;
		// Cached pipelines survive resets and wraparound of the shader-visible counter.
		@Getter
		private long frameId;

		private FrameCounter() {}

		@Override
		public int getAsInt() {
			return count;
		}

		public void beginFrame() {
			frameId++;
			count = (count + 1) % 720720;
		}

		public void reset() {
			count = 0;
		}
	}

	public static final class Timer {
		@Getter
        private float frameTimeCounter;
		@Getter
        private float lastFrameTime;

		@SuppressWarnings("OptionalUsedAsFieldOrParameterType")
		private OptionalLong lastStartTime;

		public Timer() {
			reset();
		}

		public void beginFrame(long frameStartTime) {
			final long diffNs = frameStartTime - lastStartTime.orElse(frameStartTime);
			final long diffMs = (diffNs / 1000) / 1000;

			lastFrameTime = diffMs / 1000.0F;

			frameTimeCounter += lastFrameTime;

			// Bound the counter to preserve float precision in long sessions.
			if (frameTimeCounter >= 3600.0F) {
				frameTimeCounter = 0.0F;
			}

			lastStartTime = OptionalLong.of(frameStartTime);
		}

        public void reset() {
			frameTimeCounter = 0.0F;
			lastFrameTime = 0.0F;
			lastStartTime = OptionalLong.empty();
		}
	}
}
