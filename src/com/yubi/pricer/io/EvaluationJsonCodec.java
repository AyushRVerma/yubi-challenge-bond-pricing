package com.yubi.pricer.io;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Deterministic Jackson JSON serializer/deserializer for evaluation inputs and outputs.
 */
public final class EvaluationJsonCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private EvaluationJsonCodec() {
    }

    public static EvaluationPayload readPayload(Path path) throws IOException {
        if (Files.exists(path)) {
            return MAPPER.readValue(Files.readString(path), EvaluationPayload.class);
        }
        String fileName = path.getFileName() != null ? path.getFileName().toString() : "sample-evaluation.json";
        try (InputStream stream = EvaluationJsonCodec.class.getResourceAsStream("/" + fileName)) {
            if (stream != null) {
                return MAPPER.readValue(stream, EvaluationPayload.class);
            }
        }
        throw new IOException("Evaluation payload not found on filesystem or classpath: " + path);
    }

    public static void writeReport(Path path, Object report) throws IOException {
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        MAPPER.writeValue(path.toFile(), report);
    }
}
