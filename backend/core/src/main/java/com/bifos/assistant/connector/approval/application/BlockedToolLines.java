package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.application.LiveRunEvents;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 도구 호출 판정이 막은 호출을 그 실행의 작업 과정에 한 줄로 남긴다(docs/features/agent/run-trace/flow.md 의 「막힌 도구 호출」).
 *
 * <p>Hermes 는 plugin 이 막은 호출에 도구 사건을 내지 않아 이 줄이 없으면 작업 과정에 아무것도 보이지 않는다. 승인을 기다리는 답은 승인
 * 카드가 보이므로 줄을 넣지 않는다. 실행을 찾지 못한 호출은 붙일 곳이 없어 넣지 않는다. 무엇이 실패해도 판정의 답은 그대로다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BlockedToolLines {
    /** 관리자에게 까닭을 밝히지 않는 거절의 요약이다. 보안 검사가 어느 것인지 적지 않는다. */
    static final String HIDDEN_NOTE = "Control Plane 이 막았다";

    private final SessionOwnerResolver owners;
    private final LiveRunEvents liveEvents;


    /**
     * 판정의 답이 막음이면 그 호출을 한 실행에 막힌 도구 줄을 넣는다. 인자는 판정이 받은 서명을 확인한 값이다. 같은 호출 번호를 다시 쓰는
     * 런타임에서도 호출한 session, 도구, 인자가 다르면 다른 줄이다.
     */
    public void show(String profileName, String rootSessionId, String sessionId, String toolCallId, String hermesTool,
        String argsJson, ConnectorPolicyAnswer answer) {
        if (!blocked(answer)) {
            return;
        }
        try {
            Long executionId = owners.resolve(profileName, rootSessionId, sessionId).id();
            String callKey = sessionId + "|" + hermesTool + "|" + Sha256.hex(argsJson == null ? "" : argsJson);
            liveEvents.showBlocked(executionId, toolCallId, hermesTool, answer.blockNote() == null ? HIDDEN_NOTE : answer.blockNote(),
                callKey);
        } catch (ApiException ex) {
            // 까닭은 찾는 쪽이 이미 로그에 남겼다. 붙일 실행이 없다.
            log.debug("막힌 도구 줄을 붙일 실행을 찾지 못했다");
        } catch (RuntimeException ex) {
            log.warn("막힌 도구 줄을 넣지 못했다 kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 실행하지 않았고 승인도 기다리지 않는 답인가. 같은 주문의 승인 카드가 이미 떠 있다는 답은 승인 대기 표시로 시작한다. */
    static boolean blocked(ConnectorPolicyAnswer answer) {
        return answer != null && !answer.allowed() && answer.actionId() == null
            && (answer.message() == null || !answer.message().startsWith(ConnectorApprovalReply.PENDING_MARKER));
    }
}
