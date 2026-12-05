package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.usage.execution.infra.LoginJudgeExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 로그인 판단 실행 줄의 표시를 다룬다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」).
 *
 * <p>판단 실행은 Control Plane 이 정한 session 으로 돌고, 부르는 쪽이 줄을 만든 뒤 Hermes 에 보내기 전에 판단 표시를 커밋한다. 도구 판정은 이 표시로 그 session 의
 * 도구 호출을 실행 줄의 상태와 상관없이 거절한다(설계 DECISION32). 지운 때는 Hermes 쪽 기록을 지운 뒤에 적는다. 도구 판정이
 * 기대므로 실행 기록 서비스에 기대지 않는다.
 */
@Service
@RequiredArgsConstructor
public class LoginJudgeExecutions {

    private final LoginJudgeExecutionRepository judges;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /** 판단 실행으로 적고 커밋한다. Hermes 에 보내기 전에 불러 도구 판정이 도는 중에 읽게 한다. */
    public void markJudge(Long executionId) {
        transactions.executeWithoutResult(status -> judges.markJudge(executionId));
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


    /** 그 판단 실행의 Hermes 기록을 지웠다고 적는다. */
    public void markPurged(Long executionId) {
        transactions.executeWithoutResult(status -> judges.markPurged(executionId, clock.instant()));
    }


    /** {@code before} 전에 끝났는데 Hermes 기록을 아직 지우지 못한 판단 실행 번호다. */
    public List<Long> unpurged(Instant before, int limit) {
        return judges.findUnpurged(before, limit);
    }
}
