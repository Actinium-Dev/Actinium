package me.flashyreese.mods.reeses_sodium_options.client.search;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

public final class SearchIndex<T> implements SearchIndexContext<T> {
    private final List<T> items;
    private final List<String> normalizedTexts;
    private final List<Map<String, Integer>> documentTermCounts;
    private final Object2ObjectMap<String, IntArrayList> invertedIndex;
    private final Object2ObjectMap<String, Double> idfWeights;
    private final SearchNormalizer normalizer;
    private final NgramGenerator ngramGenerator;
    private final int maxResults;
    private final double minScore;
    private final boolean rerankWithEditDistance;
    private final int rerankLimit;
    private final double rerankWeight;

    private SearchIndex(Builder<T> builder) {
        this.normalizer = new SearchNormalizer(builder.foldDiacritics);
        this.ngramGenerator = new NgramGenerator(2, 3, true);
        this.items = new ObjectArrayList<>(builder.items.size());
        this.normalizedTexts = new ObjectArrayList<>(builder.items.size());
        this.documentTermCounts = new ObjectArrayList<>(builder.items.size());
        this.invertedIndex = new Object2ObjectOpenHashMap<>();
        this.idfWeights = new Object2ObjectOpenHashMap<>();
        this.maxResults = builder.maxResults;
        this.minScore = builder.minScore;
        this.rerankWithEditDistance = builder.rerankWithEditDistance;
        this.rerankLimit = builder.rerankLimit;
        this.rerankWeight = builder.rerankWeight;
        build(builder.items, builder.extractSearchableText);
    }

    public static <T> Builder<T> builder(Function<T, String> extractSearchableText) {
        return new Builder<>(extractSearchableText);
    }

    public SearchSession<T> newSession(String query) {
        return new SearchSession<>(this, query);
    }

    @Override
    public List<T> items() {
        return this.items;
    }

    @Override
    public List<String> normalizedTexts() {
        return this.normalizedTexts;
    }

    @Override
    public List<Map<String, Integer>> documentTermCounts() {
        return this.documentTermCounts;
    }

    @Override
    public Map<String, IntArrayList> invertedIndex() {
        return this.invertedIndex;
    }

    @Override
    public Map<String, Double> idfWeights() {
        return this.idfWeights;
    }

    @Override
    public SearchNormalizer normalizer() {
        return this.normalizer;
    }

    @Override
    public NgramGenerator ngramGenerator() {
        return this.ngramGenerator;
    }

    @Override
    public int maxResults() {
        return this.maxResults;
    }

    @Override
    public double minScore() {
        return this.minScore;
    }

    @Override
    public boolean rerankWithEditDistance() {
        return this.rerankWithEditDistance;
    }

    @Override
    public int rerankLimit() {
        return this.rerankLimit;
    }

    @Override
    public double rerankWeight() {
        return this.rerankWeight;
    }

    public int size() {
        return this.items.size();
    }

    private void build(ObjectArrayList<T> sourceItems, Function<T, String> extractSearchableText) {
        final var itemCount = sourceItems.size();
        final Object[] itemArray = sourceItems.elements();
        for (int i = 0; i < itemCount; i++) {
            T item = (T) itemArray[i];
            String rawText = extractSearchableText.apply(item);
            String normalized = this.normalizer.normalize(rawText);
            this.items.add(item);
            this.normalizedTexts.add(normalized);
            Map<String, Integer> termCounts = new Object2ObjectOpenHashMap<>();
            if (!normalized.isEmpty()) {
                List<String> grams = this.ngramGenerator.generate(normalized);
                Set<String> unique = new ObjectOpenHashSet<>(grams.size());
                final var gramSize = grams.size();
                final Object[] gramArray = grams instanceof ObjectArrayList<?> list ? list.elements() : null;
                for (int gramIndex = 0; gramIndex < gramSize; gramIndex++) {
                    String gram = gramArray == null ? grams.get(gramIndex) : (String) gramArray[gramIndex];
                    termCounts.merge(gram, 1, Integer::sum);
                    if (unique.add(gram)) {
                        this.invertedIndex.computeIfAbsent(gram, key -> new IntArrayList()).add(this.items.size() - 1);
                    }
                }
                for (String gram : unique) {
                    this.idfWeights.merge(gram, 1.0, Double::sum);
                }
            }
            this.documentTermCounts.add(termCounts);
        }
        int totalDocs = Math.max(1, this.items.size());
        for (var iterator = FastutilIterators.fastIterator(this.idfWeights); iterator.hasNext(); ) {
            var entry = iterator.next();
            double df = entry.getValue();
            double idf = Math.log((totalDocs + 1.0) / (df + 1.0)) + 1.0;
            entry.setValue(idf);
        }
    }

    public static final class Builder<T> {
        private final Function<T, String> extractSearchableText;
        private final ObjectArrayList<T> items = new ObjectArrayList<>();
        private boolean foldDiacritics;
        private int maxResults = 10;
        private double minScore = 0.15;
        private boolean rerankWithEditDistance = true;
        private int rerankLimit = 50;
        private double rerankWeight = 0.1;

        private Builder(Function<T, String> extractSearchableText) {
            this.extractSearchableText = Objects.requireNonNull(extractSearchableText, "extractSearchableText");
        }

        public Builder<T> add(T item) {
            this.items.add(item);
            return this;
        }

        public Builder<T> addAll(List<T> items) {
            this.items.addAll(items);
            return this;
        }

        public Builder<T> foldDiacritics(boolean foldDiacritics) {
            this.foldDiacritics = foldDiacritics;
            return this;
        }

        public Builder<T> maxResults(int maxResults) {
            this.maxResults = Math.max(1, maxResults);
            return this;
        }

        public Builder<T> minScore(double minScore) {
            this.minScore = Math.max(0.0, minScore);
            return this;
        }

        public Builder<T> rerankWithEditDistance(boolean rerankWithEditDistance) {
            this.rerankWithEditDistance = rerankWithEditDistance;
            return this;
        }

        public Builder<T> rerankLimit(int rerankLimit) {
            this.rerankLimit = Math.max(1, rerankLimit);
            return this;
        }

        public Builder<T> rerankWeight(double rerankWeight) {
            this.rerankWeight = Math.max(0.0, rerankWeight);
            return this;
        }

        public SearchIndex<T> build() {
            return new SearchIndex<>(this);
        }
    }
}
