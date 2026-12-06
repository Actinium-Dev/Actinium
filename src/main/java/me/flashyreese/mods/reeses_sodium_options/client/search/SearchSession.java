package me.flashyreese.mods.reeses_sodium_options.client.search;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class SearchSession<T> {
    private final SearchIndexContext<T> index;
    private final String query;

    SearchSession(SearchIndexContext<T> index, String query) {
        this.index = index;
        this.query = query == null ? "" : query;
    }

    private static ObjectArrayList<String> splitTokens(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) {
            return new ObjectArrayList<>();
        }

        ObjectArrayList<String> tokens = new ObjectArrayList<>();
        for (String token : normalizedText.split(" ")) {
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }

        return tokens;
    }

    private boolean matchesQueryTokens(String normalizedQuery, String normalizedDoc, Map<String, Integer> docTerms) {
        ObjectArrayList<String> queryTokens = splitTokens(normalizedQuery);
        if (queryTokens.isEmpty()) {
            return false;
        }

        ObjectArrayList<String> docTokens = splitTokens(normalizedDoc);
        if (docTokens.isEmpty()) {
            return false;
        }

        final var queryTokenCount = queryTokens.size();
        final Object[] queryTokenArray = queryTokens.elements();
        for (int i = 0; i < queryTokenCount; i++) {
            String queryToken = (String) queryTokenArray[i];
            if (!matchesQueryToken(queryToken, docTokens, docTerms)) {
                return false;
            }
        }

        return true;
    }

    private boolean matchesQueryToken(String queryToken, ObjectArrayList<String> docTokens, Map<String, Integer> docTerms) {
        int queryLength = queryToken.codePointCount(0, queryToken.length());

        final var docTokenCount = docTokens.size();
        final Object[] docTokenArray = docTokens.elements();
        for (int i = 0; i < docTokenCount; i++) {
            String docToken = (String) docTokenArray[i];
            if (queryLength <= 2) {
                if (docToken.startsWith(queryToken)) {
                    return true;
                }
                continue;
            }

            if (docToken.contains(queryToken) || isCloseToken(queryToken, queryLength, docToken)) {
                return true;
            }
        }

        return tokenCoverage(queryToken, docTerms) >= minTokenCoverage(queryLength);
    }

    private boolean isCloseToken(String queryToken, int queryLength, String docToken) {
        int docLength = docToken.codePointCount(0, docToken.length());
        if (Math.abs(docLength - queryLength) > Math.max(1, queryLength / 3)) {
            return false;
        }

        return normalizedLevenshtein(queryToken, docToken) <= maxTokenDistance(queryLength);
    }

    public List<SearchResult<T>> results() {
        String normalizedQuery = this.index.normalizer().normalize(this.query);
        if (normalizedQuery.isEmpty()) {
            return List.of();
        }
        List<String> queryGrams = this.index.ngramGenerator().generate(normalizedQuery);
        if (queryGrams.isEmpty()) {
            return List.of();
        }
        Object2IntMap<String> queryTermCounts = new Object2IntOpenHashMap<>();
        final var gramSize = queryGrams.size();
        final Object[] gramArray = queryGrams instanceof ObjectArrayList<?> list ? list.elements() : null;
        for (int gramIndex = 0; gramIndex < gramSize; gramIndex++) {
            String gram = gramArray == null ? queryGrams.get(gramIndex) : (String) gramArray[gramIndex];
            queryTermCounts.put(gram, queryTermCounts.getInt(gram) + 1);
        }
        double queryWeightSum = 0.0;
        for (var iterator = FastutilIterators.fastIterator(queryTermCounts); iterator.hasNext(); ) {
            var entry = iterator.next();
            Double idf = this.index.idfWeights().get(entry.getKey());
            if (idf != null) {
                queryWeightSum += idf * entry.getIntValue();
            }
        }
        if (queryWeightSum == 0.0) {
            return List.of();
        }
        int totalDocs = this.index.size();
        boolean[] seen = new boolean[totalDocs];
        IntArrayList candidates = new IntArrayList();
        for (String gram : queryTermCounts.keySet()) {
            IntArrayList postings = this.index.invertedIndex().get(gram);
            if (postings == null) {
                continue;
            }
            final var docIdTraversalSize = postings.size();
            final var docIdTraversalArray = postings.elements();
            for (int docIdTraversalIndex = 0; docIdTraversalIndex < docIdTraversalSize; docIdTraversalIndex++) {
                int docId = docIdTraversalArray[docIdTraversalIndex];
                if (!seen[docId]) {
                    seen[docId] = true;
                    candidates.add(docId);
                }
            }
        }
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<SearchResult<T>> results = new ObjectArrayList<>();
        final var docIdTraversalSize = candidates.size();
        final var docIdTraversalArray = candidates.elements();
        for (int docIdTraversalIndex = 0; docIdTraversalIndex < docIdTraversalSize; docIdTraversalIndex++) {
            int docId = docIdTraversalArray[docIdTraversalIndex];
            String normalizedDoc = this.index.normalizedTexts().get(docId);
            if (normalizedDoc.isEmpty()) {
                continue;
            }
            Map<String, Integer> docTerms = this.index.documentTermCounts().get(docId);
            double overlap = 0.0;
            for (var iterator = FastutilIterators.fastIterator(queryTermCounts); iterator.hasNext(); ) {
                var entry = iterator.next();
                Integer docCount = docTerms.get(entry.getKey());
                if (docCount != null) {
                    double idf = this.index.idfWeights().getOrDefault(entry.getKey(), 0.0);
                    overlap += idf * Math.min(entry.getIntValue(), docCount);
                }
            }
            if (!this.matchesQueryTokens(normalizedQuery, normalizedDoc, docTerms)) {
                continue;
            }
            double score = overlap / queryWeightSum;
            score = applyBoosts(score, normalizedQuery, normalizedDoc);
            if (score >= this.index.minScore()) {
                results.add(new SearchResult<>(this.index.items().get(docId), score, docId));
            }
        }
        if (results.isEmpty()) {
            return List.of();
        }
        results.sort(Comparator.comparingDouble(SearchResult<T>::score).reversed()
                .thenComparingInt(SearchResult::documentId));
        if (this.index.rerankWithEditDistance()) {
            rerank(results, normalizedQuery);
        }
        if (results.size() > this.index.maxResults()) {
            return new ObjectArrayList<>(results.subList(0, this.index.maxResults()));
        }
        return results;
    }

    private double tokenCoverage(String token, Map<String, Integer> docTerms) {
        List<String> grams = this.index.ngramGenerator().generate(token);
        if (grams.isEmpty()) {
            return 0.0;
        }

        Object2IntMap<String> tokenTermCounts = new Object2IntOpenHashMap<>();
        final var gramSize = grams.size();
        final Object[] gramArray = grams instanceof ObjectArrayList<?> list ? list.elements() : null;
        for (int gramIndex = 0; gramIndex < gramSize; gramIndex++) {
            String gram = gramArray == null ? grams.get(gramIndex) : (String) gramArray[gramIndex];
            tokenTermCounts.put(gram, tokenTermCounts.getInt(gram) + 1);
        }

        int total = 0;
        int matched = 0;
        for (var iterator = FastutilIterators.fastIterator(tokenTermCounts); iterator.hasNext(); ) {
            var entry = iterator.next();
            int count = entry.getIntValue();
            total += count;
            matched += Math.min(count, docTerms.getOrDefault(entry.getKey(), 0));
        }

        return total == 0 ? 0.0 : matched / (double) total;
    }

    private static double minTokenCoverage(int queryLength) {
        if (queryLength <= 3) {
            return 0.75;
        }

        if (queryLength <= 5) {
            return 0.6;
        }

        return 0.5;
    }

    private static double maxTokenDistance(int queryLength) {
        if (queryLength <= 4) {
            return 0.25;
        }

        return 0.35;
    }

    private double applyBoosts(double baseScore, String query, String candidate) {
        double score = baseScore;
        if (candidate.equals(query)) {
            score += 0.6;
        } else if (candidate.startsWith(query)) {
            score += 0.3;
        } else if (candidate.contains(query)) {
            score += 0.15;
        }
        int lengthDiff = Math.abs(candidate.length() - query.length());
        int maxLength = Math.max(1, Math.max(candidate.length(), query.length()));
        score -= 0.05 * (lengthDiff / (double) maxLength);
        return score;
    }

    private void rerank(List<SearchResult<T>> results, String normalizedQuery) {
        int limit = Math.min(this.index.rerankLimit(), results.size());
        if (limit <= 1) {
            return;
        }
        ObjectArrayList<SearchResult<T>> subset = new ObjectArrayList<>(results.subList(0, limit));
        subset.sort(Comparator.comparingDouble((SearchResult<T> result) -> {
            String candidate = this.index.normalizedTexts().get(result.documentId());
            return -adjustedScore(result.score(), normalizedQuery, candidate);
        }).thenComparingInt(SearchResult::documentId));
        final Object[] array = subset.elements();
        for (int i = 0; i < limit; i++) {
            results.set(i, (SearchResult<T>) array[i]);
        }
    }

    private double adjustedScore(double base, String query, String candidate) {
        double distance = normalizedLevenshtein(query, candidate);
        return base + this.index.rerankWeight() * (1.0 - distance);
    }

    private double normalizedLevenshtein(String a, String b) {
        int[] aPoints = a.codePoints().toArray();
        int[] bPoints = b.codePoints().toArray();
        int aLength = aPoints.length;
        int bLength = bPoints.length;
        if (aLength == 0 && bLength == 0) {
            return 0.0;
        }
        int[] prev = new int[bLength + 1];
        int[] curr = new int[bLength + 1];
        for (int j = 0; j <= bLength; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= aLength; i++) {
            curr[0] = i;
            for (int j = 1; j <= bLength; j++) {
                int cost = aPoints[i - 1] == bPoints[j - 1] ? 0 : 1;
                int deletion = prev[j] + 1;
                int insertion = curr[j - 1] + 1;
                int substitution = prev[j - 1] + cost;
                curr[j] = Math.min(Math.min(deletion, insertion), substitution);
            }
            int[] temp = prev;
            prev = curr;
            curr = temp;
        }
        int distance = prev[bLength];
        int maxLength = Math.max(aLength, bLength);
        return distance / (double) maxLength;
    }
}
