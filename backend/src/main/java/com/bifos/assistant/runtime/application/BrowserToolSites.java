package com.bifos.assistant.runtime.application;

import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 「내 브라우저」 도구 호출마다 그 호출이 다룬 사이트(호스트 이름)다(docs/features/browser/agent-browser/design.md 의 「PR4 도구 줄의 사이트 이름」).
 *
 * <p>MCP 도구가 Hermes 의 도구 호출 번호로 적고, 실행 사건을 받는 쪽이 그 호출의 끝 사건에 도구 줄의 {@code detail} 로 붙인다({@link #withSite}).
 * 사건 스트림이 브라우저 도구의 원래 {@code detail} 을 버리므로 이 표에 적힌 사이트만 남는다. 프로세스 안의 표이고 최근
 * {@value #MAX_ENTRIES} 건만 둔다. 전체 주소와 화면 글은 받지 않는다. 부르는 쪽이 호스트만 넘긴다.
 */
@Component
public class BrowserToolSites {

    static final int MAX_ENTRIES = 1000;
    /** 한 호출에 적는 사이트 이름의 글자 수 상한이다. */
    private static final int MAX_SITE = 300;

    private final Map<String, String> sites = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_ENTRIES;
        }
    };


    /**
     * 그 실행의 그 호출의 사이트를 적는다. 번호나 사이트가 비어 있으면 적지 않는다. 호출 번호는 모델 쪽이 만들 수 있어 실행이 달라도 겹칠 수
     * 있으므로 실행 번호와 함께 찾는다.
     */
    public void record(Long executionId, String toolCallId, String site) {
        if (executionId == null || toolCallId == null || toolCallId.isBlank() || site == null || site.isBlank()) {
            return;
        }
        synchronized (sites) {
            sites.put(key(executionId, toolCallId), site.length() > MAX_SITE ? site.substring(0, MAX_SITE) : site);
        }
    }


    /**
     * 브라우저 도구의 끝 사건이면 {@code detail} 을 그 실행의 그 호출에 적힌 사이트로 바꾼다. 적힌 것이 없으면 비운다. 다른 사건은 그대로 돌려준다.
     */
    public RunEvent withSite(Long executionId, RunEvent event) {
        if (event.kind() != RunEventKind.TOOL_COMPLETED || !WithheldToolContent.browser(event.toolName())) {
            return event;
        }
        return new RunEvent(event.kind(), event.text(), event.toolName(), site(executionId, event.toolCallId()).orElse(null), event.durationMs(),
            event.failed(), event.subagentId(), event.goal(), event.model(), event.childSessionId(), event.inputTokens(),
            event.outputTokens(), event.status(), event.skillName(), event.alreadyStreamed(), event.streamedPrefixLength(),
            event.interimId(), event.toolCallId(), event.blockNote());
    }


    /** 그 실행의 그 호출에 적힌 사이트다. */
    public Optional<String> site(Long executionId, String toolCallId) {
        if (executionId == null || toolCallId == null) {
            return Optional.empty();
        }
        synchronized (sites) {
            return Optional.ofNullable(sites.get(key(executionId, toolCallId)));
        }
    }


    private static String key(Long executionId, String toolCallId) {
        return executionId + "\n" + toolCallId;
    }
}
