package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.JNI;
import org.lwjgl.system.Library;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Pointer;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.system.libffi.FFICIF;

import java.nio.ByteBuffer;
import java.util.UUID;

import static org.lwjgl.system.APIUtil.apiGetFunctionAddress;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.system.libffi.LibFFI.*;

/** Compiles advanced texture instructions with IDxcCompiler3 from the DirectX Shader Compiler runtime. */
final class DxilCompiler {
    private static final SharedLibrary LIBRARY = Library.loadNative(DxilCompiler.class, "com.gtnewhorizons.angelica.sdlgpu", "dxcompiler");
    static final String LIBRARY_ID = ShaderCacheIO.libraryId(LIBRARY);
    private static final long CREATE = apiGetFunctionAddress(LIBRARY, "DxcCreateInstance");
    private static final UUID COMPILER = UUID.fromString("73e22d93-e6ce-47f3-b5bf-f0664f39c1b0");
    private static final UUID COMPILER3 = UUID.fromString("228b4687-5a6a-4730-900c-9702b2203f54");
    private static final UUID RESULT = UUID.fromString("58346cda-dde7-4497-9461-6f87af5e0659");
    private static final PointerBuffer ARG_TYPES = memAllocPointer(7);
    private static final FFICIF COMPILE = FFICIF.malloc();
    static {
        for (int i = 0; i < 7; i++) ARG_TYPES.put(i, (i == 3 ? ffi_type_uint32 : ffi_type_pointer).address());
        if (ffi_prep_cif(COMPILE, FFI_DEFAULT_ABI, ffi_type_sint32, ARG_TYPES) != FFI_OK)
            throw new IllegalStateException("Cannot prepare IDxcCompiler3.Compile");
    }

    private DxilCompiler() {}

    static ByteBuffer compile(String hlsl, String target) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var out = stack.callocPointer(1);
            check(JNI.invokePPPI(guid(stack, COMPILER), guid(stack, COMPILER3), memAddress(out), CREATE), "DxcCreateInstance");
            long compiler = out.get(0), result = 0, blob = 0;
            var source = memUTF8(hlsl, false);
            try {
                int ptr = Pointer.POINTER_SIZE;
                var input = stack.calloc(ptr, 3 * ptr);
                memPutAddress(memAddress(input), memAddress(source));
                memPutAddress(memAddress(input) + ptr, source.remaining());
                input.putInt(2 * ptr, 65001);
                var args = stack.pointers(stack.UTF16("-E"), stack.UTF16("main"), stack.UTF16("-T"), stack.UTF16(target),
                    stack.UTF16("-HV"), stack.UTF16("2018"));
                var values = stack.pointers(memAddress(stack.pointers(compiler)), memAddress(stack.pointers(memAddress(input))),
                    memAddress(stack.pointers(memAddress(args))), memAddress(stack.ints(args.remaining())),
                    memAddress(stack.pointers(NULL)), memAddress(stack.pointers(guid(stack, RESULT))), memAddress(stack.pointers(memAddress(out))));
                var status = stack.callocInt(1);
                ffi_call(COMPILE, method(compiler, 3), memByteBuffer(memAddress(status), 4), values);
                check(status.get(0), "IDxcCompiler3.Compile");
                result = out.get(0);
                check(JNI.invokePPI(result, memAddress(status), method(result, 3)), "IDxcResult.GetStatus");
                if (status.get(0) < 0) {
                    check(JNI.invokePPI(result, memAddress(out), method(result, 5)), "IDxcResult.GetErrorBuffer");
                    blob = out.get(0);
                    throw new IllegalArgumentException("DXC " + target + ": " + (blob == 0 ? Integer.toHexString(status.get(0)) : memUTF8(buffer(blob))));
                }
                check(JNI.invokePPI(result, memAddress(out), method(result, 4)), "IDxcResult.GetResult");
                blob = out.get(0);
                ByteBuffer code = buffer(blob);
                return memAlloc(code.remaining()).put(code).flip();
            } finally {
                release(blob);
                release(result);
                release(compiler);
                memFree(source);
            }
        }
    }

    private static long guid(MemoryStack stack, UUID uuid) {
        long high = uuid.getMostSignificantBits(), low = uuid.getLeastSignificantBits();
        var id = stack.malloc(16).putInt((int) (high >>> 32)).putShort((short) (high >>> 16)).putShort((short) high);
        for (int i = 7; i >= 0; i--) id.put((byte) (low >>> (8 * i)));
        return memAddress(id.flip());
    }

    private static long method(long object, int index) {
        return memGetAddress(memGetAddress(object) + (long) index * Pointer.POINTER_SIZE);
    }

    private static ByteBuffer buffer(long blob) {
        return memByteBuffer(JNI.invokePP(blob, method(blob, 3)), Math.toIntExact(JNI.invokePP(blob, method(blob, 4))));
    }

    private static void release(long object) {
        if (object != 0) JNI.invokePI(object, method(object, 2));
    }

    private static void check(int hr, String operation) {
        if (hr < 0) throw new IllegalStateException(operation + " failed with HRESULT 0x" + Integer.toHexString(hr));
    }
}
