package com.bifos.assistant.worklog.application;

import com.bifos.assistant.user.application.port.UserPurgeParticipant;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import com.bifos.assistant.worklog.infra.repository.WorkLogRepository;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작업 기록 줄의 결과를 한 번 채우고, 대화와 사용자를 지울 때 원문과 줄을 지운다(ADR-20261203 / work-log).
 *
 * <p>결과 채우기는 빈 결과에만 하는 조건부 갱신이라 hook 과 실행 마무리가 함께 와도 먼저 온 쪽 하나만 남는다. 원문 지우기와 결과 채우기는
 * 다른 칸이라 서로 덮지 않는다(rule-68). 모두 부르는 쪽 트랜잭션에 참여한다.
 */
@Service
@Order(100)
@RequiredArgsConstructor
public class WorkLogResults implements UserPurgeParticipant {

    /** 결과를 실행 기록 hook 이 보내는 줄의 키 앞붙임이다. 실행이 끝나면 빈 결과를 결과 모름으로 채운다. */
    public static final String HOOK_PREFIX = "hook:";

    private final WorkLogRepository logs;
    private final Clock clock;


    /** @return 채웠으면 참. 이미 결과가 있으면 거짓 */
    @Transactional
    public boolean settle(Long workLogId, WorkLogResult result) {
        return logs.settle(workLogId, result, clock.instant()) == 1;
    }


    /** 키로 빈 결과를 채운다. */
    @Transactional
    public int settleBySource(Long userId, String sourceKey, WorkLogResult result) {
        return logs.settleBySource(userId, sourceKey, result, clock.instant());
    }


    /**
     * 끝난 실행에서 hook 결과가 오지 않은 줄({@link #HOOK_PREFIX} 키)을 결과 모름으로 채운다. 실행 마무리를 되돌리지 않도록 새 트랜잭션에서 한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int settleUnfinished(Long executionId) {
        return logs.settleExecution(executionId, HOOK_PREFIX, WorkLogResult.UNKNOWN, clock.instant());
    }


    /** 지운 대화에서 생긴 줄의 원문만 지운다. */
    @Transactional
    public int eraseConversation(UUID conversationPublicId) {
        return logs.eraseRaw(conversationPublicId, clock.instant());
    }


    /** 사용자 정리가 그 사용자의 줄을 지운다. 작업 기록은 사용자를 지울 때까지 남으므로 사용자 줄을 지우는 단계에서 한 번 더 불린다. */
    @Override
    @Transactional
    public void purgeUser(Long userId) {
        logs.deleteByUser(userId);
    }
}
