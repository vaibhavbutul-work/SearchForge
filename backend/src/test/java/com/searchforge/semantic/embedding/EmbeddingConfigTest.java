package com.searchforge.semantic.embedding;

import com.searchforge.semantic.embedding.exception.ModelInitializationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("EmbeddingConfig & Properties Unit Tests")
class EmbeddingConfigTest {

    @Test
    @DisplayName("Should default to DeterministicEmbeddingModel when modelType is deterministic")
    void testDefaultConfiguration() {
        EmbeddingProperties properties = new EmbeddingProperties();
        properties.setModelType("deterministic");
        EmbeddingConfig config = new EmbeddingConfig(properties);

        EmbeddingModel model = config.embeddingModel();
        assertNotNull(model);
        assertEquals(384, model.dimensions());
        assertInstanceOf(DeterministicEmbeddingModel.class, model);
    }

    @Test
    @DisplayName("Should fallback gracefully to deterministic model when ONNX model path is empty")
    void testOnnxFallbackOnMissingPath() {
        EmbeddingProperties properties = new EmbeddingProperties();
        properties.setModelType("onnx");
        properties.setOnnxModelPath("does-not-exist/missing-model.onnx");

        EmbeddingConfig config = new EmbeddingConfig(properties);
        EmbeddingModel model = config.embeddingModel();

        assertNotNull(model);
        assertInstanceOf(DeterministicEmbeddingModel.class, model);
    }

    @Test
    @DisplayName("Auto mode is the default and degrades to deterministic when no model file exists")
    void testAutoModeFallsBackWhenModelMissing() {
        EmbeddingProperties properties = new EmbeddingProperties();
        assertEquals("auto", properties.getModelType());
        properties.setOnnxModelPath("does-not-exist/missing-model.onnx");
        properties.setAllowFallbackToDeterministic(false); // auto mode must still degrade safely

        EmbeddingModel model = new EmbeddingConfig(properties).embeddingModel();
        assertInstanceOf(DeterministicEmbeddingModel.class, model);
    }

    @Test
    @DisplayName("Explicit onnx mode without fallback fails fast when the model file is missing")
    void testStrictOnnxModeFailsFast() {
        EmbeddingProperties properties = new EmbeddingProperties();
        properties.setModelType("onnx");
        properties.setOnnxModelPath("does-not-exist/missing-model.onnx");
        properties.setAllowFallbackToDeterministic(false);

        assertThrows(ModelInitializationException.class, () -> new EmbeddingConfig(properties).embeddingModel());
    }

    @Test
    @DisplayName("Auto mode picks up a real ONNX model from the default download cache when present")
    void testAutoModeUsesCachedOnnxModel() {
        String cached = EmbeddingProperties.defaultModelLocations().get(0);
        org.junit.jupiter.api.Assumptions.assumeTrue(new java.io.File(cached).isFile(),
                "ONNX model not downloaded; run scripts/download-model");

        EmbeddingProperties properties = new EmbeddingProperties();
        EmbeddingModel model = new EmbeddingConfig(properties).embeddingModel();
        try {
            assertInstanceOf(OnnxEmbeddingModel.class, model);
            float[] vector = model.embed("dependency injection in spring");
            assertEquals(384, vector.length);
        } finally {
            if (model instanceof AutoCloseable closeable) {
                try { closeable.close(); } catch (Exception ignored) { }
            }
        }
    }

    @Test
    @DisplayName("Should throw ModelInitializationException when OnnxEmbeddingModel initialized with nonexistent file")
    void testOnnxInitializationFailure() {
        assertThrows(ModelInitializationException.class, () ->
                new OnnxEmbeddingModel("nonexistent-model.onnx", "", 384, 256));
    }

    @Test
    @DisplayName("Verify EmbeddingProperties getters and setters")
    void testPropertiesAccessors() {
        EmbeddingProperties properties = new EmbeddingProperties();
        properties.setEnabled(true);
        properties.setModelType("onnx");
        properties.setModelName("test-model");
        properties.setDimensions(512);
        properties.setMaxSequenceLength(128);
        properties.setBatchSize(64);
        properties.setOnnxModelPath("/tmp/model.onnx");
        properties.setTokenizerPath("/tmp/vocab.txt");

        assertTrue(properties.isEnabled());
        assertEquals("onnx", properties.getModelType());
        assertEquals("test-model", properties.getModelName());
        assertEquals(512, properties.getDimensions());
        assertEquals(128, properties.getMaxSequenceLength());
        assertEquals(64, properties.getBatchSize());
        assertEquals("/tmp/model.onnx", properties.getOnnxModelPath());
        assertEquals("/tmp/vocab.txt", properties.getTokenizerPath());
    }
}
