package com.bifos.assistant.runtime.application;

import com.bifos.assistant.runtime.application.dto.BrowserWaitDetail;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 도구 호출이 다룬 호스트, 읽은 작업 지식의 제목, 서버가 정한 도구 상태를 작업 과정에 붙인다.
 *
 * <p>MCP 도구가 Hermes 의 도구 호출 번호로 적고, 실행 사건을 받는 쪽이 그 호출의 끝 사건에 도구 줄의 {@code detail} 로 붙인다({@link #withSite}).
 * 사건 스트림이 브라우저와 할 일 도구의 원래 {@code detail} 을 버리므로 이 표에 적힌 사이트나 서버 판정만 남는다. 프로세스 안의 표이고 최근
 * {@value #MAX_ENTRIES} 건만 둔다. 전체 주소와 화면 글은 받지 않는다. 작업 지식은 저장소의 사이트와 절 제목만 받는다.
 */
@Component
public class BrowserToolSites {

    static final int MAX_ENTRIES = 1000;
    /** 한 호출에 적는 사이트 이름의 글자 수 상한이다. */
    private static final int MAX_SITE = 300;
    /** 규칙 코드의 모양이다. 단계와 규칙을 쌍점으로, 달라진 칸 이름을 쉼표로 나눈다. */
    private static final Pattern RULE = Pattern.compile("[a-z_]{1,40}(?::[a-z_]{1,40}){1,2}(?:,[a-z_]{1,40}){0,31}");

    /** {@code browser_turn_wait} 줄의 기다리는 까닭이다. */
    public static final String HUMAN = "browser_human";
    public static final String HELD = "browser_held";
    public static final String OTHER = "browser_other";
    public static final String GAVE_UP = "browser_gave_up";

    private final Map<String, String> sites = recent();
    /** 진행 중 답의 도구 줄에만 싣는 까닭 종류다. 저장하지 않는다. */
    private final Map<String, BrowserWaitDetail> kinds = recent();
    /** 중계 도구로 불러도 사이트와 섞이지 않게 서버가 정한 상태를 따로 둔다. */
    private final Map<String, String> decisions = recent();
    /** 화면 조작을 막은 규칙의 정해 둔 코드다. 사용자 화면의 사이트 이름과 섞지 않고 관리자용 오류 요약에만 쓴다. */
    private final Map<String, String> rules = recent();


    private static <T> Map<String, T> recent() {
        return new LinkedHashMap<>(16, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, T> eldest) {
                return size() > MAX_ENTRIES;
            }
        };
    }


    /** 서버가 정한 간편인증 상태와 사유만 받는다. 화면 글과 인자, 결과 원문은 받지 않는다. */
    public void recordSimpleAuth(Long executionId, String toolCallId, String decision) {
        recordDecision(executionId, toolCallId, decision);
    }


    /** 할 일 제목과 본문은 받지 않고 성공한 끝내기 도구의 정해진 상태만 남긴다. */
    public void recordFollowUpDone(Long executionId, String toolCallId, String status) {
        if (WithheldToolContent.followUpDoneStatus(status)) {
            recordDecision(executionId, toolCallId, status);
        }
    }


    /** 화면을 막은 규칙과 달라진 칸의 이름만 받는다. 화면 글, 값, 주소는 받지 않고, 정해 둔 코드의 모양이 아니면 버린다. */
    public void recordRule(Long executionId, String toolCallId, String rule) {
        if (executionId != null && toolCallId != null && !toolCallId.isBlank() && isRuleCode(rule)) {
            synchronized (rules) {
                rules.put(key(executionId, toolCallId), rule);
            }
        }
    }


    /** 정해 둔 규칙 코드의 모양인가. 저장한 오류 요약에서 거절을 셀 때도 같은 모양만 받아 다른 글을 내보내지 않는다. */
    public static boolean isRuleCode(String value) {
        return value != null && RULE.matcher(value).matches();
    }


    /** 그 실행의 그 호출을 막은 규칙의 코드다. */
    public Optional<String> rule(Long executionId, String toolCallId) {
        if (executionId == null || toolCallId == null) {
            return Optional.empty();
        }
        synchronized (rules) {
            return Optional.ofNullable(rules.get(key(executionId, toolCallId)));
        }
    }


    private void recordDecision(Long executionId, String toolCallId, String decision) {
        if (executionId != null && toolCallId != null && !toolCallId.isBlank()) {
            synchronized (decisions) {
                decisions.put(key(executionId, toolCallId), decision);
            }
        }
    }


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


    /** 열려던 주소를 열지 못하고 기다리는 상태로 끝난 호출의 사이트를 지운다. */
    public void forget(Long executionId, String toolCallId) {
        synchronized (sites) {
            sites.remove(key(executionId, toolCallId));
        }
    }


    /** 그 호출의 사이트와 까닭 종류를 함께 적는다. 종류는 {@link #HUMAN}, {@link #OTHER}, {@link #GAVE_UP} 가운데 하나다. */
    public void record(Long executionId, String toolCallId, String site, String kind) {
        record(executionId, toolCallId, site, kind, null);
    }


    /** 다른 일의 확인을 기다릴 때만 그 대화의 내부 번호를 함께 둔다. */
    public void record(Long executionId, String toolCallId, String site, String kind, Long conversationId) {
        record(executionId, toolCallId, site);
        if (executionId == null || toolCallId == null || toolCallId.isBlank() || kind == null) {
            return;
        }
        synchronized (kinds) {
            kinds.put(key(executionId, toolCallId), new BrowserWaitDetail(kind, conversationId));
        }
    }


    /** 그 실행의 그 호출에 적힌 까닭 종류다. */
    public Optional<String> kind(Long executionId, String toolCallId) {
        return waitDetail(executionId, toolCallId).map(BrowserWaitDetail::kind);
    }


    public Optional<BrowserWaitDetail> waitDetail(Long executionId, String toolCallId) {
        if (executionId == null || toolCallId == null) {
            return Optional.empty();
        }
        synchronized (kinds) {
            return Optional.ofNullable(kinds.get(key(executionId, toolCallId)));
        }
    }


    /**
     * 간편인증과 할 일 끝내기의 끝 사건에는 서버 판정을 붙인다. 그 밖의 브라우저나 작업 지식 읽기의 끝 사건이면 {@code detail} 을 그 실행의 그 호출에 적힌 사이트로 바꾼다. 적힌 것이 없으면 비운다. 다른 사건은 그대로 돌려준다.
     */
    public RunEvent withSite(Long executionId, RunEvent event) {
        if (event.kind() != RunEventKind.TOOL_COMPLETED) {
            return event;
        }
        String detail;
        if (WithheldToolContent.simpleAuth(event.toolName()) || WithheldToolContent.followUpDone(event.toolName())
            || "tool_call".equals(event.toolName())) {
            synchronized (decisions) {
                detail = event.toolCallId() == null ? null : decisions.get(key(executionId, event.toolCallId()));
            }
            if (detail == null && "tool_call".equals(event.toolName())) {
                return event;
            }
        } else if (WithheldToolContent.browser(event.toolName()) || WithheldToolContent.taskKnowledgeRead(event.toolName())) {
            detail = site(executionId, event.toolCallId()).orElse(null);
        } else {
            return event;
        }
        return new RunEvent(event.kind(), event.text(), event.toolName(), detail, event.durationMs(),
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
