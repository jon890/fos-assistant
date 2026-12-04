package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 문항이 정한 기본 비서 이름으로 문항을 돌리고 기본 이름으로 되돌린다(agent-avatar design 의 「품질 묶음」).
 *
 * <p>이름을 바꾸지 못하면 그 문항만 실패로 적고 다음 문항으로 간다. 되돌리기가 실패해도 문항 결과를 가리지 않고 경고만 남긴다. 다음 평가가 시작할 때 다시 되돌린다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class EvalPrimaryName {

    private final EvaluationUserService evaluationUsers;
    private final EvalRuns runs;


    /** 앞 평가가 문항이 바꾼 이름을 되돌리지 못하고 멈췄으면 이름을 짓지 않은 문항이 그 이름으로 돈다. 평가를 시작할 때 먼저 되돌린다. */
    void reset(CurrentUser evaluation) {
        evaluationUsers.namePrimary(evaluation, null);
    }


    /** 문항에 이름이 없으면 {@code body} 를 그대로 돌린다. 이름을 바꾸지 못하면 문항을 실패로 적고 {@code renameFailed} 를 준다. */
    <T> T run(Long runId, String bundleId, EvalQuestion question, CurrentUser evaluation, Supplier<T> body, T renameFailed) {
        if (question.primaryName() == null) {
            return body.get();
        }
        try {
            evaluationUsers.namePrimary(evaluation, question.primaryName());
        } catch (RuntimeException ex) {
            log.warn("평가 비서의 이름을 바꾸지 못해 문항을 실패로 적는다 bundle={} question={}", bundleId, question.id(), ex);
            runs.record(runId, new ItemResult(bundleId, question.id(), EvalItemStatus.FAILED, EvalRunner.RUN_FAILED, List.of(), 0, null, null, null,
                List.of(), question.keepConversation()), 0);
            return renameFailed;
        }
        try {
            return body.get();
        } finally {
            try {
                evaluationUsers.namePrimary(evaluation, null);
            } catch (RuntimeException ex) {
                log.warn("평가 비서의 이름을 되돌리지 못했다 bundle={} question={}", bundleId, question.id(), ex);
            }
        }
    }
}
