package com.bifos.assistant.mcp.registry.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.Builder;

/** 도구 인자의 JSON Schema 다. 쓰지 않는 칸은 null 로 두고 JSON 에 넣지 않는다. */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ToolSchema(
    String type, String description, @JsonProperty("enum") List<String> values, Integer minLength, Integer maxLength, Long minimum,
    ToolSchema items, Integer maxItems, Map<String, ToolSchema> properties, List<String> required, List<ToolSchema> oneOf, Boolean additionalProperties) {
}
