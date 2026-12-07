package com.gtnewhorizons.angelica.debugger.scene;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResourceAction;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Serializes manual sessions and restores per-thread scopes independently of file failures. */
public final class CaptureSessionImpl implements CaptureSession {
    private static final Logger LOGGER = LogManager.getLogger("Actinium render capture");
    private final CaptureOutputFactory outputFactory;
    private final LongSupplier clock;
    private final CaptureGraphics graphics;
    private final ThreadLocal<Scope> current = new ThreadLocal<>();
    private final Map<Long, Scope> operations = new LinkedHashMap<>();
    private final Map<Object, Long> contexts = new IdentityHashMap<>();
    private final Map<List<StackTraceElement>, Long> stacks = new LinkedHashMap<>();
    private final Map<ResourceKey, ResourceIdentity> resources = new LinkedHashMap<>();
    private CaptureOptions options = CaptureOptions.disabled();
    private CaptureOptions requested;
    private volatile CaptureStatus.State state = CaptureStatus.State.DISABLED;
    private Mode mode;
    private String sessionId;
    private String detail = "";
    private Path path;
    private CaptureOutput output;
    private Scope frame;
    private long records;
    private long nextOperation;
    private long nextView;
    private long nextContext;
    private long nextResource;
    private boolean closed;

    /** Accepts an output factory so write and close failures can be verified without a game. */
    public CaptureSessionImpl(CaptureOutputFactory outputFactory, LongSupplier clock) {
        this(outputFactory, clock, null);
    }

    /** Attaches graphics observation while retaining a graphics-free session for offline consumers. */
    public CaptureSessionImpl(CaptureOutputFactory outputFactory, LongSupplier clock, CaptureGraphics graphics) {
        this.outputFactory = Objects.requireNonNull(outputFactory);
        this.clock = Objects.requireNonNull(clock);
        this.graphics = graphics;
    }

    @Override
    public synchronized void configure(CaptureOptions options) {
        requireOpen();
        this.options = Objects.requireNonNull(options);
        if (!options.enabled()) {
            if (isActive()) finish("disabled", true);
            else if (state == CaptureStatus.State.READY || state == CaptureStatus.State.ARMED) {
                state = CaptureStatus.State.DISABLED;
                detail = "disabled";
            }
        } else if (state == CaptureStatus.State.DISABLED) {
            state = CaptureStatus.State.READY;
            detail = "";
        }
    }

    @Override
    public synchronized boolean request(Mode mode) {
        requireOpen();
        Objects.requireNonNull(mode);
        if (!options.enabled() || needsFrame()) return false;
        this.mode = mode;
        requested = options;
        sessionId = UUID.randomUUID().toString();
        path = null;
        records = nextOperation = nextView = nextContext = nextResource = 0;
        state = CaptureStatus.State.ARMED;
        detail = "";
        return true;
    }

    @Override public boolean isActive() { return state == CaptureStatus.State.RECORDING; }
    @Override public synchronized boolean accepts(CaptureEvidence evidence) {
        return isActive() && requested.evidence().contains(evidence);
    }
    @Override public synchronized boolean needsFrame() { return isActive() || state == CaptureStatus.State.ARMED; }

    @Override
    public synchronized void beginFrame(long frameId, Supplier<Map<String, ?>> environment) {
        if (!needsFrame()) return;
        if (frame != null) throw new IllegalStateException("Previous capture frame is still open");
        if (state == CaptureStatus.State.ARMED) {
            try {
                output = outputFactory.open(sessionId);
                path = output.path();
                state = CaptureStatus.State.RECORDING;
                Map<String, Object> header = record("session_begin", null);
                header.put("formatVersion", 1);
                header.put("mode", name(mode));
                header.put("filter", Map.of("kind", name(requested.filter().kind()), "fields", requested.filter().fields()));
                header.put("evidence", requested.evidence().stream().map(CaptureSessionImpl::name).sorted().toList());
                header.put("environment", environment.get());
                if (!append(header)) return;
            } catch (IOException | RuntimeException failure) {
                fail(failure);
                return;
            }
        }
        RenderSubject subject = new RenderSubject(RenderSubject.Kind.FRAME, Map.of());
        frame = openScope(subject, "frame", 0, false, frameId, 0, 0, requested.filter().matches(subject));
    }

