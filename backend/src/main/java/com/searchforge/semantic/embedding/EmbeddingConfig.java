package com.searchforge.semantic.embedding;

import com.searchforge.semantic.embedding.exception.ModelInitializationException;
import com.searchforge.semantic.tokenizer.Tokenizer;
import com.searchforge.semantic.tokenizer.WordPieceTokenizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.File;

/**
 * Spring configuration factory for semantic embedding models and tokenizers.
 *
 * Provides managed, reusable {@link Tokenizer} and {@link EmbeddingModel} singleton instances.
 * Guarantees explicit observability: clearly logs the active provider and prevents silent,
 * unintended degradation from ONNX to deterministic test mode in production.
 */
@Configuration
public class EmbeddingConfig {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingConfig.class);

    private final EmbeddingProperties properties;

    public EmbeddingConfig(EmbeddingProperties properties) {
        this.properties = properties;
    }

    @Bean("wordPieceTokenizer")
    @ConditionalOnMissingBean(name = "wordPieceTokenizer")
    public Tokenizer wordPieceTokenizer() {
        String vocabPath = properties.getTokenizerPath();
        if (vocabPath == null || vocabPath.isBlank()) {
            vocabPath = "classpath:models/vocab.txt";
        }
        return new WordPieceTokenizer(vocabPath);
    }

    @Bean
    @ConditionalOnMissingBean(QueryEmbeddingCache.class)
    public QueryEmbeddingCache queryEmbeddingCache() {
        int capacity = properties.getCacheCapacity() > 0 ? properties.getCacheCapacity() : 1000;
        return new QueryEmbeddingCache(capacity);
    }

    public EmbeddingModel embeddingModel() {
        return embeddingModel(wordPieceTokenizer());
    }

    @Bean
    @ConditionalOnMissingBean(EmbeddingModel.class)
    public EmbeddingModel embeddingModel(Tokenizer wordPieceTokenizer) {
        String type = properties.getModelType() != null ? properties.getModelType().trim().toLowerCase() : "auto";
        boolean auto = "auto".equals(type);

        if (auto || "onnx".equals(type)) {
            // "auto" always degrades gracefully; "onnx" degrades only when explicitly allowed.
            boolean mayFallback = auto || properties.isAllowFallbackToDeterministic();
            String onnxPath = properties.resolveEffectiveModelPath();

            if (onnxPath != null && !onnxPath.isBlank() && new File(onnxPath).isFile()) {
                try {
                    OnnxEmbeddingModel model = new OnnxEmbeddingModel(
                            onnxPath,
                            wordPieceTokenizer,
                            properties.getDimensions(),
                            properties.getMaxSequenceLength()
                    );
                    log.info("================================================================================");
                    log.info("SearchForge Active Embedding Provider: ONNX RUNTIME (mode: {})", type);
                    log.info("  Model: {}, Dimensions: {}, Path: {}", properties.getModelName(), properties.getDimensions(), onnxPath);
                    log.info("  Vocabulary: {} (tokens: {})", properties.getTokenizerPath(), wordPieceTokenizer.getVocabSize());
                    log.info("================================================================================");
                    return model;
                } catch (Exception e) {
                    if (!mayFallback) {
                        log.error("Failed to initialize ONNX embedding model from path: {}", onnxPath, e);
                        throw new ModelInitializationException("Failed to initialize ONNX model: " + e.getMessage(), e);
                    }
                    log.error("Failed to initialize ONNX embedding model from '{}': {}. Degrading to DETERMINISTIC provider.",
                            onnxPath, e.getMessage());
                }
            } else if (!mayFallback) {
                throw new ModelInitializationException(
                        "ONNX embedding model requested ('semantic.embedding.model-type=onnx') but model file was not found. " +
                        "Checked configured path: '" + properties.getOnnxModelPath() + "', " +
                        "SEARCHFORGE_MODEL_PATH, and default locations " + EmbeddingProperties.defaultModelLocations() + ". " +
                        "Run scripts/download-model to fetch it, or set 'semantic.embedding.model-type=deterministic'."
                );
            } else {
                log.warn("No ONNX model file found (checked '{}' and {}). Degrading to DETERMINISTIC provider. " +
                                "Run scripts/download-model to enable real semantic search.",
                        properties.getOnnxModelPath(), EmbeddingProperties.defaultModelLocations());
            }
        }

        log.info("================================================================================");
        log.info("SearchForge Active Embedding Provider: DETERMINISTIC_HASH_TEST");
        log.info("  NOTE: This provider uses deterministic term-hash projections, not real semantic understanding.");
        log.info("  To use real transformer embeddings, run scripts/download-model (model-type 'auto' picks it up).");
        log.info("================================================================================");
        return new DeterministicEmbeddingModel(properties.getDimensions(), properties.getMaxSequenceLength());
    }
}
