package dhj.embeddedt.embeddium.impl.render.chunk.multidraw;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainBatch;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawCommands;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawCommands.Kind;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainDrawObserver;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import dhj.embeddedt.embeddium.impl.gl.device.DirectMultiDrawBatch;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;

import java.util.Objects;
import java.util.function.BooleanSupplier;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/** Splits only at selected member boundaries while the native emitter owns its bindings. */
public final class TerrainSubmission {
    private final TerrainCommands owner;
    private final TerrainBatch batch;
    private final TerrainDrawObserver observer;
    private final Kind kind;
    private DirectMultiDrawBatch direct;
    private int indirect;
    private int issued;
    private boolean aborted;
    private BooleanSupplier current;

    TerrainSubmission(TerrainCommands owner, TerrainBatch batch, TerrainDrawObserver observer, Kind kind) {
        this.owner = owner;
        this.batch = batch;
        this.observer = observer;
        this.kind = kind;
    }

    /** Native emitter for one nonempty batch-relative interval. */
    @FunctionalInterface
    public interface Emitter {
        /** Both arguments count draw commands. */
        void draw(int first, int count);
    }

    public void direct(DirectMultiDrawBatch source, Emitter emitter) {
        direct = source;
        issue(emitter, null);
    }

    public void indirect(int buffer, Emitter emitter) {
        indirect(buffer, emitter, null);
    }

    public void indirect(int buffer, Emitter emitter, BooleanSupplier current) {
        indirect = buffer;
        this.current = current;
        issue(emitter, current);
    }

    private void issue(Emitter emitter, BooleanSupplier current) {
        if (issued != 0) throw new IllegalStateException("Terrain batch already issued");
        for (int i = 0; i < batch.memberCount(); i++) {
            var member = batch.member(i);
            if (!observer.observe(i, member)) continue;
            if (!issueUntil(emitter, current, member.firstCommand())) return;
            try (var scope = observer.beginMember(i, member)) {
                if (!issueUntil(emitter, current, member.firstCommand() + member.commandCount())) return;
            }
        }
        issueUntil(emitter, current, batch.commandCount());
    }

    private boolean issueUntil(Emitter emitter, BooleanSupplier current, int end) {
        if (end == issued) return true;
        if (!owner.readyToSubmit() || current != null && !current.getAsBoolean()) {
            aborted = true;
            return false;
        }
        emitter.draw(issued, end - issued);
        issued = end;
        return true;
    }

    boolean aborted() {
        return aborted;
    }

    boolean fullyIssued() {
        return issued == batch.commandCount();
    }

    void complete() {
        if (!fullyIssued()) {
            // A renderer with its own emitter may have submitted without exposing the command layout.
            observer.unsupported();
            return;
        }
        if (!owner.commandStorageAvailable() || current != null && !current.getAsBoolean()) return;
        var commands = new Commands(this);
        try {
            observer.complete(commands);
        } finally {
            commands.source = null;
        }
    }

    private static final class Commands implements TerrainDrawCommands {
        private final Thread owner = Thread.currentThread();
        private TerrainSubmission source;

        Commands(TerrainSubmission source) {
            this.source = source;
        }

        private TerrainSubmission source() {
            if (owner != Thread.currentThread() || source == null) {
                throw new IllegalStateException("Outside terrain command callback");
            }
            if (!source.owner.commandStorageAvailable() || source.current != null && !source.current.getAsBoolean()) {
                throw new IllegalStateException("Terrain command storage changed during observation");
            }
            return source;
        }

        @Override
        public Kind kind() {
            return source().kind;
        }

        @Override
        public int commandCount() {
            return source().issued;
        }

        @Override
        public Command directCommand(int index) {
            var draw = source();
            var direct = draw.direct;
            if (direct == null) throw new IllegalStateException("GPU commands require a buffer copy");
            Objects.checkIndex(index, draw.issued);
            long offset = (long) index * Integer.BYTES;
            long pointer = LWJGL.memGetAddress(direct.pElementPointer + (long) index * LWJGL.getPointerSize());
            return new Command(LWJGL.memGetInt(direct.pElementCount + offset), 1, (int) (pointer / Integer.BYTES),
                LWJGL.memGetInt(direct.pBaseVertex + offset), 0);
        }

        @Override
        public void copyIndirectTo(int destinationBuffer, long destinationOffset) {
            var draw = source();
            int indirect = draw.indirect;
            if (indirect == 0) throw new IllegalStateException("Direct commands have no indirect buffer");
            long bytes = (long) draw.issued * STRIDE;
            if (destinationBuffer == 0 || destinationBuffer == indirect || destinationOffset < 0
                || destinationOffset > Long.MAX_VALUE - bytes) {
                throw new IllegalArgumentException("Invalid terrain command copy destination");
            }
            var backend = BackendManager.RENDER_BACKEND;
            int read = backend.getInteger(GL31.GL_COPY_READ_BUFFER);
            int write = backend.getInteger(GL31.GL_COPY_WRITE_BUFFER);
            try (TerrainScope restoreWrite = () -> backend.bindBuffer(GL31.GL_COPY_WRITE_BUFFER, write);
                 TerrainScope restoreRead = () -> backend.bindBuffer(GL31.GL_COPY_READ_BUFFER, read)) {
                if (draw.kind == Kind.COMPUTE) backend.memoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
                backend.bindBuffer(GL31.GL_COPY_READ_BUFFER, indirect);
                backend.bindBuffer(GL31.GL_COPY_WRITE_BUFFER, destinationBuffer);
                backend.copyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER,
                    (long) draw.batch.commandBase() * STRIDE, destinationOffset, bytes);
            }
        }
    }
}
