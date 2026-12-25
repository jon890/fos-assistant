package com.bifos.assistant.mcp.registry.application.dto;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.Builder;

/**
 * 도구 인자의 JSON Schema 다. 쓰지 않는 칸은 null 로 두고 JSON 에 넣지 않는다.
 *
 * @param type 하나면 글자로, 여럿이면 배열로 나간다
 * @param body 파일에서 읽은 스키마. 이 칸의 이름 없이 그 내용이 그대로 나간다
 */
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ToolSchema(
    @JsonFormat(with = JsonFormat.Feature.WRITE_SINGLE_ELEM_ARRAYS_UNWRAPPED) List<String> type, String description, String format, String pattern, @JsonProperty("enum") List<String> values, Integer minLength, Integer maxLength, Long minimum, Long maximum,
    ToolSchema items, Integer minItems, Integer maxItems, Boolean uniqueItems, Map<String, ToolSchema> properties, List<String> required, List<ToolSchema> oneOf, List<ToolSchema> anyOf, ToolSchema not,
    Boolean additionalProperties, @JsonProperty("default") JsonNode defaults, @JsonAnyGetter Map<String, JsonNode> body) {
}
