package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.application.dto.ScheduledRunRef;
import com.bifos.assistant.connector.action.application.port.ScheduledRuns;
import com.bifos.assistant.connector.action.infra.repository.ScheduledWriteGrantRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사람이 예약 작업에 켜 둔 쓰기 허용을 저장하고 읽고 거둔다(docs/features/proactive/scheduled-write-permission/design.md 의 "허용의 저장").
 *
 * <p>24시간 허용은 누른 카드의 승인 줄에 두고 그 예약 작업의 열린 도구 모두에 통한다. 영구 허용은 사용자마다 하나이고 그 사용자의 모든 예약 작업에 통한다.
 * 이번만은 저장하지 않는다. 어떤 허용도 도구를 새로 열지 않는다. 열린 도구인지는 {@code ToolPolicyDecision} 이 먼저 정한다.
 *
 * <p>허용을 바꾸는 쪽과 허용이 없어 승인 줄을 만드는 쪽은 사용자 행을 먼저 잠근다. 그래서 누르는 순간과 겹친 호출이 카드에 혼자 남지 않는다. 바꾸는 메서드는
 * 로그인한 사용자의 화면 API 만 부른다. 비서의 도구와 내부 경로에 잇지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ScheduledWriteGrants {

    static final Duration DAY = Duration.ofHours(24);

    private final ScheduledRuns runs;
    private final ScheduledWriteGrantRepository grants;
    private final AppUserRepository users;


    /**
     * 그 호출이 속한 예약 작업 발화다. 비어 있으면 어떤 허용도 통하지 않는다.
     *
     * <p>내장 위임({@code delegate_task})의 자식은 실행 줄이 없어 부모의 실행으로 풀린다. 자식은 부모와 다른 session 에서 부르므로 그것으로 나눈다.
     * 발화를 찾지 못하거나 주인이 다르면 발화의 호출이 아닌 것으로 본다.
     *
     * @param origin 호출이 속한 실행
     * @param rootSessionId 서명을 확인한 루트 session
     * @param sessionId 서명을 확인한, 도구를 부른 session
     */
    @Transactional(readOnly = true)
    public Optional<ScheduledRunRef> runOf(AgentExecution origin, String rootSessionId, String sessionId) {
        if (origin.scheduledRunId() == null || !sessionId.equals(rootSessionId)) {
            return Optional.empty();
        }
        return runs.find(origin.scheduledRunId()).filter(run -> run.ownerUserId().equals(origin.userId()));
    }


    /** 그 사용자의 그 예약 작업에 지금 통하는 허용이 있는가. 호출마다 저장된 값을 새로 읽으므로 끄면 다음 호출부터 통하지 않는다. */
    @Transactional(readOnly = true)
    public boolean active(Long userId, Long taskId, Instant now) {
        return users.existsByIdAndScheduledWriteOnAtIsNotNull(userId) || grants.existsActive(userId, taskId, now);
    }


    /** 사용자 행을 잠근 뒤 {@link #active} 를 다시 본다. 승인 줄을 저장하는 트랜잭션의 맨 앞에서 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean activeLocked(Long userId, Long taskId, Instant now) {
        users.findByIdForUpdate(userId).orElseThrow();
        return active(userId, taskId, now);
    }


    /**
     * 카드에 보인 승인 줄에 24시간 허용을 적는다. 그 줄의 예약 작업 전체에 통한다.
     *
     * @return 남의 줄이거나, 예약 작업의 줄이 아니거나, 이미 답했거나 만료된 줄이면 거짓이고 아무것도 바꾸지 않는다
     */
    public boolean grantDay(Long userId, Long actionId, Instant now) {
        users.findByIdForUpdate(userId).orElseThrow();
        return grants.grant(actionId, userId, now.plus(DAY), now) > 0;
    }


    /** 24시간 허용 하나를 거둔다. 허용의 번호는 허용을 적은 승인 줄의 번호다. 남의 허용이거나 이미 거둔 허용이면 거짓이다. */
    public boolean revokeDay(Long userId, Long actionId, Instant now) {
        users.findByIdForUpdate(userId).orElseThrow();
        return grants.revoke(actionId, userId, now) > 0;
    }


    /** 그 사용자의 24시간 허용을 모두 거둔다. 어느 플러그인이든 연결을 끊거나 다시 등록할 때 사용자 행을 잠근 채 부른다. 영구 허용은 남는다. */
    public void revokeDays(Long userId, Instant now) {
        grants.revokeAllOfUser(userId, now);
    }


    /** 영구 허용을 켠다. 이미 켜져 있으면 처음 켠 시각을 그대로 둔다. */
    public void turnOnPermanent(Long userId, Instant now) {
        users.findByIdForUpdate(userId).orElseThrow();
        users.turnOnScheduledWrite(userId, now);
    }


    /** 영구 허용을 끈다. 예약 작업마다 준 24시간 허용은 그대로 둔다. */
    public void turnOffPermanent(Long userId) {
        users.findByIdForUpdate(userId).orElseThrow();
        users.turnOffScheduledWrite(userId);
    }
}
