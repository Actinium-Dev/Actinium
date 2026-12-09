import java.io.File;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.ServiceLoader;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;

/** Runs the diagnostic provider through the production LaunchClassLoader. */
public final class JgdtArtifactProbe {
    public static void main(String[] args) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (String path : System.getProperty("java.class.path").split(File.pathSeparator)) {
            urls.add(new File(path).toURI().toURL());
        }
        try (LaunchClassLoader loader = new LaunchClassLoader(urls.toArray(new URL[0]))) {
            Launch.blackboard = new HashMap<>();
            Launch.classLoader = loader;
            Runnable probe = ServiceLoader.load(Runnable.class, loader).findFirst().orElseThrow();
            if (probe.getClass().getClassLoader() != loader) throw new AssertionError("Wrong diagnostic class loader");
            probe.run();
        }
    }
}
