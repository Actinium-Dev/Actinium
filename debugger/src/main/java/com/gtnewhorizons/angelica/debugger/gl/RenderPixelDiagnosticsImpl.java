package com.gtnewhorizons.angelica.debugger.gl;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics.MainFramebuffer;
import com.gtnewhorizons.angelica.debugger.gl.PixelReadSession.Texture;
import com.gtnewhorizons.angelica.debugger.shader.DiagnosticOutput;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.apache.logging.log4j.Level;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/** Runs enabled pixel probes using copied host metadata and scoped GL state. */
public final class RenderPixelDiagnosticsImpl implements RenderPixelDiagnostics {
    private final GlStateAccess gl;
    private final PixelReader reader;
    private final BooleanSupplier enabled;
    private final BooleanSupplier cloudEnabled;
    private final Supplier<MainFramebuffer> mainFramebuffer;
    private final DiagnosticOutput output;
    private final LongSupplier clock;
    private final IntBuffer viewport = BufferUtils.createIntBuffer(4);
    private final Map<List<Object>, Long> framebufferCounts = new HashMap<>();
    private final Map<List<Object>, Long> textureCounts = new HashMap<>();
    private final Map<List<Object>, Long> cloudCounts = new HashMap<>();
    private final Map<String, Long> whiteCounts = new HashMap<>();
    private final Map<List<Object>, Long> probeTimes = new HashMap<>();
    private String framebufferSamplePhase;

