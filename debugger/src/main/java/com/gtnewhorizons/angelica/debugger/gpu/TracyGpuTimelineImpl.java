package com.gtnewhorizons.angelica.debugger.gpu;

import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import net.morphismmc.jgdt.tracy.GpuContextType;
import net.morphismmc.jgdt.tracy.SourceLocation;
import net.morphismmc.jgdt.tracy.Tracy;
import net.morphismmc.jgdt.tracy.TracyGpuContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Keeps Tracy query identities separate from driver names and delegates timeline events to JGDT. */
public final class TracyGpuTimelineImpl implements GpuTimeline {
    private static final Logger LOGGER = LogManager.getLogger("Actinium Tracy GPU");
    private final BooleanSupplier enabled;
    private final Map<Long, Context> contexts = new HashMap<>();
    private final Map<GpuStage, SourceLocation> locations = new EnumMap<>(GpuStage.class);

    public TracyGpuTimelineImpl(BooleanSupplier enabled) { this.enabled = enabled; }

    @Override
    public synchronized Zone begin(long generation, GpuStage stage, LongSupplier timestamp) {
        if (!enabled.getAsBoolean()) return null;
        long connectionId = Tracy.connectionId();
        if (connectionId == 0) return null;
        Context context = contexts.computeIfAbsent(generation, key -> {
            TracyGpuContext nativeContext = Tracy.createGpuContext(GpuContextType.OPENGL, timestamp.getAsLong(), 1.0f);
            nativeContext.setName("Actinium OpenGL " + key);
            if (!nativeContext.isAvailable()) LOGGER.error("Tracy GPU context unavailable: generation={}", key);
            return new Context(nativeContext);
        });
        if (!context.nativeContext.isAvailable()) return null;
        if (context.connectionId != connectionId) {
            context.ids.clear();
            context.connectionId = connectionId;
        }
        int start = context.ids.nextClearBit(0);
        int end = context.ids.nextClearBit(start + 1);
        if (end > 0xFFFF) {
            LOGGER.warn("Tracy GPU query capacity exhausted: generation={}", generation);
            return null;
        }
        context.ids.set(start);
        context.ids.set(end);
        SourceLocation location = locations.computeIfAbsent(stage, key -> Tracy.sourceLocation(key.name()));
        context.nativeContext.zoneBegin(location, (short) start);
        return new TimelineZone(context, start, end, connectionId);
    }

    @Override public synchronized void retire(long generation) { contexts.remove(generation); }

    private static final class Context {
        final TracyGpuContext nativeContext;
        final BitSet ids = new BitSet(65536);
        long connectionId;
        Context(TracyGpuContext nativeContext) { this.nativeContext = nativeContext; }
    }

    private final class TimelineZone implements Zone {
        private final Context context;
        private final int start, end;
        private final long connectionId;
        private boolean ended, endSent, resolved;
        TimelineZone(Context context, int start, int end, long connectionId) {
            this.context = context;
            this.start = start;
            this.end = end;
            this.connectionId = connectionId;
        }
        @Override public void end() {
            if (ended || resolved) throw new IllegalStateException("Tracy GPU zone already ended");
            endSent = Tracy.connectionId() == connectionId;
            if (endSent) context.nativeContext.zoneEnd((short) end);
            ended = true;
        }
        @Override public void complete(long beginTime, long endTime) {
            if (!ended || resolved) throw new IllegalStateException("Invalid Tracy GPU completion");
            if (endSent && Tracy.connectionId() == connectionId) {
                context.nativeContext.emitGpuTime((short) start, beginTime);
                context.nativeContext.emitGpuTime((short) end, endTime);
            }
            synchronized (TracyGpuTimelineImpl.this) {
                if (context.connectionId == connectionId) {
                    context.ids.clear(start);
                    context.ids.clear(end);
                }
            }
            resolved = true;
        }
        @Override public void cancel() {
            if (resolved) return;
            resolved = true;
            LOGGER.warn("Tracy GPU zone cancelled: context={} beginQuery={} endQuery={}",
                Byte.toUnsignedInt(context.nativeContext.getContextId()), start, end);
        }
    }
}
