package dhj.embeddedt.embeddium.impl.gl.shader;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public class ShaderConstants {
    public static final ShaderConstants EMPTY = ShaderConstants.builder().build();

    private final List<String> defines;

    private ShaderConstants(List<String> defines) {
        this.defines = defines;
    }

    public List<String> getDefineStrings() {
        return this.defines;
    }

    public static ShaderConstants.Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private static final String EMPTY_VALUE = "";

        private final Object2ObjectOpenHashMap<String, String> constants = new Object2ObjectOpenHashMap<>();

        private Builder() {

        }

        public ShaderConstants.Builder add(String name) {
            return this.add(name, EMPTY_VALUE);
        }

        public ShaderConstants.Builder add(String name, String value) {
            String prev = this.constants.get(name);

            if (prev != null) {
                throw new IllegalArgumentException("Constant " + name + " is already defined with value " + prev);
            }

            this.constants.put(name, value);
            return this;
        }

        public ShaderConstants build() {
            List<String> defines = new ObjectArrayList<>(this.constants.size());

            for (var iterator = FastutilIterators.fastIterator(this.constants); iterator.hasNext(); ) {
                var entry = iterator.next();
                String key = entry.getKey();
                String value = entry.getValue();

                if (value.isEmpty()) {
                    defines.add("#define " + key);
                } else {
                    defines.add("#define " + key + " " + value);
                }
            }

            return new ShaderConstants(Collections.unmodifiableList(defines));
        }

        public ShaderConstants.Builder addAll(Collection<String> defines) {
            final var size = defines.size();
            final Object[] array = defines instanceof ObjectArrayList<?> list ? list.elements() : null;
            Iterator<String> iterator = array == null ? defines.iterator() : null;
            for (int i = 0; i < size; i++) {
                String value = array == null ? iterator.next() : (String) array[i];
                this.add(value);
            }
            return this;
        }

        public ShaderConstants.Builder addAll(Map<String, String> defines) {
            defines.forEach(this::add);
            return this;
        }
    }
}
