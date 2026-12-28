package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.simpleauth.application.service.ModelScreenText;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 비서에게 주는 화면 도구의 결과에서 서버가 지키는 경계다. 간편인증으로 넣은 본인 정보를 사이트가 화면에 되보여도 모델에 보내지 않는다. */
@Service
@RequiredArgsConstructor
public class LoginBoundary {

    private final ModelScreenText screens;


    /** 화면에 넣은 본인 정보와 같은 글을 도구 결과의 글에서 가린다. 넣은 적이 없으면 그대로다. */
    public Map<String, Object> withoutIdentity(McpCaller caller, Map<String, Object> result) {
        if (!(result.get("content") instanceof List<?> content)) {
            return result;
        }
        Map<String, Object> masked = new LinkedHashMap<>(result);
        masked.put("content", content.stream().map(each -> each instanceof Map<?, ?> part && part.get("text") instanceof String text
            ? Map.of("type", "text", "text", screens.result(caller.user().id(), text)) : each).toList());
        return masked;
    }


    /** 등록부의 결과에서 같은 것을 가린다. */
    public McpToolResult withoutIdentity(McpCaller caller, McpToolResult result) {
        return new McpToolResult(screens.result(caller.user().id(), result.text()), result.error());
    }


    /** 읽은 화면의 글이다. 긴 글을 나눠 줄 때 나눈 자리에 걸린 본인 정보도 가린다. */
    public String pageText(McpCaller caller, ScreenRead screen) {
        return screens.part(caller.user().id(), screen.textRest().before(), screen.read().text(), screen.textRest().after());
    }
}
