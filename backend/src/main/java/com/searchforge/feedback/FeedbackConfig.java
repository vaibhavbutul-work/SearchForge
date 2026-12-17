package com.searchforge.feedback;

import com.searchforge.crawler.repository.CrawledDocumentRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class FeedbackConfig {

    @Bean
    public ClickFeedbackService clickFeedbackService(ClickEventRepository repository,
                                                     CrawledDocumentRepository documentRepository,
                                                     FeedbackProperties properties) {
        return new ClickFeedbackService(repository, documentRepository, properties, Clock.systemUTC());
    }
}
