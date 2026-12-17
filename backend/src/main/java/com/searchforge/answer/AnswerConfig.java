package com.searchforge.answer;

import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.search.hybrid.HybridSearchService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the cited-answer pipeline. Default answers are free: a local Ollama model when one is running,
 * otherwise extractive quotes. The paid Claude generator is only used when selected explicitly.
 */
@Configuration
public class AnswerConfig {

    @Bean
    public ExtractiveAnswerGenerator extractiveAnswerGenerator() {
        return new ExtractiveAnswerGenerator();
    }

    @Bean
    public ClaudeAnswerGenerator claudeAnswerGenerator(AnswerProperties properties) {
        return new ClaudeAnswerGenerator(properties);
    }

    @Bean
    public OllamaAnswerGenerator ollamaAnswerGenerator(AnswerProperties properties) {
        return new OllamaAnswerGenerator(properties);
    }

    @Bean
    public AnswerService answerService(HybridSearchService hybridSearchService,
                                       CrawledDocumentRepository documentRepository,
                                       OllamaAnswerGenerator ollamaAnswerGenerator,
                                       ClaudeAnswerGenerator claudeAnswerGenerator,
                                       ExtractiveAnswerGenerator extractiveAnswerGenerator,
                                       AnswerProperties properties) {
        // "auto" tries these in order but skips paid generators; Claude runs only with provider=claude
        return new AnswerService(hybridSearchService, documentRepository,
                java.util.List.of(ollamaAnswerGenerator, claudeAnswerGenerator), extractiveAnswerGenerator, properties);
    }
}
