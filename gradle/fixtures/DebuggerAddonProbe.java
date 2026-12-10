import com.dhj.actinium.debug.DebugExtension;
import com.dhj.actinium.debug.DebugEntrypoint;
import java.util.ServiceLoader;

public final class DebuggerAddonProbe {
    public static void main(String[] arguments) {
        if (DebugEntrypoint.isAvailable()) {
            throw new AssertionError("Debugger capability started enabled");
        }
        DebugEntrypoint.markCorePluginLoaded();
        if (!DebugEntrypoint.isAvailable()) {
            throw new AssertionError("Debugger core plugin did not enable diagnostics");
        }
        DebugExtension extension = ServiceLoader.load(DebugExtension.class).findFirst()
            .orElseThrow(() -> new AssertionError("Debugger extension provider was not discovered"));
        if (!extension.getClass().getName().equals("com.dhj.actinium.debug.DebuggerExtensionProvider")) {
            throw new AssertionError("Unexpected debugger extension: " + extension.getClass().getName());
        }
    }
}
