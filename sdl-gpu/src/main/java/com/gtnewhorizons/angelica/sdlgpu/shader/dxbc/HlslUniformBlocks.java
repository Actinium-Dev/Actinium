package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

/** HLSL packoffset applies only to top-level members. Nested std140 layouts need byte offsets. */
final class HlslUniformBlocks {
    private record Block(int id, int binding, int rows) {}

    private final List<Block> blocks = new ArrayList<>();
    private final int space;

    HlslUniformBlocks(long compiler, long resources, int space, MemoryStack stack) {
        this.space = space;
        SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER, stack, (index, block) -> {
            long type = Spvc.spvc_compiler_get_type_handle(compiler, block.base_type_id());
            if (!containsStructure(compiler, type) || !hasWordComponents(compiler, type)) return;
            var size = stack.pointers(0);
            if (Spvc.spvc_compiler_get_declared_struct_size(compiler, type, size) != Spvc.SPVC_SUCCESS) {
                throw new IllegalStateException("Cannot read uniform block size for " + block.nameString());
            }
            int binding = Spvc.spvc_compiler_get_decoration(compiler, block.id(), Spv.SpvDecorationBinding);
            blocks.add(new Block(block.id(), binding, Math.toIntExact((size.get(0) + 15) / 16)));
            // Only the temporary HLSL compiler sees a read-only storage block.
            Spvc.spvc_compiler_unset_decoration(compiler, block.base_type_id(), Spv.SpvDecorationBlock);
            Spvc.spvc_compiler_set_decoration(compiler, block.base_type_id(), Spv.SpvDecorationBufferBlock, 0);
            Spvc.spvc_compiler_set_decoration(compiler, block.id(), Spv.SpvDecorationNonWritable, 0);
            Spvc.spvc_compiler_set_name(compiler, block.id(), "actiniumUniform" + block.id());
        });
    }

    private static boolean containsStructure(long compiler, long type) {
        int members = Spvc.spvc_type_get_num_member_types(type);
        for (int i = 0; i < members; i++) {
            long member = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(type, i));
            if (Spvc.spvc_type_get_basetype(member) == Spvc.SPVC_BASETYPE_STRUCT) return true;
        }
        return false;
    }

    private static boolean hasWordComponents(long compiler, long type) {
        if (Spvc.spvc_type_get_basetype(type) != Spvc.SPVC_BASETYPE_STRUCT) return Spvc.spvc_type_get_bit_width(type) == 32;
        int members = Spvc.spvc_type_get_num_member_types(type);
        for (int i = 0; i < members; i++) {
            long member = Spvc.spvc_compiler_get_type_handle(compiler, Spvc.spvc_type_get_member_type(type, i));
            if (!hasWordComponents(compiler, member)) return false;
        }
        return true;
    }

    String restore(long compiler, String source) {
        for (Block block : blocks) {
            String name = Spvc.spvc_compiler_get_name(compiler, block.id());
            // Graphics stages emit only active resources.
            if (!Pattern.compile("\\b" + name + "\\b").matcher(source).find()) continue;
            var declaration = Pattern.compile("(?m)^ByteAddressBuffer " + name
                + "(\\[\\d+])? : register\\(t\\d+, space\\d+\\);").matcher(source);
            if (!declaration.find()) throw new IllegalStateException("Missing HLSL uniform declaration " + name);
            String array = declaration.group(1) == null ? "" : declaration.group(1);
            String body = source.substring(declaration.end());
            var types = new LinkedHashSet<String>();
            // Shader Model 6.7 emits a typed Load<T>. Preserve the return type through bit reinterpretation.
            var typed = Pattern.compile("\\b(" + name + "(?:\\[[^\\]]+])?)\\.Load<((?:float|u?int)[234]?)>\\(").matcher(body);
            body = typed.replaceAll(match -> {
                types.add(match.group(2));
                return match.group(1) + ".Load_" + match.group(2) + "(";
            });
            StringBuilder methods = new StringBuilder();
            for (String type : types) {
                String base = type.replaceAll("[234]$", "");
                methods.append(type).append(" Load_").append(type).append("(uint offset) { return as")
                    .append(base).append("(Load").append(type.substring(base.length())).append("(offset)); }\n");
            }
            // FXC miscompiles simultaneous dynamic row and component indexing. Select fixed swizzles after loading the row.
            String constantBuffer = """
                struct %sRows {
                    uint4 data[%d];
                    uint Load(uint offset) {
                        uint4 row = data[offset >> 4];
                        uint2 pair = (offset & 8) ? row.zw : row.xy;
                        return (offset & 4) ? pair.y : pair.x;
                    }
                    uint2 Load2(uint offset) { uint4 row = data[offset >> 4]; return (offset & 8) ? row.zw : row.xy; }
                    uint3 Load3(uint offset) { return data[offset >> 4].xyz; }
                    uint4 Load4(uint offset) { return data[offset >> 4]; }
                    %s
                };
                ConstantBuffer<%sRows> %s%s : register(b%d, space%d);
                """.formatted(name, block.rows(), methods, name, name, array, block.binding(), space);
            source = source.substring(0, declaration.start()) + constantBuffer + body;
        }
        return source;
    }
}
