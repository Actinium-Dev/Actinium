package com.dhj.actinium.render.world.vulkan;

import com.dhj.actinium.api.render.framegeneration.VulkanDevice;
import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_GetCurrentContext;
import static org.lwjgl.sdl.SDLVideo.SDL_GL_GetCurrentWindow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

@EnabledOnOs(OS.WINDOWS)
final class VulkanSwapchainGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void resolvesTheSavedDeviceInANewInstanceBeforeCreatingTheQueue(TestReporter reporter) {
        UUID selected;
        try (var original = new SwapchainDevice(false)) {
            var physical = original.session().presentationQueue().getDevice().getPhysicalDevice();
            var instance = physical.getInstance();
            assertTrue(VulkanDevice.find(instance, UUID.randomUUID()).isEmpty());
            var choices = VulkanDevice.enumerate(instance).stream()
                .filter(device -> device.uuid() != null)
                .filter(device -> SwapchainDevice.presentationFamily(device.physicalDevice(), false) >= 0)
                .toList();
            assumeTrue(!choices.isEmpty(), "No presentable device with a UUID");
            var target = choices.stream().filter(device -> device.physicalDevice().address() != physical.address())
                .findFirst().orElse(choices.getFirst());
            selected = target.uuid();
        }
        try (var replacement = new SwapchainDevice(false, selected)) {
            var physical = replacement.session().presentationQueue().getDevice().getPhysicalDevice();
            var actual = VulkanDevice.enumerate(physical.getInstance()).stream()
                .filter(device -> device.physicalDevice().address() == physical.address()).findFirst().orElseThrow();
            assertEquals(selected, actual.uuid());
            reporter.publishEntry("Vulkan queue device", actual.name() + " " + actual.uuid());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void presentsAndRecyclesImagesAcrossResizeAndVsyncChanges(boolean maintenance) {
        RenderSize initial = new RenderSize(WINDOW_WIDTH, WINDOW_HEIGHT);
        RenderSize resized = new RenderSize(WINDOW_WIDTH - 9, WINDOW_HEIGHT - 3);
        try (var device = new SwapchainDevice(maintenance); var child = VulkanWindow.open(window, initial)) {
            var provider = device.session();
            int texture = 1;
            var input = device.upload(initial, pixels(initial), false);
            when(provider.acquireImage(texture, initial)).thenReturn(input);
            var chain = new VulkanSwapchain(child, provider);
            try (chain) {
                for (int i = 0; i < 12; i++) {
                    if (i != 0) device.recycle(input);
                    assertTrue(chain.present(texture, initial, false));
                }
                verify(provider, times(12)).acquireImage(texture, initial);
                device.recycle(input);
                child.resize(resized);
                assertTrue(chain.present(texture, initial, true));
                var next = device.upload(resized, pixels(resized), true);
                when(provider.acquireImage(texture, resized)).thenReturn(next);
                assertTrue(chain.present(texture, resized, true));
                verify(provider).acquireImage(texture, resized);
            }
            chain.close();
            assertThrows(IllegalStateException.class, () -> chain.present(texture, initial, false));
            assertEquals(context, SDL_GL_GetCurrentContext());
            assertEquals(window, SDL_GL_GetCurrentWindow());
        }
    }

    @Test
    void resizeInProgressDoesNotAcquireTheSourceUntilItsExtentMatches() {
        RenderSize original = new RenderSize(WINDOW_WIDTH, WINDOW_HEIGHT);
        RenderSize requested = new RenderSize(WINDOW_WIDTH - 1, WINDOW_HEIGHT - 2);
        try (var device = new SwapchainDevice(false); var child = VulkanWindow.open(window, original)) {
            var delayed = mock(VulkanWindow.class, withSettings().mockMaker(MockMakers.PROXY));
            when(delayed.hwnd()).thenReturn(child.hwnd());
            when(delayed.hinstance()).thenReturn(child.hinstance());
            var provider = device.session();
            var image = device.upload(requested, pixels(requested), false);
            when(provider.acquireImage(1, requested)).thenReturn(image);
            try (var chain = new VulkanSwapchain(delayed, provider)) {
                assertFalse(chain.present(1, requested, false));
                verify(provider, never()).acquireImage(1, requested);
                child.resize(requested);
                assertTrue(chain.present(1, requested, false));
                verify(provider).acquireImage(1, requested);
            }
        }
    }

    @Test
    void sourceFailureAfterAcquisitionReleasesTheSurfaceAndLeavesTheDeviceUsable() {
        RenderSize size = new RenderSize(WINDOW_WIDTH, WINDOW_HEIGHT);
        try (var device = new SwapchainDevice(false); var child = VulkanWindow.open(window, size)) {
            var provider = device.session();
            var failure = new IllegalStateException("Image import failed");
            when(provider.acquireImage(1, size)).thenThrow(failure);
            try (var chain = new VulkanSwapchain(child, provider)) {
                assertSame(failure, assertThrows(IllegalStateException.class, () -> chain.present(1, size, true)));
            }
            var input = device.upload(size, pixels(size), false);
            when(provider.acquireImage(2, size)).thenReturn(input);
            try (var replacement = new VulkanSwapchain(child, provider)) {
                assertTrue(replacement.present(2, size, true));
            }
        }
    }

    @Test
    void transferConvertsRgbaToBgraAndFlipsOnlyBottomLeftSources() {
        RenderSize size = new RenderSize(2, 2);
        byte[] source = {1, 2, 3, 4, 5, 6, 7, 8, 11, 12, 13, 14, 15, 16, 17, 18};
        try (var device = new SwapchainDevice(false)) {
            byte[] normal = device.readBlit(device.upload(size, source, false), size);
            assertArrayEquals(new byte[]{3, 2, 1, 4, 7, 6, 5, 8, 13, 12, 11, 14, 17, 16, 15, 18}, normal);
            byte[] flipped = device.readBlit(device.upload(size, source, true), size);
            assertArrayEquals(new byte[]{13, 12, 11, 14, 17, 16, 15, 18, 3, 2, 1, 4, 7, 6, 5, 8}, flipped);
        }
    }

    private static byte[] pixels(RenderSize size) {
        return new byte[size.width() * size.height() * 4];
    }
}
