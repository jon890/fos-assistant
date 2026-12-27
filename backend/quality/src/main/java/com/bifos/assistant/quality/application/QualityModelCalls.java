package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage.ExpectedTurn;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage.TurnCounts;
import com.bifos.assistant.quality.application.dto.ModelCallNotice;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.infra.QualityModelCallStore;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 평가에 속한 호출만 모으고, 턴 종료와 비교해 확인 범위를 판정한다. 받은 순번은 실행 기록과 대조해야 셀 수 있어 비서 DB 에 두고, 평가 DB 에는 끝낼 때 센 수만
 * 적는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QualityModelCalls {

    private final EvalRunStore runs;
    private final QualityModelCallStore store;
    private final TransactionTemplate transactions;


    /** 도는 평가의 순번만 비서 DB 에 적는다. 끝난 평가의 순번은 저장하지 않는다. 부르는 쪽이 실행을 닫는 쪽과 같은 잠금을 쥔다. */
    public boolean receive(String profile, ModelCallNotice notice) {
        Optional<QualityRun> run = runs.findByPublicId(RunSession.qualityRunOf(notice.rootSessionId()))
            .filter(QualityRun::running)
            .filter(row -> row.modelCallsComplete() != null);
        if (run.isEmpty()) {
            return false;
        }
        QualityRun row = run.get();
        Optional<Long> executionId = store.executionId(row.groupId(), profile, notice);
        executionId.ifPresent(id -> transactions.executeWithoutResult(status -> store.record(row.publicId(), id, notice)));
        return executionId.isPresent();
    }


    /**
     * 실행을 닫는 평가 DB 트랜잭션 안에서 합을 줄에 적는다. 비서 DB 의 수집 자료는 그 트랜잭션이 커밋된 뒤 비운다. 먼저 비우면 커밋하지 못했을 때 센 수를
     * 잃는다. 커밋한 뒤 비우지 못한 것은 {@link #clearAll} 이 다음 기동에 비운다.
     */
    void finish(QualityRun run, boolean settled) {
        if (run.modelCallsComplete() == null) {
            return;
        }
        ModelCallCoverage coverage = store.coverage(run.publicId(), RunSession.qualityPrefix(run.publicId()));
        List<TurnCounts> turns = coverage.received();
        boolean complete = settled && turns.stream().allMatch(TurnCounts::complete)
            && coverage.expected().stream().allMatch(expected -> covered(expected, turns));
        run.finishModelCalls(turns.stream().mapToInt(TurnCounts::confirmed).sum(), complete);
        UUID publicId = run.publicId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                clear(publicId);
            }
        });
    }


    private void clear(UUID runPublicId) {
        try {
            // 막 커밋한 평가 DB 트랜잭션의 뒤처리에 섞이지 않게 비서 DB 의 새 트랜잭션으로 지운다
            TransactionTemplate separate = new TransactionTemplate(transactions.getTransactionManager());
            separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            separate.executeWithoutResult(status -> store.clear(runPublicId));
        } catch (RuntimeException ex) {
            log.warn("센 모델 호출 순번을 비우지 못했다. 다음 기동이 비운다 run={}", runPublicId, ex);
        }
    }


    /** 도는 평가가 하나도 없을 때 남은 순번을 모두 비운다. 평가 DB 에 접속해 끊긴 실행을 닫은 뒤, 평가를 받기 전에 부른다. */
    public void clearAll() {
        transactions.executeWithoutResult(status -> store.clearAll());
    }


    private static boolean covered(ExpectedTurn expected, List<TurnCounts> turns) {
        return expected.ended() && turns.stream().anyMatch(turn -> turn.executionId().equals(expected.executionId())
            && turn.sessionId().equals(expected.sessionId()));
    }
}
