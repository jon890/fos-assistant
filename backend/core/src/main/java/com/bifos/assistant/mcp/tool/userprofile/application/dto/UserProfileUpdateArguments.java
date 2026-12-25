package com.bifos.assistant.mcp.tool.userprofile.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolBody;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * {@code user_profile_update} 의 인자다. 준 칸만 바꾸고 {@code null} 을 준 칸은 비우므로 받은 그대로 갖는다.
 *
 * @param body {@code _fos_ctx} 를 뗀 인자 전체
 */
@ToolBody("user_profile_update")
public record UserProfileUpdateArguments(JsonNode body) {

    /** @throws McpArgumentsRejected 칸 키 밖의 인자가 있거나 타입이 다를 때. 값이 맞는지는 프로필이 보고 도구가 까닭을 알린다 */
    public UserProfileUpdateArguments {
        for (Map.Entry<String, JsonNode> entry : body.properties()) {
            JsonNode value = entry.getValue();
            boolean accepted = switch (entry.getKey()) {
                case "name" -> value.isNull() || value.isString();
                case "tone", "place", "work", "birthday" -> value.isNull() || value.isObject();
                case "anniversaries_set", "anniversaries_remove" -> value.isArray();
                case "asked" -> value.isString() && UserProfileField.ofKey(value.asString()).isPresent();
                default -> false;
            };
            if (!accepted) {
                throw new McpArgumentsRejected();
            }
        }
    }
}
