package com.searchforge.ranking.controller;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.indexer.index.InvertedIndex;
import com.searchforge.indexer.model.Posting;
import com.searchforge.indexer.model.PostingsList;
import com.searchforge.query.snippet.model.HighlightedSnippet;
import com.searchforge.query.snippet.service.SnippetGeneratorService;
import com.searchforge.query.synonym.model.ExpandedQuery;
import com.searchforge.query.synonym.service.SynonymExpansionService;
import com.searchforge.ranking.dto.RankedSearchHitResponse;
import com.searchforge.ranking.dto.RankedSearchResponse;
import com.searchforge.ranking.dto.TermExplanation;
import com.searchforge.ranking.retrieval.RankedSearchResult;
import com.searchforge.ranking.scorer.Bm25TermScorer;
import com.searchforge.ranking.weight.IdfCalculator;
import com.searchforge.rerank.RerankingService;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;
import org.springframework.web.util.HtmlUtils;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Turns ranked candidates into API responses: document lookup (one batch query, no N+1), highlighted
 * snippets, optional BM25 term explanations, and per-hit rerank/click/fusion signals.
 * Split out of {@link SearchController} so the controller only validates input and orchestrates.
 */
final class SearchResponseAssembler {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final int FALLBACK_SNIPPET_CHARS = 200;

    private final CrawledDocumentRepository documents;
    private final InvertedIndex invertedIndex;
    private final IdfCalculator idfCalculator;
    private final Bm25TermScorer termScorer;
    private final SynonymExpansionService synonymExpansionService;
    private final SnippetGeneratorService snippetGeneratorService;

    SearchResponseAssembler(CrawledDocumentRepository documents,
                            InvertedIndex invertedIndex,
                            IdfCalculator idfCalculator,
                            Bm25TermScorer termScorer,
                            SynonymExpansionService synonymExpansionService,
                            SnippetGeneratorService snippetGeneratorService) {
        this.documents = documents;
        this.invertedIndex = invertedIndex;
        this.idfCalculator = idfCalculator;
        this.termScorer = termScorer;
        this.synonymExpansionService = synonymExpansionService;
        this.snippetGeneratorService = snippetGeneratorService;
    }

    /** Display fields shared by every hit type. */
    private record DocumentView(String url, String title, String domain, String snippet, String highlightedSnippet) {
    }

    RankedSearchResponse hybrid(String query,
                                HybridSearchResult hybridResult,
                                String didYouMean,
                                long durationMs,
                                boolean explain,
                                Set<String> highlightTerms,
                                RerankingService.RerankOutcome rerankOutcome,
                                Map<Long, Double> clickBoosts) {
        Map<Long, Double> rerankScores = rerankOutcome != null && rerankOutcome.applied()
                ? rerankOutcome.rerankScores() : Map.of();
        Map<Long, Integer> firstStageRanks = rerankOutcome != null && rerankOutcome.applied()
                ? rerankOutcome.firstStageRanks() : Map.of();
        String effectiveModeStr = hybridResult.effectiveMode().name().toLowerCase(Locale.ROOT);
        Boolean fallbackFlag = hybridResult.fallback() ? Boolean.TRUE : null;
        String fallbackReason = hybridResult.fallbackReason();

        if (hybridResult.candidates().isEmpty()) {
            return new RankedSearchResponse(query, effectiveModeStr, didYouMean, 0, 0, durationMs,
                    fallbackFlag, fallbackReason, List.of());
        }

        Map<Long, CrawledDocument> docMap = loadDocuments(
                hybridResult.candidates().stream().map(HybridCandidate::docId).toList());

        List<RankedSearchHitResponse> hits = new ArrayList<>(hybridResult.candidates().size());
        for (HybridCandidate candidate : hybridResult.candidates()) {
            DocumentView view = view(docMap.get(candidate.docId()), candidate.docId(), highlightTerms, candidate.matchedTerms());
            Map<String, TermExplanation> explanation = (explain && !candidate.matchedTerms().isEmpty())
                    ? buildExplanation(candidate.docId(), candidate.matchedTerms(), candidate.termScores())
                    : null;
            boolean reranked = rerankScores.containsKey(candidate.docId());

            hits.add(new RankedSearchHitResponse(
                    candidate.docId(),
                    view.url(),
                    view.title(),
                    view.domain(),
                    view.snippet(),
                    view.highlightedSnippet(),
                    candidate.score(),
                    candidate.rank(),
                    candidate.matchedTerms(),
                    explanation,
                    candidate.bm25Score(),
                    candidate.semanticScore(),
                    candidate.bm25Rank(),
                    candidate.semanticRank(),
                    candidate.rrfScore(),
                    reranked ? Math.round(rerankScores.get(candidate.docId()) * 10_000.0) / 10_000.0 : null,
                    reranked ? firstStageRanks.get(candidate.docId()) : null,
                    clickBoosts.get(candidate.docId()),
                    explain ? candidate.fusionContributions() : null
            ));
        }

        return new RankedSearchResponse(query, effectiveModeStr, didYouMean,
                Math.max(hybridResult.totalHits(), hits.size()), hits.size(), durationMs,
                fallbackFlag, fallbackReason, hits);
    }

