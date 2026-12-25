package com.bifos.assistant.shared.contract;

import com.atlassian.oai.validator.schema.SchemaValidator;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.json.JsonMapper;

/** SSE 한 이벤트의 이름과 data를 읽어 계약이 고른 스키마로 검사한다. */
final class OpenApiSseContract {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SchemaValidator validator;


    OpenApiSseContract(SchemaValidator validator) {
        this.validator = validator;
    }


    void validate(MediaType media, String body, String context, List<String> warnings) {
        if (media == null || media.getExtensions() == null || !media.getExtensions().containsKey("x-sse-events")) {
            return; // 중계 스트림의 이벤트는 원격 서비스가 정한다.
        }
        if (!(media.getExtensions().get("x-sse-events") instanceof Map<?, ?> extension)
            || !(extension.get("by") instanceof String by)
            || !List.of("body-type", "event-name").contains(by)
            || !(extension.get("schemas") instanceof Map<?, ?> schemas)
            || schemas.isEmpty()) {
            throw new AssertionError(context + "에 올바른 x-sse-events 계약이 없다");
        }

        String name = null;
        List<String> data = new ArrayList<>();
        for (String line : body.replaceFirst("^\uFEFF", "").lines().toList()) {
            if (line.isEmpty()) {
                if (name != null && data.isEmpty()) {
                    throw new AssertionError(context + " SSE 이벤트에 data가 없다: " + name);
                }
                if (!data.isEmpty()) {
                    validateEvent(name, String.join("\n", data), by, schemas, context, warnings);
                }
                name = null;
                data.clear();
            } else if (line.equals("event") || line.startsWith("event:")) {
                name = value(line);
            } else if (line.equals("data") || line.startsWith("data:")) {
                data.add(value(line));
            }
        }
        if (name != null || !data.isEmpty()) {
            throw new AssertionError(context + " SSE 이벤트가 빈 줄로 끝나지 않았다");
        }
    }


    private void validateEvent(
        String name, String data, String by, Map<?, ?> schemas, String context, List<String> warnings) {
        String kind = "body-type".equals(by) ? JSON.readTree(data).path("type").asString("") : Objects.toString(name, "");
        if (!(schemas.get(kind) instanceof Map<?, ?> schema)
            || !(schema.get("$ref") instanceof String reference)
            || !reference.startsWith("#/components/schemas/")) {
            throw new AssertionError(context + " SSE 이벤트가 계약에 없다: " + kind);
        }
        var report = validator.validate(data, new Schema<>().$ref(reference), "response.body");
        OpenApiResponseContract.collect(report, context + " SSE " + kind, warnings);
    }


    private static String value(String line) {
        int colon = line.indexOf(':');
        String value = colon < 0 ? "" : line.substring(colon + 1);
        return value.startsWith(" ") ? value.substring(1) : value;
    }
}
