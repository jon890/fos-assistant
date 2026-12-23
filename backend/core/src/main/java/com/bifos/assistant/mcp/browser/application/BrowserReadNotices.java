package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 화면 읽기 결과의 온전한 안내문을 그 실행의 모델이 이미 받았는지 기억한다.
 *
 * <p>실행과 session 이 같고 그 뒤로 대화가 요약되지 않았을 때만 받은 것으로 본다. 내장 하위 에이전트는 부모와 대화가 달라 session 으로 나눈다. 요약 횟수를
 * 보내지 않는 옛 플러그인이면 요약됐는지 알 수 없어 늘 받지 않은 것으로 본다. 모르면 온전한 안내를 다시 보내는 쪽이라, 재시작이나 상한으로 기억을 잃어도 된다.
 */
@Component
public class BrowserReadNotices {
    private static final int REMEMBERED = 1000;

    private final Map<Reader, Given> given = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Reader, Given> eldest) {
            return size() > REMEMBERED;
        }
    };


    /** 같은 도구 호출이 다시 왔으면 앞 결과가 모델에 닿지 않았을 수 있어 받지 않은 것으로 본다. */
    public synchronized boolean received(McpCaller caller) {
        Long compactions = caller.context().compactions();
        Given last = given.get(reader(caller));
        return compactions != null && last != null && last.compactions() == compactions && !last.toolCallId().equals(caller.context().toolCallId());
    }


    /** 온전한 안내문을 넣은 결과를 돌려줄 때 부른다. */
    public synchronized void gave(McpCaller caller) {
        if (caller.context().compactions() != null) {
            given.put(reader(caller), new Given(caller.context().compactions(), caller.context().toolCallId()));
        }
    }


    private static Reader reader(McpCaller caller) {
        return new Reader(caller.executionId(), caller.context().sessionId());
    }


    private record Reader(Long executionId, String sessionId) {
    }

    private record Given(long compactions, String toolCallId) {
    }
}