    RankedSearchResponse lexical(String query,
                                 String didYouMean,
                                 List<RankedSearchResult> rankedResults,
                                 int totalHits,
                                 long durationMs,
                                 boolean explain,
                                 Set<String> highlightTerms) {
        if (rankedResults.isEmpty()) {
            return new RankedSearchResponse(query, "lexical", didYouMean, totalHits, 0, durationMs, List.of());
        }

        Map<Long, CrawledDocument> docMap = loadDocuments(rankedResults.stream().map(RankedSearchResult::docId).toList());

        List<RankedSearchHitResponse> hits = new ArrayList<>(rankedResults.size());
        for (RankedSearchResult result : rankedResults) {
            DocumentView view = view(docMap.get(result.docId()), result.docId(), highlightTerms, result.matchedTerms());
            Map<String, TermExplanation> explanation = explain
                    ? buildExplanation(result.docId(), result.matchedTerms(), result.termScores())
                    : null;

            hits.add(new RankedSearchHitResponse(
                    result.docId(),
                    view.url(),
                    view.title(),
                    view.domain(),
                    view.snippet(),
                    view.highlightedSnippet(),
                    round4(result.score()),
                    result.rank(),
                    result.matchedTerms(),
                    explanation
            ));
        }

        return new RankedSearchResponse(query, "lexical", didYouMean,
                Math.max(totalHits, hits.size()), hits.size(), durationMs, hits);
    }

    /** Query words (minus Boolean keywords), the did-you-mean words and synonyms, for snippet highlighting. */
    Set<String> highlightTerms(String query, String didYouMean) {
        Set<String> terms = new HashSet<>();
        collectWordTokens(query, terms);
        if (didYouMean != null) {
            collectWordTokens(didYouMean, terms);
        }
        if (synonymExpansionService != null && !query.contains("\"")) {
            ExpandedQuery expanded = synonymExpansionService.expandQuery(query);
            if (expanded != null) {
                terms.addAll(expanded.getUniqueTermStrings());
            }
        }
        return terms;
    }

    private Map<Long, CrawledDocument> loadDocuments(List<Long> docIds) {
        return documents.findAllById(docIds).stream()
                .collect(Collectors.toMap(CrawledDocument::getId, Function.identity(), (a, b) -> a));
    }

    private DocumentView view(CrawledDocument doc, long docId, Set<String> highlightTerms, List<String> matchedTerms) {
        String url = doc != null ? doc.getUrl() : "urn:doc:" + docId;
        String title = (doc != null && doc.getTitle() != null && !doc.getTitle().isBlank()) ? doc.getTitle() : url;
        String domain = doc != null ? doc.getDomain() : "";

        String cleanText = doc != null ? doc.getCleanText() : null;
        if (cleanText == null || cleanText.isBlank()) {
            return new DocumentView(url, title, domain, "", "");
        }

        Set<String> docTerms = new HashSet<>(highlightTerms);
        docTerms.addAll(matchedTerms);
        HighlightedSnippet hs = snippetGeneratorService != null
                ? snippetGeneratorService.generateSnippet(cleanText, docTerms)
                : null;
        if (hs != null) {
            return new DocumentView(url, title, domain, hs.rawSnippet(), hs.highlightedHtml());
        }
        String snippet = createSnippet(cleanText);
        return new DocumentView(url, title, domain, snippet, HtmlUtils.htmlEscape(snippet));
    }

    private void collectWordTokens(String text, Set<String> target) {
        if (text == null || text.isBlank()) {
            return;
        }
        Matcher matcher = WORD.matcher(text);
        while (matcher.find()) {
            String word = matcher.group().toLowerCase(Locale.ROOT);
            if (!isBooleanKeyword(word)) {
                target.add(word);
            }
        }
    }

    private static boolean isBooleanKeyword(String word) {
        return "and".equals(word) || "or".equals(word) || "not".equals(word);
    }

    private Map<String, TermExplanation> buildExplanation(long docId,
                                                          List<String> matchedTerms,
                                                          Map<String, Double> termScores) {
        Map<String, TermExplanation> explanationMap = new LinkedHashMap<>();
        int docLength = invertedIndex.getDocLength(docId);
        double avgdl = invertedIndex.getAverageDocumentLength();
        long totalDocs = invertedIndex.getTotalDocuments();

        for (String term : matchedTerms) {
            Optional<PostingsList> postingsOpt = invertedIndex.getPostings(term);
            int rawTf = 0;
            long df = 0;
            if (postingsOpt.isPresent()) {
                PostingsList pl = postingsOpt.get();
                df = pl.size();
                Optional<Posting> postingOpt = pl.getPostingForDocument(docId);
                rawTf = postingOpt.map(Posting::termFrequency).orElse(0);
            }

            double idf = idfCalculator.calculateIdf(df, totalDocs);
            double saturation = termScorer.calculateSaturation(rawTf, docLength, avgdl);
            double score = termScores.getOrDefault(term, saturation * idf);

            explanationMap.put(term, new TermExplanation(rawTf, round4(idf), round4(saturation), round4(score)));
        }

        // Include any phrase bonuses in the explanation map
        for (Map.Entry<String, Double> entry : termScores.entrySet()) {
            if (entry.getKey().startsWith("PHRASE:")) {
                explanationMap.put(entry.getKey(), new TermExplanation(1, 0.0, 0.0, round4(entry.getValue())));
            }
        }

        return explanationMap;
    }

    private static String createSnippet(String text) {
        String clean = text.replaceAll("\\s+", " ").trim();
        return clean.length() > FALLBACK_SNIPPET_CHARS ? clean.substring(0, FALLBACK_SNIPPET_CHARS) + "..." : clean;
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }
}
