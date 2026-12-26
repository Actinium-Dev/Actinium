package com.gtnewhorizons.angelica.sdlgpu.pipeline;

import com.gtnewhorizons.angelica.sdlgpu.resource.PixelOps;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUStorageTextureReadWriteBinding;
import org.lwjgl.system.MemoryStack;

import static org.lwjgl.sdl.SDLGPU.*;

public final class IntegerMipmapPass {
    private final ShaderManager shaders;
    private final Int2IntOpenHashMap programs = new Int2IntOpenHashMap();

    public IntegerMipmapPass(ShaderManager shaders) {
        this.shaders = shaders;
    }

    public void generate(long commandBuffer, int format, long source, long target, int width, int height) {
        int program = programs.get(format);
        if (program == 0) {
            program = compile(format);
            programs.put(format, program);
        }
        long pipeline = shaders.getProgram(program).sdlComputePipeline;
        try (var stack = MemoryStack.stackPush()) {
            var output = SDL_GPUStorageTextureReadWriteBinding.calloc(1, stack);
            var input = stack.pointers(source);
            output.get(0).texture(target);
            long pass = SDL_BeginGPUComputePass(commandBuffer, output, null);
            if (pass == 0) throw new IllegalStateException("Integer mipmap pass: " + SDLError.SDL_GetError());
            try {
                SDL_BindGPUComputePipeline(pass, pipeline);
                SDL_BindGPUComputeStorageTextures(pass, 0, input);
                SDL_DispatchGPUCompute(pass, (width + 7) / 8, (height + 7) / 8, 1);
            } finally {
                SDL_EndGPUComputePass(pass);
            }
        }
    }

    private int compile(int format) {
        boolean unsigned = PixelOps.isSdlFormatUnsignedInteger(format);
        String channels = switch (Integer.bitCount(PixelOps.colorComponentMask(format))) {
            case 1 -> "r";
            case 2 -> "rg";
            default -> "rgba";
        };
        String layout = channels + PixelOps.colorChannelBits(format, 0) + (unsigned ? "ui" : "i");
        int shader = shaders.createShader(GL43.GL_COMPUTE_SHADER);
        int program = shaders.createProgram();
        try {
            shaders.shaderSource(shader, """
                #version 460 core
                layout(local_size_x = 8, local_size_y = 8) in;
                layout(binding = 0, %1$s) readonly uniform %2$simage2D src;
                layout(binding = 1, %1$s) writeonly uniform %2$simage2D dst;
                void main() {
                    ivec2 p = ivec2(gl_GlobalInvocationID.xy);
                    ivec2 size = imageSize(dst);
                    if (any(greaterThanEqual(p, size))) return;
                    ivec2 coord = (2 * p + 1) * imageSize(src) / (2 * size);
                    imageStore(dst, p, imageLoad(src, coord));
                }
                """.formatted(layout, unsigned ? "u" : "i"));
            shaders.compileShader(shader);
            if (!shaders.isCompiled(shader)) throw new IllegalStateException(shaders.getShaderInfoLog(shader));
            shaders.attachShader(program, shader);
            shaders.linkProgram(program);
            var linked = shaders.getProgram(program);
            if (!linked.linked || linked.sdlComputePipeline == 0) {
                throw new IllegalStateException("Integer mipmap " + layout + ": " + linked.infoLog);
            }
            return program;
        } catch (RuntimeException | Error e) {
            shaders.deleteProgram(program);
            throw e;
        } finally {
            shaders.deleteShader(shader);
        }
    }

    public void shutdown() {
        var ids = programs.values().iterator();
        while (ids.hasNext()) shaders.deleteProgram(ids.nextInt());
        programs.clear();
    }
}
