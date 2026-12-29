package com.bifos.assistant.quality.startup.application.service;

import com.bifos.assistant.quality.application.DeployCheckCleaner;
import com.bifos.assistant.quality.application.DeployCheckRuns;
import com.bifos.assistant.quality.application.EvalCleaner;
import com.bifos.assistant.quality.application.EvalRuns;
import com.bifos.assistant.quality.application.EvaluationUserService;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 비서가 다시 떠 끊긴 평가를 닫고 남은 것을 비운다(docs/features/admin/admin-eval-service/design.md 의 「비서가 다시 뜰 때」).
 *
 * <ol>
 * <li>평가 전용 사용자에게 남은 예약 작업을 보관 처리한다({@link #archiveLeftTasks})
 * <li>도는 배포 뒤 확인을 닫고 관리자에게 알린다({@link #closeInterrupted})
 * <li>도는 시나리오를 닫는다
 * <li>도는 평가의 차례를 끊김으로 바꾼다
 * <li>비우지 못한 것을 다시 비운다({@link #cleanLeft}). 기동을 막지 않게 평가를 받기 시작한 뒤에 돈다
 * </ol>
 *
 * <p>닫을 때는 비서 DB 의 대화에 지울 때를 먼저 적고 평가 DB 의 줄을 닫는다. 둘 사이에 멈추면 줄이 도는 중으로 남아 다음 기동이 다시 닫고, 적힌 지울 때는 바꾸지
 * 않는다. 모두 두 번 돌려도 결과가 같다.
 */
@Service
@RequiredArgsConstructor
public class EvaluationRestart {

    private final EvalRunStore runs;
    private final EvaluationUserService evaluationUsers;
    private final DeployCheckCleaner deployCheckCleaner;
    private final DeployCheckRuns deployChecks;
    private final EvalRuns evals;
    private final EvalCleaner cleaner;
    private final LegacyEvalConversations legacy;


    /** 앞 서버가 남긴 예약 작업을 치운다. 두면 모델 고정 없이 발화하므로 평가 DB 를 기다리지 않는다. */
    public void archiveLeftTasks() {
        deployCheckCleaner.archiveLeftTasks();
    }


    /** 끊긴 실행을 모두 닫는다. 평가 DB 에 접속한 뒤 새 평가를 받기 전, 도는 실행이 하나도 없을 때 부른다. */
    public void closeInterrupted() {
        keepInterrupted(QualityRunKind.DEPLOY_CHECK);
        deployChecks.interruptRunning();
        keepInterrupted(QualityRunKind.SCENARIO);
        evals.interruptRunningScenarios();
        keepInterrupted(QualityRunKind.EVAL);
        evals.interruptRunning();
    }


    /** 끊긴 실행이 남긴 것을 비운다. 새 평가와 함께 돌아도 된다. 다 비우지 못한 것은 하루 정리가 이어서 비운다. */
    public void cleanLeft() {
        cleaner.recleanFinished();
        legacy.drop();
        cleaner.dropDeadLinks();
    }


    private void keepInterrupted(QualityRunKind kind) {
        for (QualityRun run : runs.findRunning(kind)) {
            evaluationUsers.find(run.groupId()).map(EvaluationUserService::asCurrentUser)
                .ifPresent(evaluation -> cleaner.keepInterrupted(evaluation, run.publicId()));
        }
    }
}
