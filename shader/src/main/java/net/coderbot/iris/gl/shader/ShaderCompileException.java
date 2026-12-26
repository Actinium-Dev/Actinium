package net.coderbot.iris.gl.shader;

import lombok.Getter;

import java.util.concurrent.CompletionException;

@Getter
public final class ShaderCompileException extends IllegalStateException {
    private final String file;
    private final String log;

    public ShaderCompileException(String file, String log) {
        super(file + ": " + log);
        this.file = file;
        this.log = log;
    }

    public ShaderCompileException(String file, Throwable cause) {
        super("Could not build shader program " + file, cause);
        this.file = file;
        this.log = "";
    }

    /** A stage failure already identifies its source more precisely than the enclosing program. */
    public static ShaderCompileException wrap(String name, RuntimeException error) {
        if (error instanceof ShaderCompileException failure) return failure;
        if (error instanceof CompletionException && error.getCause() instanceof ShaderCompileException failure) return failure;
        return new ShaderCompileException(name, error);
    }
}
