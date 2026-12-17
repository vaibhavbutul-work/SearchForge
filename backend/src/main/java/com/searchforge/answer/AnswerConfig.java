package com.searchforge.answer;

import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.search.hybrid.HybridSearchService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the cited-answer pipeline. The Anthropic client is created lazily on first generative use,
 * so the application starts normally without credentials.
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
    public AnswerService answerService(HybridSearchService hybridSearchService,
                                       CrawledDocumentRepository documentRepository,
                                       ClaudeAnswerGenerator claudeAnswerGenerator,
                                       ExtractiveAnswerGenerator extractiveAnswerGenerator,
                                       AnswerProperties properties) {
        return new AnswerService(hybridSearchService, documentRepository,
                claudeAnswerGenerator, extractiveAnswerGenerator, properties);
    }
}