    public RenderPixelDiagnosticsImpl(GlStateAccess gl, PixelReader reader, BooleanSupplier enabled,
            BooleanSupplier cloudEnabled, Supplier<MainFramebuffer> mainFramebuffer,
            DiagnosticOutput output, LongSupplier clock) {
        this.gl = Objects.requireNonNull(gl);
        this.reader = Objects.requireNonNull(reader);
        this.enabled = Objects.requireNonNull(enabled);
        this.cloudEnabled = Objects.requireNonNull(cloudEnabled);
        this.mainFramebuffer = Objects.requireNonNull(mainFramebuffer);
        this.output = Objects.requireNonNull(output);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public boolean isEnabled() { return enabled.getAsBoolean(); }
    @Override
    public boolean isCloudEnabled() { return cloudEnabled.getAsBoolean(); }

    private void logDebugInfo(String message, Object... args) {
        output.log(Level.INFO, message, null, args);
    }

    @Override
    public void beginFramebufferSamplePhase(String phase) {
        framebufferSamplePhase = phase;
    }

    @Override
    public void endFramebufferSamplePhase() {
        framebufferSamplePhase = null;
    }

    @Override
    public String replaceFramebufferSamplePhase(String phase) {
        String previous = framebufferSamplePhase;
        framebufferSamplePhase = phase;
        return previous;
    }

    @Override
    public void restoreFramebufferSamplePhase(String phase) {
        framebufferSamplePhase = phase;
    }

    @Override
    public void logWhiteScreenProbe(String label) {
        if (!isEnabled()) {
            return;
        }

        long now = clock.getAsLong();
        Long previous = probeTimes.get(List.of("white", label));
        if (previous != null && now - previous < 1_000_000_000L) {
            return;
        }
        probeTimes.put(List.of("white", label), now);

        try (PixelReadSession sample = reader.open()) {
            viewport.clear();
            gl.integers(GL11.GL_VIEWPORT, viewport);
            int width = Math.max(1, viewport.get(2));
            int height = Math.max(1, viewport.get(3));

            int[][] pixels = new int[5][4];
            readPixelUnsignedByte(sample, width / 2, height / 2, pixels[0]);
            readPixelUnsignedByte(sample, width / 4, height / 4, pixels[1]);
            readPixelUnsignedByte(sample, (width * 3) / 4, height / 4, pixels[2]);
            readPixelUnsignedByte(sample, width / 4, (height * 3) / 4, pixels[3]);
            readPixelUnsignedByte(sample, (width * 3) / 4, (height * 3) / 4, pixels[4]);

            int minR = 255;
            int minG = 255;
            int minB = 255;
            int maxR = 0;
            int maxG = 0;
            int maxB = 0;
            for (int[] pixel : pixels) {
                minR = Math.min(minR, pixel[0]);
                minG = Math.min(minG, pixel[1]);
                minB = Math.min(minB, pixel[2]);
                maxR = Math.max(maxR, pixel[0]);
                maxG = Math.max(maxG, pixel[1]);
                maxB = Math.max(maxB, pixel[2]);
            }

            boolean white = minR >= 245 && minG >= 245 && minB >= 245;
            boolean solid = maxR - minR <= 3 && maxG - minG <= 3 && maxB - minB <= 3;
            long count = whiteCounts.merge(label, 1L, Long::sum);

            MainFramebuffer main = mainFramebuffer.get();
            int mainFbo = main.framebuffer();
            int mainTex = main.texture();
            int mainWidth = main.width();
            int mainHeight = main.height();

            output.log(Level.INFO,
                "white-screen-probe label={} count={} white={} solid={} fb={} readFb={} drawFb={} drawBuffer={} readBuffer={} program={} vao={} activeTex={} tex2D={} depthTest={} depthMask={} blend={} viewport=[{},{},{},{}] mainFbo={} mainTex={} mainSize={}x{} display={}x{} pixels=[({}, {}, {}, {}) ({}, {}, {}, {}) ({}, {}, {}, {}) ({}, {}, {}, {}) ({}, {}, {}, {})]", null,
                label,
                count,
                white,
                solid,
                gl.integer(GL30.GL_FRAMEBUFFER_BINDING),
                gl.integer(GL30.GL_READ_FRAMEBUFFER_BINDING),
                gl.integer(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
                gl.integer(GL11.GL_DRAW_BUFFER),
                gl.integer(GL11.GL_READ_BUFFER),
                gl.integer(GL20.GL_CURRENT_PROGRAM),
                gl.integer(GL30.GL_VERTEX_ARRAY_BINDING),
                gl.integer(GL13.GL_ACTIVE_TEXTURE),
                gl.integer(GL11.GL_TEXTURE_BINDING_2D),
                gl.enabled(GL11.GL_DEPTH_TEST),
                gl.bool(GL11.GL_DEPTH_WRITEMASK),
                gl.enabled(GL11.GL_BLEND),
                viewport.get(0),
                viewport.get(1),
                viewport.get(2),
                viewport.get(3),
                mainFbo,
                mainTex,
                mainWidth,
                mainHeight,
                main.displayWidth(),
                main.displayHeight(),
                pixels[0][0], pixels[0][1], pixels[0][2], pixels[0][3],
                pixels[1][0], pixels[1][1], pixels[1][2], pixels[1][3],
                pixels[2][0], pixels[2][1], pixels[2][2], pixels[2][3],
                pixels[3][0], pixels[3][1], pixels[3][2], pixels[3][3],
                pixels[4][0], pixels[4][1], pixels[4][2], pixels[4][3]
            );
        } catch (RuntimeException failure) {
            output.log(Level.ERROR, "Pixel probe failed: logWhiteScreenProbe", failure);
        }
    }

    @Override
    public void logFullscreenSamplerSamples(String stageName, String sourceName, int program, boolean dhLoaded, boolean dhRendering) {
        if (!isEnabled()) {
            return;
        }

        if (framebufferSamplePhase == null) {
            return;
        }

        try (PixelReadSession sample = reader.open()) {
            String label = framebufferSamplePhase + ":" + stageName + ":" + sourceName + ":" + program;
            long count = textureCounts.merge(List.of(framebufferSamplePhase, stageName, sourceName, program), 1L, Long::sum);

            viewport.clear();
            gl.integers(GL11.GL_VIEWPORT, viewport);

            int previousFramebuffer = gl.integer(GL30.GL_FRAMEBUFFER_BINDING);
            int previousReadFramebuffer = gl.integer(GL30.GL_READ_FRAMEBUFFER_BINDING);
            int previousDrawFramebuffer = gl.integer(GL30.GL_DRAW_FRAMEBUFFER_BINDING);

            StringBuilder samples = new StringBuilder();
            appendSamplerTexture(sample, samples, program, "colortex0");
            appendSamplerTexture(sample, samples, program, "colortex1");
            appendSamplerTexture(sample, samples, program, "colortex2");
            appendSamplerTexture(sample, samples, program, "colortex3");
            appendSamplerTexture(sample, samples, program, "gcolor");
            appendSamplerTexture(sample, samples, program, "gaux1");
            appendSamplerTexture(sample, samples, program, "gaux2");
            appendSamplerTexture(sample, samples, program, "gaux3");
            appendSamplerTexture(sample, samples, program, "gaux4");
            appendSamplerBinding(samples, program, "colortex12");
            appendSamplerBinding(samples, program, "colortex14");
            appendSamplerBinding(samples, program, "depthtex0");
            appendSamplerBinding(samples, program, "depthtex1");
            appendSamplerBinding(samples, program, "depthtex2");
            appendSamplerBinding(samples, program, "dhDepthTex");
            appendSamplerBinding(samples, program, "dhDepthTex1");

            logDebugInfo(
                "fullscreen-sampler-sample label={} count={} fb={} readFb={} drawFb={} viewport=[{},{},{},{}] values[dhNearPlane={}, dhFarPlane={}, dhRenderDistance={}] dhState[loaded={}, renderingEnabled={}]{}",
                label,
                count,
                previousFramebuffer,
                previousReadFramebuffer,
                previousDrawFramebuffer,
                viewport.get(0),
                viewport.get(1),
                viewport.get(2),
                viewport.get(3),
                getFloatUniform(program, "dhNearPlane"),
                getFloatUniform(program, "dhFarPlane"),
                getIntUniform(program, "dhRenderDistance"),
                dhLoaded,
                dhRendering,
                samples
            );

        } catch (RuntimeException failure) {
            output.log(Level.ERROR, "Pixel probe failed: logFullscreenSamplerSamples", failure);
        }
    }

    @Override
    public void logCurrentFramebufferSamples(String label, int localColorAttachments) {
        if (!isEnabled() || localColorAttachments <= 0) {
            return;
        }

        if (framebufferSamplePhase == null) {
            return;
        }

        try (PixelReadSession sample = reader.open()) {
            String phasedLabel = framebufferSamplePhase + ":" + label;
            long count = framebufferCounts.merge(List.of(framebufferSamplePhase, label), 1L, Long::sum);
            viewport.clear();
            gl.integers(GL11.GL_VIEWPORT, viewport);
            int width = Math.max(1, viewport.get(2));
            int height = Math.max(1, viewport.get(3));
            int previousFramebuffer = gl.integer(GL30.GL_FRAMEBUFFER_BINDING);
            int previousReadFramebuffer = gl.integer(GL30.GL_READ_FRAMEBUFFER_BINDING);
            int previousDrawFramebuffer = gl.integer(GL30.GL_DRAW_FRAMEBUFFER_BINDING);

            StringBuilder samples = new StringBuilder();
            int attachmentCount = previousReadFramebuffer == 0 ? 1 : localColorAttachments;
            for (int attachment = 0; attachment < attachmentCount; attachment++) {
                sample.selectAttachment(attachment);
                samples.append(" att").append(attachment).append("[");
                appendPixel(sample, samples, width / 2, height / 2);
                samples.append(" ");
                appendPixel(sample, samples, width / 4, height / 4);
                samples.append(" ");
                appendPixel(sample, samples, (width * 3) / 4, height / 4);
                samples.append(" ");
                appendPixel(sample, samples, width / 4, (height * 3) / 4);
                samples.append(" ");
                appendPixel(sample, samples, (width * 3) / 4, (height * 3) / 4);
                samples.append("]");
            }

            logDebugInfo(
                "framebuffer-sample label={} count={} fb={} readFb={} drawFb={} viewport=[{},{},{},{}]{}",
                phasedLabel,
                count,
                previousFramebuffer,
                previousReadFramebuffer,
                previousDrawFramebuffer,
                viewport.get(0),
                viewport.get(1),
                viewport.get(2),
                viewport.get(3),
                samples
            );

        } catch (RuntimeException failure) {
            output.log(Level.ERROR, "Pixel probe failed: logCurrentFramebufferSamples", failure);
        }
    }

    @Override
    public void logCompositeChainPixels(String stage, String subject, Targets renderTargets) {
        if (!isCloudEnabled() || renderTargets == null || renderTargets.count() <= 14) {
            return;
        }

        Target target3 = renderTargets.get(3);
        Target target5 = renderTargets.get(5);
        Target target7 = renderTargets.get(7);
        Target target14 = renderTargets.get(14);
        if (target3 == null || target5 == null || target7 == null || target14 == null) return;

        try (PixelReadSession sample = reader.open()) {
            String label = "chain:" + stage + ":" + subject;
            long count = cloudCounts.merge(List.of("chain", stage, subject), 1L, Long::sum);

            StringBuilder builder = new StringBuilder();
            appendUpperScreenTargetPixels(sample, builder, "colortex3.main", target3.mainTexture(), target3.width(), target3.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex3.alt", target3.altTexture(), target3.width(), target3.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex5.main", target5.mainTexture(), target5.width(), target5.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex5.alt", target5.altTexture(), target5.width(), target5.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex7.main", target7.mainTexture(), target7.width(), target7.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex7.alt", target7.altTexture(), target7.width(), target7.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex14.main", target14.mainTexture(), target14.width(), target14.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex14.alt", target14.altTexture(), target14.width(), target14.height());

            output.log(Level.INFO, "composite-chain-sample label={} count={}{}", null, label, count, builder);

        } catch (RuntimeException failure) {
            output.log(Level.ERROR, "Pixel probe failed: logCompositeChainPixels", failure);
        }
    }

    @Override
    public void logCompositeDepthPixels(String stage, String subject, Targets renderTargets, int dhDepthTex, int dhDepthTex1) {
        if (!isCloudEnabled() || renderTargets == null || renderTargets.count() <= 12) {
            return;
        }

        Target target12 = renderTargets.get(12);
        if (target12 == null) return;
        try (PixelReadSession sample = reader.open()) {
            String label = "depth:" + stage + ":" + subject;
            long count = textureCounts.merge(List.of("depth", stage, subject), 1L, Long::sum);

            StringBuilder builder = new StringBuilder();
            appendUpperScreenTargetPixels(sample, builder, "colortex12.main", target12.mainTexture(), target12.width(), target12.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex12.alt", target12.altTexture(), target12.width(), target12.height());
            appendUpperScreenTargetPixels(sample, builder, "dhDepthTex", dhDepthTex, target12.width(), target12.height());
            appendUpperScreenTargetPixels(sample, builder, "dhDepthTex1", dhDepthTex1, target12.width(), target12.height());

            output.log(Level.INFO, "composite-depth-sample label={} count={}{}", null, label, count, builder);

        } catch (RuntimeException failure) {
            output.log(Level.ERROR, "Pixel probe failed: logCompositeDepthPixels", failure);
        }
    }

    @Override
    public void logCloudTerrainChainPixels(
        String stage,
        String subject,
        Targets renderTargets,
        int dhDepthTex,
        int dhDepthTex1
    ) {
        if (!isEnabled() || renderTargets == null || renderTargets.count() <= 14) {
            return;
        }
        if (!"composite3".equals(subject) && !"FINAL".equals(stage)) {
            return;
        }

        Target target3 = renderTargets.get(3);
        if (target3 == null) return;
        Target target10 = renderTargets.get(10);
        try (PixelReadSession sample = reader.open()) {
            String label = "cloud-terrain:" + stage + ":" + subject;
            long count = cloudCounts.merge(List.of("terrain", stage, subject), 1L, Long::sum);

            viewport.clear();
            gl.integers(GL11.GL_VIEWPORT, viewport);
            int width = Math.max(1, viewport.get(2));
            int height = Math.max(1, viewport.get(3));

            Texture depth0 = sample.texture(renderTargets.depth());
            Texture depth1 = sample.texture(renderTargets.depthNoTranslucents());
            Texture dhDepth0 = sample.texture(dhDepthTex);
            Texture dhDepth1 = sample.texture(dhDepthTex1);

            StringBuilder builder = new StringBuilder();
            int currentProgram = gl.integer(GL20.GL_CURRENT_PROGRAM);
            builder.append(" far=").append(getFloatUniform(currentProgram, "far"));
            builder.append(" viewWidth=").append(getFloatUniform(currentProgram, "viewWidth"));
            builder.append(" viewHeight=").append(getFloatUniform(currentProgram, "viewHeight"));
            builder.append(" dhLoaded=").append(renderTargets.dhLoaded());
            builder.append(" dhRendering=").append(renderTargets.dhRendering());
            builder.append(" dhNear=").append(getFloatUniform(currentProgram, "dhNearPlane"));
            builder.append(" dhFar=").append(getFloatUniform(currentProgram, "dhFarPlane"));
            builder.append(" dhRenderDistance=").append(getIntUniform(currentProgram, "dhRenderDistance"));
            builder.append(" viewport=").append(width).append("x").append(height);
            builder.append(" depth0Size=").append(depth0 != null ? depth0.width() + "x" + depth0.height() + ",format=0x" + Integer.toHexString(depth0.internalFormat()) : "missing");
            builder.append(" dhDepth0Size=").append(dhDepth0 != null ? dhDepth0.width() + "x" + dhDepth0.height() + ",format=0x" + Integer.toHexString(dhDepth0.internalFormat()) : "missing");

            float[][] points = {
                {0.5f, 0.25f},
                {0.5f, 0.45f},
                {0.5f, 0.50f},
                {0.5f, 0.55f},
                {0.5f, 0.75f},
                {0.25f, 0.50f},
                {0.75f, 0.50f}
            };

            for (float[] point : points) {
                int x = (int) (point[0] * width);
                int y = (int) (point[1] * height);

                builder.append("\n point=").append(point[0]).append(",").append(point[1])
                    .append(" viewport=(").append(x).append(",").append(y).append(")");
                appendDepthPixel(sample, builder, "depthtex0", depth0, x, y);
                appendDepthPixel(sample, builder, "depthtex1", depth1, x, y);
                appendDepthPixel(sample, builder, "dhDepthTex", dhDepth0, x, y);
                appendDepthPixel(sample, builder, "dhDepthTex1", dhDepth1, x, y);
                appendTargetPixel(sample, builder, "colortex3.main", target3.mainTexture(), x, y);
                appendTargetPixel(sample, builder, "colortex3.alt", target3.altTexture(), x, y);
                if (target10 != null) {
                    appendTargetPixel(sample, builder, "colortex10.main", target10.mainTexture(), x, y);
                    appendTargetPixel(sample, builder, "colortex10.alt", target10.altTexture(), x, y);
                }
                appendCurrentFramebufferPixel(sample, builder, "fbo", x, y);
                appendCurrentDepthPixel(sample, builder, "fboDepth", x, y);
            }

            logDebugInfo("cloud-terrain-chain label={} count={}{}", label, count, builder);

        } catch (RuntimeException failure) {
            output.log(Level.ERROR, "Pixel probe failed: logCloudTerrainChainPixels", failure);
        }
    }

    @Override
    public void logCloudControlPixels(String stage, String subject, Targets renderTargets) {
        if (!isCloudEnabled() || renderTargets == null || renderTargets.count() <= 14) {
            return;
        }

        Target target0 = renderTargets.get(0);
        Target target4 = renderTargets.get(4);
        Target target14 = renderTargets.get(14);
        if (target0 == null || target4 == null || target14 == null) return;
        try (PixelReadSession sample = reader.open()) {
            String label = stage + ":" + subject;
            long count = cloudCounts.merge(List.of("control", stage, subject), 1L, Long::sum);

            StringBuilder builder = new StringBuilder();
            appendTargetPixel(sample, builder, "colortex4.main", target4.mainTexture(), 0, 37);
            appendTargetPixel(sample, builder, "colortex4.main", target4.mainTexture(), 1, 37);
            appendTargetPixel(sample, builder, "colortex4.main", target4.mainTexture(), 6, 37);
            appendTargetPixel(sample, builder, "colortex4.main", target4.mainTexture(), 1, 1);
            appendTargetPixel(sample, builder, "colortex4.main", target4.mainTexture(), 2, 1);
            appendTargetPixel(sample, builder, "colortex4.main", target4.mainTexture(), 3, 1);
            appendTargetPixel(sample, builder, "colortex4.alt", target4.altTexture(), 0, 37);
            appendTargetPixel(sample, builder, "colortex4.alt", target4.altTexture(), 1, 37);
            appendTargetPixel(sample, builder, "colortex4.alt", target4.altTexture(), 6, 37);
            appendTargetPixel(sample, builder, "colortex4.alt", target4.altTexture(), 1, 1);
            appendTargetPixel(sample, builder, "colortex4.alt", target4.altTexture(), 2, 1);
            appendTargetPixel(sample, builder, "colortex4.alt", target4.altTexture(), 3, 1);
            appendUpperScreenTargetPixels(sample, builder, "colortex0.main", target0.mainTexture(), target0.width(), target0.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex0.alt", target0.altTexture(), target0.width(), target0.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex14.main", target14.mainTexture(), target14.width(), target14.height());
            appendUpperScreenTargetPixels(sample, builder, "colortex14.alt", target14.altTexture(), target14.width(), target14.height());

            output.log(Level.INFO, "cloud-control-sample label={} count={}{}", null, label, count, builder);

        } catch (RuntimeException failure) {
            output.log(Level.ERROR, "Pixel probe failed: logCloudControlPixels", failure);
        }
    }

    @Override
    public void logFramebufferOutputState(
        String label,
        int framebufferTexture,
        int framebufferWidth,
        int framebufferHeight,
        int framebufferTextureWidth,
        int framebufferTextureHeight,
        int outputWidth,
        int outputHeight,
        boolean disableBlend
    ) {
        if (!isEnabled()) {
            return;
        }

        long now = clock.getAsLong();
        Long previous = probeTimes.get(List.of("output", label));
        if (previous != null && now - previous < 1_000_000_000L) {
            return;
        }
        probeTimes.put(List.of("output", label), now);

        try (PixelReadSession sample = reader.open()) {
            viewport.clear();
            gl.integers(GL11.GL_VIEWPORT, viewport);

            int previousFramebuffer = gl.integer(GL30.GL_FRAMEBUFFER_BINDING);
            int previousReadFramebuffer = gl.integer(GL30.GL_READ_FRAMEBUFFER_BINDING);
            int previousDrawFramebuffer = gl.integer(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int previousReadBuffer = gl.integer(GL11.GL_READ_BUFFER);
            int previousActiveTexture = gl.integer(GL13.GL_ACTIVE_TEXTURE);

            StringBuilder framebufferPixels = new StringBuilder();
            int readWidth = Math.max(1, viewport.get(2));
            int readHeight = Math.max(1, viewport.get(3));
            framebufferPixels.append("[");
            appendPixel(sample, framebufferPixels, readWidth / 2, readHeight / 2);
            framebufferPixels.append(" ");
            appendPixel(sample, framebufferPixels, readWidth / 4, readHeight / 4);
            framebufferPixels.append(" ");
            appendPixel(sample, framebufferPixels, (readWidth * 3) / 4, readHeight / 4);
            framebufferPixels.append(" ");
            appendPixel(sample, framebufferPixels, readWidth / 4, (readHeight * 3) / 4);
            framebufferPixels.append(" ");
            appendPixel(sample, framebufferPixels, (readWidth * 3) / 4, (readHeight * 3) / 4);
            framebufferPixels.append("]");

            StringBuilder texturePixels = new StringBuilder();
            if (framebufferTexture > 0) {
                appendTexturePixels(sample, texturePixels, framebufferTexture);
            } else {
                texturePixels.append(",missing");
            }

            ByteBuffer colorMask = BufferUtils.createByteBuffer(4);
            gl.booleans(GL11.GL_COLOR_WRITEMASK, colorMask);
            float uMax = framebufferTextureWidth <= 0 ? -1.0F : (float) framebufferWidth / (float) framebufferTextureWidth;
            float vMax = framebufferTextureHeight <= 0 ? -1.0F : (float) framebufferHeight / (float) framebufferTextureHeight;
            final var blend = GLStateManager.getBlendState();
            output.log(Level.INFO,
                "framebuffer-output-state label={} fb={} readFb={} drawFb={} drawBuffer={} readBuffer={} program={} vao={} activeTex={} tex2D={} texUnits[0={},1={},2={},3={}] tex2DEnabled[0={},1={},2={},3={}] depthTest={} depthMask={} blend={} blendFunc=[{},{},{},{}] colorMask=[{},{},{},{}] viewport=[{},{},{},{}] framebufferTex={} fbSize={}x{} texSize={}x{} output={}x{} uvMax=[{},{}] disableBlend={} framebufferPixels={} texture{} matrices[projection={}, modelview={}, texture={}]", null,
                label,
                previousFramebuffer,
                previousReadFramebuffer,
                previousDrawFramebuffer,
                gl.integer(GL11.GL_DRAW_BUFFER),
                previousReadBuffer,
                gl.integer(GL20.GL_CURRENT_PROGRAM),
                gl.integer(GL30.GL_VERTEX_ARRAY_BINDING),
                previousActiveTexture,
                gl.integer(GL11.GL_TEXTURE_BINDING_2D),
                getBoundTexture2D(0),
                getBoundTexture2D(1),
                getBoundTexture2D(2),
                getBoundTexture2D(3),
                GLStateManager.getTextures().getTextureUnitStates(0).isEnabled(),
                GLStateManager.getTextures().getTextureUnitStates(1).isEnabled(),
                GLStateManager.getTextures().getTextureUnitStates(2).isEnabled(),
                GLStateManager.getTextures().getTextureUnitStates(3).isEnabled(),
                gl.enabled(GL11.GL_DEPTH_TEST),
                gl.bool(GL11.GL_DEPTH_WRITEMASK),
                gl.enabled(GL11.GL_BLEND),
                blend.getSrcRgb(),
                blend.getDstRgb(),
                blend.getSrcAlpha(),
                blend.getDstAlpha(),
                colorMask.get(0) != 0,
                colorMask.get(1) != 0,
                colorMask.get(2) != 0,
                colorMask.get(3) != 0,
                viewport.get(0),
                viewport.get(1),
                viewport.get(2),
                viewport.get(3),
                framebufferTexture,
                framebufferWidth,
                framebufferHeight,
                framebufferTextureWidth,
                framebufferTextureHeight,
                outputWidth,
                outputHeight,
                uMax,
                vMax,
                disableBlend,
                framebufferPixels,
                texturePixels,
                getMatrixModeMatrix(GL11.GL_PROJECTION_MATRIX),
                getMatrixModeMatrix(GL11.GL_MODELVIEW_MATRIX),
                getMatrixModeMatrix(GL11.GL_TEXTURE_MATRIX)
            );
        } catch (RuntimeException failure) {
            output.log(Level.ERROR, "Pixel probe failed: logFramebufferOutputState", failure);
        }
    }

    private void appendUpperScreenTargetPixels(PixelReadSession sample, StringBuilder builder, String name, int texture, int width, int height) {
        int centerX = Math.max(0, width / 2);
        int quarterX = Math.max(0, width / 4);
        int threeQuarterX = Math.max(0, (width * 3) / 4);
        int upperY = Math.max(0, (height * 3) / 4);
        int topY = Math.max(0, (height * 7) / 8);

        appendTargetPixel(sample, builder, name, texture, centerX, upperY);
        appendTargetPixel(sample, builder, name, texture, quarterX, upperY);
        appendTargetPixel(sample, builder, name, texture, threeQuarterX, upperY);
        appendTargetPixel(sample, builder, name, texture, centerX, topY);
    }

    private int getSamplerUniform(int program, String name) {
        if (program <= 0) {
            return -1;
        }

        int location = gl.uniformLocation(program, name);
        if (location < 0) {
            return -1;
        }

        return gl.uniformInt(program, location);
    }

    private int getIntUniform(int program, String name) {
        if (program <= 0) {
            return -1;
        }

        int location = gl.uniformLocation(program, name);
        if (location < 0) {
            return -1;
        }

        return gl.uniformInt(program, location);
    }

    private float getFloatUniform(int program, String name) {
        if (program <= 0) {
            return -1.0F;
        }

        int location = gl.uniformLocation(program, name);
        if (location < 0) {
            return -1.0F;
        }

        return gl.uniformFloat(program, location);
    }

    private String getMatrixModeMatrix(int pname) {
        FloatBuffer values = BufferUtils.createFloatBuffer(16);
        gl.floats(pname, values);
        return String.format(
            Locale.ROOT,
            "[%.4f,%.4f,%.4f,%.4f|%.4f,%.4f,%.4f,%.4f|%.4f,%.4f,%.4f,%.4f|%.4f,%.4f,%.4f,%.4f]",
            values.get(0),
            values.get(1),
            values.get(2),
            values.get(3),
            values.get(4),
            values.get(5),
            values.get(6),
            values.get(7),
            values.get(8),
            values.get(9),
            values.get(10),
            values.get(11),
            values.get(12),
            values.get(13),
            values.get(14),
            values.get(15)
        );
    }

    private int getBoundTexture2D(int unit) {
        int previous = gl.integer(GL13.GL_ACTIVE_TEXTURE);
        try {
            gl.activeTexture(GL13.GL_TEXTURE0 + unit);
            return gl.integer(GL11.GL_TEXTURE_BINDING_2D);
        } finally {
            gl.activeTexture(previous);
        }
    }

    private void appendSamplerTexture(PixelReadSession sample, StringBuilder builder, int program, String samplerName) {
        int unit = getSamplerUniform(program, samplerName);
        if (unit < 0) {
            return;
        }

        int texture = getBoundTexture2D(unit);
        builder.append(" ").append(samplerName).append("[unit=").append(unit).append(",tex=").append(texture);

        if (texture > 0) {
            appendTexturePixels(sample, builder, texture);
        }

        builder.append("]");
    }

    private void appendSamplerBinding(StringBuilder builder, int program, String samplerName) {
        int unit = getSamplerUniform(program, samplerName);
        if (unit < 0) {
            return;
        }

        builder.append(" ").append(samplerName)
            .append("[unit=").append(unit)
            .append(",tex=").append(getBoundTexture2D(unit))
            .append("]");
    }

    private void appendTexturePixels(PixelReadSession sample, StringBuilder builder, int textureId) {
        Texture texture = sample.texture(textureId);
        if (texture == null) {
            builder.append(",missing");
            return;
        }
        builder.append(",size=").append(texture.width()).append("x").append(texture.height()).append(",pixels[");
        int[][] points = {{2, 2}, {1, 1}, {3, 1}, {1, 3}, {3, 3}};
        for (int i = 0; i < points.length; i++) {
            if (i > 0) builder.append(" ");
            appendColor(builder, sample.color(texture, texture.width() * points[i][0] / 4,
                texture.height() * points[i][1] / 4));
        }
        builder.append("]");
    }

    private void appendTargetPixel(PixelReadSession sample, StringBuilder builder, String name, int textureId, int x, int y) {
        builder.append(" ").append(name).append("@(").append(x).append(",").append(y).append(")=");
        Texture texture = sample.texture(textureId);
        if (texture == null) {
            builder.append("missing");
            return;
        }
        appendColor(builder, sample.color(texture, x, y));
    }

    private void appendDepthPixel(PixelReadSession sample, StringBuilder builder, String name, Texture texture, int x, int y) {
        builder.append(" ").append(name).append("@(").append(x).append(",").append(y).append(")=");
        if (texture == null) {
            builder.append("missing");
            return;
        }
        Float depth = sample.depth(texture, x, y);
        builder.append(depth == null ? "unavailable" : "(" + formatFloat(depth) + ")");
    }

    private void appendCurrentFramebufferPixel(PixelReadSession sample, StringBuilder builder, String name, int x, int y) {
        int absoluteX = viewport.get(0) + x;
        int absoluteY = viewport.get(1) + y;
        builder.append(" ").append(name).append("@(").append(absoluteX).append(",").append(absoluteY).append(")=");
        sample.selectAttachment(0);
        appendColor(builder, sample.currentColor(absoluteX, absoluteY));
    }

    private void appendCurrentDepthPixel(PixelReadSession sample, StringBuilder builder, String name, int x, int y) {
        int absoluteX = viewport.get(0) + x;
        int absoluteY = viewport.get(1) + y;
        builder.append(" ").append(name).append("@(").append(absoluteX).append(",").append(absoluteY).append(")=");
        Float depth = sample.currentDepth(absoluteX, absoluteY);
        builder.append(depth == null ? "no-depth-attachment" : "(" + formatFloat(depth) + ")");
    }

    private void appendPixel(PixelReadSession sample, StringBuilder builder, int x, int y) {
        int[] pixel = sample.currentBytes(viewport.get(0) + x, viewport.get(1) + y);
        builder.append("(").append(pixel[0]).append(",").append(pixel[1]).append(",")
            .append(pixel[2]).append(",").append(pixel[3]).append(")");
    }

    private void readPixelUnsignedByte(PixelReadSession sample, int x, int y, int[] result) {
        int[] pixel = sample.currentBytes(viewport.get(0) + x, viewport.get(1) + y);
        System.arraycopy(pixel, 0, result, 0, 4);
    }

    private void appendColor(StringBuilder builder, float[] pixel) {
        if (pixel == null) {
            builder.append("unavailable");
            return;
        }
        builder.append("(").append(formatFloat(pixel[0])).append(",").append(formatFloat(pixel[1]))
            .append(",").append(formatFloat(pixel[2])).append(",").append(formatFloat(pixel[3])).append(")");
    }

    private String formatFloat(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            return Float.toString(value);
        }

        return String.format(Locale.ROOT, "%.4f", value);
    }
}