    @Override
    public synchronized void endFrame(boolean successful) {
        if (frame == null) return;
        Scope ending = frame;
        if (ending.owner != Thread.currentThread()) throw new IllegalStateException("Capture frame ended on a different thread");
        frame = null;
        if (current.get() != ending) {
            fail(new IllegalStateException("Unclosed capture operations at frame end"));
            Scope top = current.get();
            while (top != null && top != ending) {
                top.closed = true;
                top = top.previous;
            }
            current.set(ending);
        }
        ending.close();
        if (!isActive()) return;
        if (!successful || mode == Mode.NEXT_FRAME) finish(successful ? "frame_complete" : "frame_failed", successful);
        else {
            try { output.flush(); }
            catch (IOException | RuntimeException failure) { fail(failure); }
        }
    }

    @Override
    public synchronized CaptureScope open(RenderSubject subject, String stage, long graphicsContextId, boolean view) {
        return open(subject, stage, graphicsContextId, view, false);
    }

    @Override
    public synchronized CaptureScope openRelated(RenderSubject subject, String stage, long graphicsContextId, List<RenderSubject> members) {
        if (!isActive()) return CaptureScope.INACTIVE;
        return open(subject, stage, graphicsContextId, false, members.stream().anyMatch(requested.filter()::matches));
    }

    private CaptureScope open(RenderSubject subject, String stage, long graphicsContextId, boolean view, boolean relatedSelection) {
        if (!isActive()) return CaptureScope.INACTIVE;
        Scope parent = current.get();
        if (parent != null && !valid(parent)) return CaptureScope.INACTIVE;
        Objects.requireNonNull(subject);
        Objects.requireNonNull(stage);
        long frameId = parent == null ? -1 : parent.context.frameId();
        long viewId = view ? ++nextView : parent == null ? 0 : parent.context.viewId();
        boolean selected = relatedSelection || parent != null && parent.context.selected() || requested.filter().matches(subject);
        return openScope(subject, stage, graphicsContextId, view, frameId, viewId,
            parent == null ? 0 : parent.context.operationId(), selected);
    }

    private Scope openScope(RenderSubject subject, String stage, long contextId, boolean view,
            long frameId, long viewId, long parentId, boolean selected) {
        CaptureContext context = new CaptureContext(sessionId, frameId, viewId, ++nextOperation, contextId, subject, selected);
        Scope scope = new Scope(context, current.get());
        current.set(scope);
        operations.put(context.operationId(), scope);
        Map<String, Object> record = record("operation_begin", context);
        record.put("parentOperationId", parentId);
        record.put("stage", stage);
        record.put("view", view);
        record.put("subject", Map.of("kind", name(subject.kind()), "fields", subject.attributes()));
        if (selected && requested.evidence().contains(CaptureEvidence.STACKS)) addStack(record, CaptureStackSite.ENTRY);
        if (isActive() && markOperation(record, context, "begin") && append(record)) checkpoint("entry");
        return scope;
    }

