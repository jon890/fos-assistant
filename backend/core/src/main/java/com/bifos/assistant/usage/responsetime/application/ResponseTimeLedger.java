package com.bifos.assistant.usage.responsetime.application;

import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.responsetime.domain.type.ResponseScope;
import com.bifos.assistant.usage.responsetime.domain.ResponseKind;
import com.bifos.assistant.usage.responsetime.domain.ResultState;
import com.bifos.assistant.usage.responsetime.domain.ResultState.Outcome;
import com.bifos.assistant.usage.responsetime.domain.ResultState.Settled;
import com.bifos.assistant.usage.responsetime.infra.repository.ResponseTimeQueries;
import com.bifos.assistant.usage.responsetime.infra.projection.SettleRow;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 측정한 실행을 종류별 묶음에 넣는다(응답 시간 추이 설계 「종류, 결과 전달과 묶음」, 스펙 REQ4, REQ5, DECISION21, DECISION33~35).
 *
 * <p>같은 사용자의 확정은 사용자 행을 잠근 트랜잭션에서 차례로 한다. 끝난 시각과 순번은 한 번 적고 바꾸지 않아 닫힌 묶음의 경계와 값이 바뀌지 않는다.
 * 맡긴 결과가 남은 성공 실행은 결과가 모두 전해지거나 닫힐 때까지 넣지 않는다. 그 사이 종류만 적어 두어 결과 대기 수로 센다. 순번은 사람이 보낸 turn
 * ({@code CHAT})만 받는다. 평가 문항({@code EVAL})은 끝난 시각과 결과만 적는다.
 */
@Service
@RequiredArgsConstructor
public class ResponseTimeLedger {

    /** 성공으로 끝난 뒤 답 저장 시각을 기다리는 시간이다. 넘으면 답을 저장하지 못한 실행으로 보고 실패로 넣는다. */
    static final Duration ANSWER_GRACE = Duration.ofMinutes(2);

    private final ResponseTimeQueries queries;
    private final AppUserRepository users;
    private final ResponseKinds kinds;
    private final DeliveredResults results;
    private final Clock clock;
    private final TransactionTemplate transactions;


    /**
     * 넣을 수 있으면 넣는다. 재지 않았거나 이미 넣었거나 아직 도는 실행, 결과를 기다리는 실행은 그대로 둔다.
     *
     * <p>넣을지 미리 보는 읽기는 트랜잭션 밖에서 한다. 확정 트랜잭션의 첫 읽기가 사용자 행의 잠금 읽기여야 MySQL 의 REPEATABLE READ 에서도 잠근 뒤의
     * 다시 읽기와 마지막 순번 조회가 다른 확정이 커밋한 최신 내용을 본다. 잠금 전에 일반 읽기를 하면 그 시점의 내용으로 순번을 매겨 같은 순번이 나온다.
     */
    public void settle(Long executionId) {
        SettleRow seen = queries.findSettleRow(executionId).orElse(null);
        if (!open(seen)) {
            return;
        }
        transactions.executeWithoutResult(status -> settleLocked(executionId, seen.getUserId()));
    }


    private void settleLocked(Long executionId, Long userId) {
        users.findByIdForUpdate(userId);
        SettleRow row = queries.findSettleRow(executionId).orElse(null);
        if (!open(row)) {
            return;
        }
        String kind = row.getKind();
        if (kind == null) {
            kind = kinds.of(executionId).name();
            queries.recordKind(executionId, kind);
        }
        Settled settled = settled(executionId, row, kind);
        if (settled == null) {
            return;
        }
        Integer seqAll = null;
        Integer seqTier = null;
        if (ResponseScope.CHAT.name().equals(row.getScope())) {
            seqAll = queries.maxSeqAll(row.getUserId(), kind) + 1;
            if (row.getModelTier() != null) {
                seqTier = queries.maxSeqTier(row.getUserId(), kind, row.getModelTier()) + 1;
            }
        }
        queries.settle(executionId, settled.outcome().name(), settled.doneAt(), seqAll, seqTier);
    }


    private static boolean open(SettleRow row) {
        return row != null && row.getScope() != null && row.getDoneAt() == null && !ExecutionStatus.RUNNING.name().equals(row.getStatus());
    }


    /** 실패와 중지는 turn 이 끝난 시각, 성공은 답 저장 시각과 맡긴 결과의 시각으로 정한다. 유예가 지나도 답을 저장하지 못한 성공은 실패로 본다. */
    private Settled settled(Long executionId, SettleRow row, String kind) {
        Instant now = clock.instant();
        Instant finished = row.getFinishedAt() == null ? now : row.getFinishedAt();
        if (ExecutionStatus.CANCELLED.name().equals(row.getStatus())) {
            return new Settled(Outcome.CANCELLED, finished);
        }
        if (!ExecutionStatus.SUCCEEDED.name().equals(row.getStatus())) {
            return new Settled(Outcome.FAILED, finished);
        }
        if (row.getAnsweredAt() == null) {
            // 보통 turn 은 완료와 답 저장 시각을 함께 커밋한다. 먼저 살펴보기나 서버가 다시 뜬 뒤 이어받은 답처럼 적지 않는 완료도 있어 유예를 두고, 지나도 없으면 실패로 본다
            return now.isBefore(finished.plus(ANSWER_GRACE)) ? null : new Settled(Outcome.FAILED, finished);
        }
        if (!ResponseKind.DELEGATED.name().equals(kind)) {
            return new Settled(Outcome.SUCCEEDED, row.getAnsweredAt());
        }
        return ResultState.settle(results.of(executionId, row.getConversationId(), row.getAnsweredAt()), row.getAnsweredAt(), now);
    }
}
