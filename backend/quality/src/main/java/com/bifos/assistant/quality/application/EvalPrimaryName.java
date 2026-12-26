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
 * 문항 앞에서 평가 사용자를 문항이 정한 상태로 두고 문항을 돌린 뒤 되돌린다. 기본 비서 이름(agent-avatar design 의 「품질 묶음」)과 사용자 프로필의 준비
 * ({@code setup.userProfile}, user-profile design 의 「검증 전략」)다. 사용자 프로필은 준비가 없는 문항도 켜진 빈 상태로 되돌린다.
 *
 * <p>준비하지 못하면 그 문항만 실패로 적고 다음 문항으로 간다. 되돌리기가 실패해도 문항 결과를 가리지 않고 경고만 남긴다. 다음 평가와 다음 문항이 시작할 때 다시
 * 되돌린다.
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


    /** 문항의 준비를 하고 {@code body} 를 돌린다. 준비하지 못하면 문항을 실패로 적고 {@code renameFailed} 를 준다. */
    <T> T run(Long runId, String bundleId, EvalQuestion question, CurrentUser evaluation, Supplier<T> body, T renameFailed) {
        try {
            evaluationUsers.resetProfile(evaluation, question.setup().userProfile());
            if (question.primaryName() != null) {
                evaluationUsers.namePrimary(evaluation, question.primaryName());
            }
        } catch (RuntimeException ex) {
            log.warn("평가 문항의 준비(비서 이름, 사용자 프로필)를 하지 못해 문항을 실패로 적는다 bundle={} question={}", bundleId, question.id(), ex);
            runs.record(runId, new ItemResult(bundleId, question.id(), EvalItemStatus.FAILED, EvalRunner.RUN_FAILED, List.of(), 0, null, null, null,
                List.of(), question.keepConversation()).withDefinitionVersion(question.definitionVersion()));
            return renameFailed;
        }
        try {
            return body.get();
        } finally {
            if (question.primaryName() != null) {
                try {
                    evaluationUsers.namePrimary(evaluation, null);
                } catch (RuntimeException ex) {
                    log.warn("평가 비서의 이름을 되돌리지 못했다 bundle={} question={}", bundleId, question.id(), ex);
                }
            }
            try {
                evaluationUsers.resetProfile(evaluation, null);
            } catch (RuntimeException ex) {
                log.warn("평가 사용자의 프로필을 되돌리지 못했다 bundle={} question={}", bundleId, question.id(), ex);
            }
        }
    }
}
