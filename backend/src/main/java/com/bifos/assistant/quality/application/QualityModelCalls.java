package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage.ExpectedTurn;
import com.bifos.assistant.quality.application.dto.ModelCallCoverage.TurnCounts;
import com.bifos.assistant.quality.application.dto.ModelCallNotice;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.infra.QualityModelCallStore;
import com.bifos.assistant.quality.infra.QualityRunRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 평가에 속한 호출만 모으고, 턴 종료와 비교해 확인 범위를 판정한다. */
@Service
@RequiredArgsConstructor
public class QualityModelCalls {

    private final QualityRunRepository runs;
    private final QualityModelCallStore store;


    public boolean receive(String profile, ModelCallNotice notice) {
        Optional<QualityRun> run = runs.findByPublicId(RunSession.qualityRunOf(notice.rootSessionId()))
            .filter(QualityRun::running)
            .filter(row -> row.modelCallsComplete() != null);
        if (run.isEmpty()) {
            return false;
        }
        QualityRun row = run.get();
        Optional<Long> executionId = store.executionId(row.groupId(), profile, notice);
        executionId.ifPresent(id -> store.record(row.id(), id, notice));
        return executionId.isPresent();
    }


    /** 실행을 닫는 트랜잭션 안에서 합을 저장하고 수집 자료를 비운다. */
    void finish(QualityRun run, boolean settled) {
        if (run.modelCallsComplete() == null) {
            return;
        }
        ModelCallCoverage coverage = store.coverage(run.id(), RunSession.qualityPrefix(run.publicId()));
        List<TurnCounts> turns = coverage.received();
        boolean complete = settled && turns.stream().allMatch(TurnCounts::complete)
            && coverage.expected().stream().allMatch(expected -> covered(expected, turns));
        run.finishModelCalls(turns.stream().mapToInt(TurnCounts::confirmed).sum(), complete);
        store.clear(run.id());
    }


    private static boolean covered(ExpectedTurn expected, List<TurnCounts> turns) {
        return expected.ended() && turns.stream().anyMatch(turn -> turn.executionId().equals(expected.executionId())
            && turn.sessionId().equals(expected.sessionId()));
    }
}