    private void checkpoint(String stage) {
        if (graphics == null || !wants(CaptureEvidence.STATE)) return;
        try {
            event(CaptureEvidence.STATE, "state_snapshot", Map.of("checkpoint", stage,
                "state", graphics.snapshot()), CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { fail(failure); }
    }

    @Override
    public synchronized boolean wants(CaptureEvidence evidence) {
        Scope scope = current.get();
        return isActive() && valid(scope) && scope.context.selected() && requested.evidence().contains(evidence);
    }

    @Override
    public synchronized void event(CaptureEvidence evidence, String type, Map<String, ?> values, CaptureStackSite stackSite) {
        if (!wants(evidence)) return;
        Map<String, Object> record = record(Objects.requireNonNull(type), current.get().context);
        record.put("evidence", name(evidence));
        record.put("data", Objects.requireNonNull(values));
        if (stackSite != CaptureStackSite.NONE && requested.evidence().contains(CaptureEvidence.STACKS)) addStack(record, stackSite);
        if (isActive()) append(record);
    }

    @Override
    public synchronized CaptureContext context() {
        Scope scope = current.get();
        return isActive() && valid(scope) ? scope.context : null;
    }

    @Override
    public synchronized void driverMessage(int id, String source, String type, String severity, String message) {
        if (!isActive()) return;
        CaptureContext context = context();
        Map<String, Object> record = record("driver_message", context);
        record.put("data", Map.of("id", id, "source", source, "type", type, "severity", severity,
            "message", message, "attribution", context == null ? "unavailable" : "callback_thread_operation"));
        if (requested.evidence().contains(CaptureEvidence.STACKS)) addStack(record, CaptureStackSite.DRIVER_CALLBACK);
        if (isActive()) append(record);
    }

    @Override
    public synchronized CaptureScope bind(CaptureContext context) {
        if (!isActive() || context == null || !sessionId.equals(context.sessionId())) {
            Scope scope = new Scope(null, current.get());
            current.set(scope);
            return scope;
        }
        return openScope(context.subject(), "async_bind", 0, false, context.frameId(), context.viewId(),
            context.operationId(), context.selected());
    }

    @Override
    public synchronized long graphicsContext(Object identity) {
        if (!isActive() || identity == null) return 0;
        Long known = contexts.get(identity);
        if (known != null) return known;
        long id = ++nextContext;
        contexts.put(identity, id);
        Map<String, Object> record = record("graphics_context_create", null);
        record.put("graphicsContextId", id);
        append(record);
        return id;
    }

    @Override
    public synchronized void retireGraphicsContext(Object identity) {
        Long id = contexts.remove(identity);
        if (id == null || !isActive()) return;
        resources.keySet().removeIf(key -> key.contextId == id);
        Map<String, Object> record = record("graphics_context_retire", null);
        record.put("graphicsContextId", id);
        append(record);
    }

    @Override
    public synchronized long resource(long contextId, String type, int nativeName, CaptureResourceAction action, Map<String, ?> metadata) {
        if (!isActive() || contextId == 0 || nativeName == 0) return 0;
        ResourceKey key = new ResourceKey(contextId, Objects.requireNonNull(type), nativeName);
        Objects.requireNonNull(action);
        ResourceIdentity identity = resources.get(key);
        if (identity != null && action == CaptureResourceAction.OBSERVE) return identity.id;
        String origin = name(action);
        if (identity == null || action == CaptureResourceAction.CREATE) {
            identity = new ResourceIdentity(++nextResource);
            resources.put(key, identity);
        }
        if (action == CaptureResourceAction.STORAGE) identity.storageGeneration++;
        if (action == CaptureResourceAction.DELETE_REQUEST) identity.deleteRequested = true;
        Map<String, Object> record = record("resource", context());
        record.put("resourceId", identity.id);
        record.put("identityScope", "graphics_context");
        record.put("graphicsContextId", contextId);
        record.put("resourceType", type);
        record.put("nativeName", nativeName);
        record.put("action", origin);
        record.put("storageGeneration", identity.storageGeneration);
        record.put("deleteRequested", identity.deleteRequested);
        if (wants(CaptureEvidence.RESOURCES)) record.put("data", metadata);
        append(record);
        return identity.id;
    }

    @Override
    public synchronized void stop(String reason) {
        if (isActive()) finish(Objects.requireNonNull(reason), true);
        else if (state == CaptureStatus.State.ARMED) {
            state = options.enabled() ? CaptureStatus.State.READY : CaptureStatus.State.DISABLED;
            detail = reason;
        }
    }

    @Override public synchronized CaptureStatus status() { return new CaptureStatus(state, path, records, detail); }

    @Override
    public synchronized void close() {
        if (closed) return;
        stop("shutdown");
        closed = true;
    }

    private void finish(String reason, boolean successful) {
        for (Scope scope : new ArrayList<>(operations.values()).reversed()) {
            if (!append(operationEnd(scope.context, "interrupted"))) return;
        }
        Map<String, Object> record = record("session_end", null);
        record.put("reason", reason);
        record.put("successful", successful);
        if (!append(record)) return;
        try {
            output.flush();
            output.close();
            output = null;
            state = successful ? CaptureStatus.State.COMPLETE : CaptureStatus.State.FAILED;
            detail = reason;
            release();
        } catch (IOException | RuntimeException failure) { fail(failure); }
    }

    private Map<String, Object> operationEnd(CaptureContext context, String outcome) {
        Map<String, Object> record = record("operation_end", context);
        record.put("outcome", outcome);
        return record;
    }

    private boolean markOperation(Map<String, Object> record, CaptureContext context, String boundary) {
        if (graphics == null || !context.selected() || context.graphicsContextId() == 0) return true;
        String label = "session=" + context.sessionId() + " frame=" + context.frameId()
            + " view=" + context.viewId() + " operation=" + context.operationId() + " event=" + boundary;
        try {
            record.put("graphicsMarker", label);
            record.put("graphicsMarkerEmitted", graphics.mark(label));
            return isActive();
        } catch (RuntimeException failure) {
            fail(failure);
            return false;
        }
    }

    private Map<String, Object> record(String type, CaptureContext context) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("type", type);
        record.put("sessionId", sessionId);
        record.put("timeNs", clock.getAsLong());
        record.put("threadId", Thread.currentThread().threadId());
        record.put("threadName", Thread.currentThread().getName());
        if (context != null) {
            record.put("frameId", context.frameId());
            record.put("viewId", context.viewId());
            record.put("operationId", context.operationId());
            record.put("graphicsContextId", context.graphicsContextId());
            record.put("selected", context.selected());
        }
        return record;
    }

    private void addStack(Map<String, Object> record, CaptureStackSite site) {
        List<StackTraceElement> trace = StackWalker.getInstance().walk(stream -> stream
            .filter(frame -> !frame.getClassName().startsWith(CaptureSessionImpl.class.getName())
                && !frame.getClassName().equals("com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures"))
            .map(StackWalker.StackFrame::toStackTraceElement).toList());
        Long id = stacks.get(trace);
        if (id == null) {
            id = (long) stacks.size() + 1;
            stacks.put(trace, id);
            Map<String, Object> definition = record("stack", null);
            definition.put("stackId", id);
            List<Map<String, Object>> frames = new ArrayList<>();
            for (StackTraceElement element : trace) {
                Map<String, Object> fields = new LinkedHashMap<>();
                fields.put("class", element.getClassName());
                fields.put("method", element.getMethodName());
                fields.put("file", element.getFileName());
                fields.put("line", element.getLineNumber());
                fields.put("native", element.isNativeMethod());
                frames.add(fields);
            }
            definition.put("frames", frames);
            if (!append(definition)) return;
        }
        record.put("stackId", id);
        record.put("stackSite", name(site));
    }

    private boolean append(Map<String, Object> record) {
        record.put("sequence", records + 1);
        try {
            output.append(record);
            records++;
            return true;
        } catch (IOException | RuntimeException failure) {
            fail(failure);
            return false;
        }
    }

    @Override
    public synchronized void failed(RuntimeException failure) {
        if (!isActive()) return;
        Objects.requireNonNull(failure);
        Map<String, Object> record = record("capture_failure", context());
        record.put("data", Map.of("exception", failure.getClass().getName(),
            "message", String.valueOf(failure.getMessage())));
        if (append(record)) finish("evidence_failure", false);
        fail(failure);
    }

    private void fail(Exception failure) {
        state = CaptureStatus.State.FAILED;
        detail = failure.getClass().getSimpleName() + ": " + failure.getMessage();
        LOGGER.error("Render capture failed: session={} file={} records={}", sessionId, path, records, failure);
        if (output != null) {
            CaptureOutput closing = output;
            output = null;
            try { closing.close(); }
            catch (IOException | RuntimeException closeFailure) {
                LOGGER.error("Render capture close failed: file={}", path, closeFailure);
            }
        }
        release();
    }

    private void release() {
        operations.clear();
        stacks.clear();
        contexts.clear();
        resources.clear();
    }

    private boolean valid(Scope scope) {
        return scope != null && !scope.closed && scope.context != null && sessionId.equals(scope.context.sessionId());
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Capture session is closed");
    }

    private static String name(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }

    private record ResourceKey(long contextId, String type, int nativeName) {}

    private static final class ResourceIdentity {
        private final long id;
        private long storageGeneration;
        private boolean deleteRequested;
        private ResourceIdentity(long id) { this.id = id; }
    }

    private final class Scope implements CaptureScope {
        private final CaptureContext context;
        private final Scope previous;
        private final Thread owner = Thread.currentThread();
        private boolean closed;

        private Scope(CaptureContext context, Scope previous) {
            this.context = context;
            this.previous = previous;
        }

        @Override
        public boolean selected() {
            synchronized (CaptureSessionImpl.this) { return isActive() && valid(this) && context.selected(); }
        }

        @Override
        public void close() {
            synchronized (CaptureSessionImpl.this) {
                if (closed) return;
                if (owner != Thread.currentThread() || current.get() != this) {
                    throw new IllegalStateException("Capture scopes must close on their owner thread in reverse order");
                }
                if (isActive() && valid(this)) {
                    checkpoint("exit");
                }
                if (isActive() && valid(this)) {
                    operations.remove(context.operationId());
                    Map<String, Object> record = operationEnd(context, "closed");
                    if (markOperation(record, context, "end")) append(record);
                }
                closed = true;
                if (previous == null) current.remove();
                else current.set(previous);
            }
        }
    }
}
