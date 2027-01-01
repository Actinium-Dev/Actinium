package net.coderbot.iris.gl.program;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizons.angelica.client.rendering.TextureTracker;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.state.StateUpdateNotifiers;
import net.coderbot.iris.gl.state.ValueUpdateNotifier;
import net.coderbot.iris.gl.uniform.DynamicLocationalUniformHolder;
import net.coderbot.iris.gl.uniform.LocationalUniformHolder;
import net.coderbot.iris.gl.uniform.Uniform;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformType;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mockStatic;

class TextureUniformListenerTest {
    private MockedStatic<RenderSystem> uploads;

    @BeforeEach
    void prepareNotifier() {
        TextureTracker.INSTANCE.onBindTexture();
        ProgramUniforms.clearActiveUniforms();
        uploads = mockStatic(RenderSystem.class);
    }

    @AfterEach
    void removeListeners() {
        ProgramUniforms.clearActiveUniforms();
        StateUpdateNotifiers.bindTextureNotifier.setListener(null);
        uploads.close();
    }

    @Test
    void bindingTextureUpdatesEveryDynamicUniformOfTheActiveProgram() {
        AtomicInteger atlasReads = new AtomicInteger();
        AtomicInteger textureIdReads = new AtomicInteger();
        AtomicInteger textureSizeReads = new AtomicInteger();
        ProgramUniforms program = program(atlasReads, textureIdReads, textureSizeReads);

        program.update();
        TextureTracker.INSTANCE.onBindTexture();

        assertEquals(2, atlasReads.get());
        assertEquals(2, textureIdReads.get());
        assertEquals(2, textureSizeReads.get());
    }

    @Test
    void refreshingAnActiveProgramKeepsOneRegistrationPerUniform() {
        AtomicInteger firstReads = new AtomicInteger();
        AtomicInteger secondReads = new AtomicInteger();
        ProgramUniforms program = program(firstReads, secondReads);

        program.update();
        program.update();
        TextureTracker.INSTANCE.onBindTexture();

        assertEquals(3, firstReads.get());
        assertEquals(3, secondReads.get());
        uploads.verify(() -> RenderSystem.uniform1i(0, 0));
        uploads.verify(() -> RenderSystem.uniform1i(1, 0));
        uploads.verifyNoMoreInteractions();
    }

    @Test
    void disposingAnInactiveProgramPreservesTheActiveProgramsListeners() {
        AtomicInteger firstReads = new AtomicInteger();
        AtomicInteger secondReads = new AtomicInteger();
        ProgramUniforms first = program(firstReads);
        ProgramUniforms second = program(secondReads);

        first.update();
        second.update();
        first.removeListeners();
        TextureTracker.INSTANCE.onBindTexture();

        assertEquals(1, firstReads.get());
        assertEquals(2, secondReads.get());

        ProgramUniforms.clearActiveUniforms();
        TextureTracker.INSTANCE.onBindTexture();
        assertEquals(2, secondReads.get());
    }

    @Test
    void switchingProgramsCanReactivateTheOriginalListeners() {
        AtomicInteger firstReads = new AtomicInteger();
        AtomicInteger secondReads = new AtomicInteger();
        ProgramUniforms first = program(firstReads);
        ProgramUniforms second = program(secondReads);

        first.update();
        second.update();
        TextureTracker.INSTANCE.onBindTexture();
        first.update();
        TextureTracker.INSTANCE.onBindTexture();

        assertEquals(3, firstReads.get());
        assertEquals(2, secondReads.get());
    }

    private static ProgramUniforms program(AtomicInteger... reads) {
        CollectingHolder holder = new CollectingHolder();
        ValueUpdateNotifier notifier = StateUpdateNotifiers.bindTextureNotifier;
        for (int index = 0; index < reads.length; index++) {
            AtomicInteger counter = reads[index];
            holder.uniform1i("textureUniform" + index, () -> {
                counter.incrementAndGet();
                return 0;
            }, notifier);
        }
        return new ProgramUniforms(ImmutableList.of(), ImmutableList.of(), ImmutableList.of(),
            ImmutableList.copyOf(holder.uniforms));
    }

    private static final class CollectingHolder implements DynamicLocationalUniformHolder {
        private final List<Uniform> uniforms = new ArrayList<>();

        @Override
        public DynamicLocationalUniformHolder addDynamicUniform(Uniform uniform, ValueUpdateNotifier notifier) {
            uniforms.add(uniform);
            return this;
        }

        @Override
        public LocationalUniformHolder addUniform(UniformUpdateFrequency frequency, Uniform uniform) {
            uniforms.add(uniform);
            return this;
        }

        @Override
        public OptionalInt location(String name, UniformType type) {
            return OptionalInt.of(uniforms.size());
        }

        @Override
        public UniformHolder externallyManagedUniform(String name, UniformType type) {
            return this;
        }
    }
}
