package com.searchforge.query.autocomplete.service;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.indexer.index.InvertedIndex;
import com.searchforge.indexer.token.ProcessedToken;
import com.searchforge.indexer.token.StopWordFilter;
import com.searchforge.indexer.token.Tokenizer;
import com.searchforge.indexer.model.TermMetadata;
import com.searchforge.query.autocomplete.model.AutocompleteSuggestion;
import com.searchforge.query.autocomplete.trie.AutocompleteTrie;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Production implementation of AutocompleteService.
 *
 * Uses an AtomicReference to an in-memory AutocompleteTrie to allow lock-free
 * reads and atomic index synchronization without search pauses.
 *
 * <p>When crawled documents are available, the trie holds the real words people read and type
 * ("engines"), counted from page titles and text, instead of index stems ("engin"), so suggestions
 * read naturally and keep matching as a word is typed to the end. It is rebuilt (at most once per
 * {@link #RESYNC_INTERVAL_MS}) when the index vocabulary changes, e.g. after a crawl.
 */
@Service
public class DefaultAutocompleteService implements AutocompleteService {

    private static final Logger log = LoggerFactory.getLogger(DefaultAutocompleteService.class);

    private final InvertedIndex invertedIndex;
    private final AtomicReference<AutocompleteTrie> trieRef;
    private final Tokenizer surfaceTokenizer = new Tokenizer(new StopWordFilter());
    private CrawledDocumentRepository documentRepository;
    private volatile int syncedVocabularySize = -1;
    private volatile long lastSyncMillis = 0L;

    static final long RESYNC_INTERVAL_MS = 60_000L;
    static final int MAX_DOCUMENTS = 5_000;
    private static final int PAGE_SIZE = 500;
    private static final int MIN_WORD_LENGTH = 3;

    public DefaultAutocompleteService(InvertedIndex invertedIndex) {
        this.invertedIndex = Objects.requireNonNull(invertedIndex, "InvertedIndex cannot be null");
        this.trieRef = new AtomicReference<>(new AutocompleteTrie());
    }

    @Autowired(required = false)
    public void setDocumentRepository(CrawledDocumentRepository documentRepository) {
        this.documentRepository = documentRepository;
    }

    @Override
    public List<AutocompleteSuggestion> suggest(String prefix, int limit) {
        if (prefix == null || prefix.isBlank() || limit <= 0) {
            return Collections.emptyList();
        }

        // Warm on first query, and refresh when the index vocabulary has changed since the last build
        int vocabularySize = invertedIndex.getVocabularySize();
        boolean empty = trieRef.get().size() == 0 && vocabularySize > 0;
        boolean stale = vocabularySize != syncedVocabularySize
                && System.currentTimeMillis() - lastSyncMillis >= RESYNC_INTERVAL_MS;
        if (empty || stale) {
            synchronized (this) {
                if (trieRef.get().size() == 0 || invertedIndex.getVocabularySize() != syncedVocabularySize) {
                    syncWithIndex();
                }
            }
        }

        return trieRef.get().searchPrefix(prefix.trim().toLowerCase(java.util.Locale.ROOT), limit);
    }

    @Override
    public void syncWithIndex() {
        log.info("Synchronizing autocomplete Trie with inverted index vocabulary...");
        AutocompleteTrie newTrie = new AutocompleteTrie();
        int vocabularySize = invertedIndex.getVocabularySize();

        if (insertSurfaceWords(newTrie) == 0) {
            insertIndexTerms(newTrie);
        }

        trieRef.set(newTrie);
        syncedVocabularySize = vocabularySize;
        lastSyncMillis = System.currentTimeMillis();
        log.info("Autocomplete Trie synchronization complete. Total terms loaded: {}", newTrie.size());
    }

    /** Counts unstemmed words in crawled titles and text; returns the number of words inserted. */
    private int insertSurfaceWords(AutocompleteTrie trie) {
        if (documentRepository == null) {
            return 0;
        }
        Map<String, long[]> counts = new HashMap<>(); // word -> {collection frequency, document frequency}
        try {
            int seen = 0;
            for (int page = 0; seen < MAX_DOCUMENTS; page++) {
                List<CrawledDocument> batch = documentRepository.findAll(PageRequest.of(page, PAGE_SIZE)).getContent();
                if (batch.isEmpty()) {
                    break;
                }
                for (CrawledDocument doc : batch) {
                    Set<String> inDoc = new HashSet<>();
                    String text = (doc.getTitle() == null ? "" : doc.getTitle()) + " "
                            + (doc.getContent() == null ? "" : doc.getContent());
                    for (ProcessedToken token : surfaceTokenizer.tokenizeUnstemmed(text)) {
                        String word = token.term();
                        if (word.length() < MIN_WORD_LENGTH || word.chars().allMatch(Character::isDigit)) {
                            continue;
                        }
                        long[] c = counts.computeIfAbsent(word, w -> new long[2]);
                        c[0]++;
                        if (inDoc.add(word)) {
                            c[1]++;
                        }
                    }
                    if (++seen >= MAX_DOCUMENTS) {
                        break;
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("Could not read crawled documents for autocomplete; using index terms instead: {}", e.getMessage());
            return 0;
        }
        counts.forEach((word, c) -> trie.insert(word, c[0], (int) c[1]));
        return counts.size();
    }

    private void insertIndexTerms(AutocompleteTrie newTrie) {
        Map<String, TermMetadata> dictionary = invertedIndex.getDictionaryMetadata();
        if (dictionary != null && !dictionary.isEmpty()) {
            for (TermMetadata metadata : dictionary.values()) {
                newTrie.insert(metadata.term(), metadata.totalTermFrequency(), metadata.documentFrequency());
            }
        }
    }

    @Override
    public int getVocabularySize() {
        return trieRef.get().size();
    }
}
