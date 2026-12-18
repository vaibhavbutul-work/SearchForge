package com.searchforge.query.autocomplete.service;

import com.searchforge.indexer.index.InvertedIndex;
import com.searchforge.indexer.model.TermMetadata;
import com.searchforge.query.autocomplete.model.AutocompleteSuggestion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AutocompleteServiceTest {

    @Mock
    private InvertedIndex invertedIndex;

    private DefaultAutocompleteService autocompleteService;

    @BeforeEach
    void setUp() {
        autocompleteService = new DefaultAutocompleteService(invertedIndex);
    }

    @Test
    @DisplayName("Should sync Trie from inverted index vocabulary")
    void shouldSyncWithIndex() {
        Map<String, TermMetadata> mockDict = Map.of(
                "spring", new TermMetadata("spring", 20, 100),
                "springboot", new TermMetadata("springboot", 15, 80),
                "security", new TermMetadata("security", 10, 40)
        );

        given(invertedIndex.getDictionaryMetadata()).willReturn(mockDict);

        autocompleteService.syncWithIndex();

        assertThat(autocompleteService.getVocabularySize()).isEqualTo(3);

        List<AutocompleteSuggestion> suggestions = autocompleteService.suggest("spring", 5);
        assertThat(suggestions).hasSize(2);
        assertThat(suggestions.get(0).term()).isEqualTo("spring");
        assertThat(suggestions.get(1).term()).isEqualTo("springboot");
    }

    @Test
    @DisplayName("Should auto-sync on first query if index has terms but Trie is uninitialized")
    void shouldAutoWarmOnFirstQuery() {
        Map<String, TermMetadata> mockDict = Map.of(
                "database", new TermMetadata("database", 5, 25)
        );

        given(invertedIndex.getVocabularySize()).willReturn(1);
        given(invertedIndex.getDictionaryMetadata()).willReturn(mockDict);

        List<AutocompleteSuggestion> suggestions = autocompleteService.suggest("data", 5);

        assertThat(suggestions).hasSize(1);
        assertThat(suggestions.get(0).term()).isEqualTo("database");
        verify(invertedIndex, times(1)).getDictionaryMetadata();
    }

    @Test
    @DisplayName("Should return empty list for blank or invalid prefix")
    void shouldReturnEmptyForBlankPrefix() {
        assertThat(autocompleteService.suggest(null, 5)).isEmpty();
        assertThat(autocompleteService.suggest("", 5)).isEmpty();
        assertThat(autocompleteService.suggest("   ", 5)).isEmpty();
        assertThat(autocompleteService.suggest("data", 0)).isEmpty();
        assertThat(autocompleteService.suggest("data", -1)).isEmpty();
    }

    @Test
    @DisplayName("Suggests real words from crawled pages, not stems, and keeps matching full words")
    void suggestsSurfaceWordsFromDocuments() {
        com.searchforge.crawler.repository.CrawledDocumentRepository repo =
                mock(com.searchforge.crawler.repository.CrawledDocumentRepository.class);
        com.searchforge.crawler.model.CrawledDocument doc = mock(com.searchforge.crawler.model.CrawledDocument.class);
        given(doc.getTitle()).willReturn("Search Engines");
        given(doc.getContent()).willReturn("How search engines rank pages. An engine ranks 2024 results.");
        given(repo.findAll(any(org.springframework.data.domain.Pageable.class)))
                .willReturn(new org.springframework.data.domain.PageImpl<>(List.of(doc)))
                .willReturn(org.springframework.data.domain.Page.empty());
        autocompleteService.setDocumentRepository(repo);

        autocompleteService.syncWithIndex();

        List<String> eng = autocompleteService.suggest("Eng", 5).stream().map(AutocompleteSuggestion::term).toList();
        assertThat(eng).containsExactly("engines", "engine");
        assertThat(autocompleteService.suggest("engines", 5)).extracting(AutocompleteSuggestion::term).containsExactly("engines");
        assertThat(autocompleteService.suggest("202", 5)).isEmpty();
        verify(invertedIndex, never()).getDictionaryMetadata();
    }

    @Test
    @DisplayName("Rebuilds the trie when the index vocabulary has changed (e.g. after a crawl)")
    void resyncsWhenVocabularyChanges() {
        given(invertedIndex.getVocabularySize()).willReturn(1, 1, 2, 2);
        given(invertedIndex.getDictionaryMetadata())
                .willReturn(Map.of("database", new TermMetadata("database", 5, 25)))
                .willReturn(Map.of("database", new TermMetadata("database", 5, 25),
                        "dataset", new TermMetadata("dataset", 3, 9)));

        assertThat(autocompleteService.suggest("data", 5)).hasSize(1);
        org.springframework.test.util.ReflectionTestUtils.setField(autocompleteService, "lastSyncMillis", 0L);
        assertThat(autocompleteService.suggest("data", 5)).hasSize(2);
    }
}
