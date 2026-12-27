package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 비서에게 주는 화면 도구의 결과에서 서버가 지키는 경계다. 간편인증으로 넣은 본인 정보를 사이트가 화면에 되보여도 모델에 보내지 않는다. */
@Service
@RequiredArgsConstructor
public class LoginBoundary {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HeldIdentities identities;


    /** 화면에 넣은 본인 정보와 같은 글을 도구 결과의 글에서 가린다. 넣은 적이 없으면 그대로다. */
    public Map<String, Object> withoutIdentity(McpCaller caller, Map<String, Object> result) {
        Optional<UnaryOperator<String>> mask = identities.mask(caller.user().id());
        if (mask.isEmpty() || !(result.get("content") instanceof List<?> content)) {
            return result;
        }
        Map<String, Object> masked = new LinkedHashMap<>(result);
        masked.put("content", content.stream().map(each -> each instanceof Map<?, ?> part && part.get("text") instanceof String text
            ? Map.of("type", "text", "text", masked(text, mask.get())) : each).toList());
        return masked;
    }


    /** 글 안의 JSON 은 값마다 가린다. 통째로 가리면 칸의 경계에 걸친 글이 JSON 을 깨뜨린다. */
    private static String masked(String text, UnaryOperator<String> mask) {
        int from = text.indexOf('{');
        int to = text.lastIndexOf('}') + 1;
        if (from >= 0 && to > from) {
            try {
                Object body = masked(JSON.readValue(text.substring(from, to), Object.class), mask);
                return mask.apply(text.substring(0, from)) + JSON.writeValueAsString(body) + mask.apply(text.substring(to));
            } catch (JacksonException ex) {
                return mask.apply(text);
            }
        }
        return mask.apply(text);
    }


    private static Object masked(Object value, UnaryOperator<String> mask) {
        return switch (value) {
            case Map<?, ?> map -> {
                Map<Object, Object> copied = new LinkedHashMap<>();
                map.forEach((key, each) -> copied.put(key, masked(each, mask)));
                yield copied;
            }
            case List<?> list -> list.stream().map(each -> masked(each, mask)).toList();
            case String text -> mask.apply(text);
            case null, default -> value;
        };
    }
}
