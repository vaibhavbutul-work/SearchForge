package com.searchforge.rerank;

import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.semantic.tokenizer.Tokenizer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the cross-encoder reranker. The ONNX session loads lazily on the first rerank request.
 */
@Configuration
public class RerankConfig {

    @Bean
    public OnnxCrossEncoderReranker crossEncoderReranker(RerankProperties properties,
                                                         @Qualifier("wordPieceTokenizer") Tokenizer tokenizer) {
        return new OnnxCrossEncoderReranker(properties, tokenizer);
    }

    @Bean
    public RerankingService rerankingService(OnnxCrossEncoderReranker reranker,
                                             CrawledDocumentRepository documentRepository,
                                             RerankProperties properties) {
        return new RerankingService(reranker, documentRepository, properties);
    }
}
