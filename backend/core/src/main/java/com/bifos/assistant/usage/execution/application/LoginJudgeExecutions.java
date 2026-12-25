package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.infra.LoginJudgeExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 로그인 판단 실행 줄의 표시를 다룬다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」).
 *
 * <p>판단 실행은 Control Plane 이 정한 session 으로 돌고, 부르는 쪽이 줄을 만든 뒤 Hermes 에 보내기 전에 판단 표시를 커밋한다. 이 표시는 판단 기록 정리와 끝난 판단 session 의 도구 차단에 사용한다. 지운 때는 Hermes 쪽 기록을 지운 뒤에 적는다. 도구 판정이 기대므로 실행 기록 서비스에 기대지 않는다.
 */
@Service
@RequiredArgsConstructor
public class LoginJudgeExecutions {
    /** 도구를 모두 거절하는 판단 session 의 앞붙임이다. session 이름은 Control Plane 이 정하고 Hermes 가 서명해 돌려준다. */
    public static final String TOOLLESS_PREFIX = "money-judge-";

    private final LoginJudgeExecutionRepository judges;
    private final AgentExecutionRepository executions;
    private final ExecutionEventRepository events;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /** 도구를 모두 거절하는 판단의 session 인가. 실행 줄을 읽지 않아 도는 동안과 끝난 뒤가 같다. */
    public static boolean toolless(String rootSessionId, String sessionId) {
        return rootSessionId != null && rootSessionId.startsWith(TOOLLESS_PREFIX) || sessionId != null && sessionId.startsWith(TOOLLESS_PREFIX);
    }


    /** 판단 실행으로 적고 커밋한다. Hermes 에 보내기 전에 불러 기록 정리와 도구 판정에서 읽게 한다. */
    public void markJudge(Long executionId) {
        transactions.executeWithoutResult(status -> judges.markJudge(executionId));
    }


    /** 그 실행들 가운데 Control Plane 이 부른 화면 판단(로그인, 결제, 주문)과 답 중 글 판단 실행의 번호다. */
    public Set<Long> judgeIds(Collection<Long> executionIds) {
        return executionIds.isEmpty() ? Set.of() : Set.copyOf(judges.findJudgeIds(executionIds));
    }


    /**
     * 그 profile 에서 도구를 부른 session 이나 그 루트 session 이 판단 실행의 session 인가. 실행 줄이 끝났어도 참이다. 값이 빠져도 거절하는 쪽으로
     * 본다. 한 session 만 있으면 그것으로, profile 이 없으면 모든 profile 에서 찾는다.
     */
    public boolean judgeSession(String profileName, String rootSessionId, String sessionId) {
        String root = rootSessionId != null ? rootSessionId : sessionId;
        String session = sessionId != null ? sessionId : rootSessionId;
        if (root == null) {
            return false;
        }
        long found = profileName == null ? judges.countJudgeSessionsInAnyProfile(root, session) : judges.countJudgeSessions(profileName, root, session);
        return found > 0;
    }


    /** 도구 기록이 늦게 와도 다른 실행에 붙이지 않도록 고유한 판단 session 으로 찾는다. */
    public Optional<Long> judgeExecutionId(String profileName, String rootSessionId, String sessionId) {
        List<Long> ids = judges.findJudgeSessionIds(profileName, rootSessionId, sessionId);
        return ids.size() == 1 ? Optional.of(ids.getFirst()) : Optional.empty();
    }


    /** 판단의 도구 이름과 성공 여부만 남긴다. 입력·답·인자·오류 원문은 받지 않는다. */
    public boolean recordTool(Long executionId, String sessionId, String toolCallId, String toolName, boolean failed, Long durationMs) {
        if (toolCallId == null || toolCallId.isBlank() || toolCallId.length() > ExecutionEvent.TOOL_CALL_ID_LIMIT
            || toolName == null || toolName.isBlank() || toolName.length() > ExecutionEvent.TOOL_NAME_LIMIT) {
            return false;
        }
        return Boolean.TRUE.equals(transactions.execute(status -> {
            if (executions.lockById(executionId).isEmpty() || events.existsByExecutionIdAndHermesSessionIdAndToolCallIdAndEventType(
                executionId, sessionId, toolCallId, ExecutionEventType.TOOL_COMPLETED)) {
                return false;
            }
            events.save(ExecutionEvent.builder()
                .executionId(executionId)
                .sequence(events.firstNegativeSequence(executionId) - 1)
                .eventType(ExecutionEventType.TOOL_COMPLETED)
                .hermesSessionId(sessionId)
                .toolCallId(toolCallId)
                .toolName(toolName)
                .failed(failed)
                .durationMs(durationMs)
                .occurredAt(clock.instant())
                .build());
            return true;
        }));
    }


    /** 그 판단 실행의 Hermes 기록을 지웠다고 적는다. */
    public void markPurged(Long executionId) {
        transactions.executeWithoutResult(status -> judges.markPurged(executionId, clock.instant()));
    }


    /** {@code before} 전에 끝났는데 Hermes 기록을 아직 지우지 못한 판단 실행 번호다. */
    public List<Long> unpurged(Instant before, int limit) {
        return judges.findUnpurged(before, limit);
    }
}
