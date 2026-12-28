package com.bifos.assistant.quality.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.FeatureStatus;
import com.bifos.assistant.quality.domain.type.QualityFeature;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class QualityRunTest {

    private static final Instant START = Instant.parse("2026-11-20T01:00:00Z");


    private static QualityRun running() {
        return QualityRun.start(1L, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.PIPELINE, START);
    }


    private static FeatureResult failed(QualityFeature feature) {
        return new FeatureResult(feature, FeatureStatus.FAILED, "NO_SOURCES", 1200, UUID.randomUUID(), List.of(11L, 12L));
    }


    @Test
    @DisplayName("정리 중단 표시를 쓰기 전에 저장한 미완료 평가는 계속 다시 정리한다")
    void retriesUncleanedLegacyEval() {
        EvalResult result = EvalResult.read("{\"bundles\":[],\"items\":[],\"cleaned\":false}");

        assertThat(result.needsCleanup()).isTrue();
    }


    @Test
    @DisplayName("기능 결과를 더하면 문항 수와 모델 호출 수가 쌓인다")
    void recordsFeatureResults() {
        QualityRun run = running();

        run.record(failed(QualityFeature.SEARCH), 2);
        run.record(new FeatureResult(QualityFeature.IMAGE, FeatureStatus.PASSED, null, 900, null, List.of()), 1);

        assertThat(run.itemCount()).isEqualTo(2);
        assertThat(run.modelCallCount()).isEqualTo(3);
        assertThat(run.results()).extracting(FeatureResult::feature)
            .containsExactly(QualityFeature.SEARCH, QualityFeature.IMAGE);
        assertThat(run.running()).isTrue();
    }


    @Test
    @DisplayName("끝내면 상태와 끝난 시각, 걸린 시간이 적힌다")
    void finishWritesOutcome() {
        QualityRun run = running();

        run.finish(QualityRunStatus.FAILED, START.plusSeconds(90));

        assertThat(run.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(run.finishedAt()).isEqualTo(START.plusSeconds(90));
        assertThat(run.elapsedMs()).isEqualTo(90_000L);
    }


    @Test
    @DisplayName("끝난 줄은 다시 바뀌지 않는다")
    void finishedRunDoesNotChange() {
        QualityRun run = running();
        run.finish(QualityRunStatus.PASSED, START.plusSeconds(5));

        assertThatThrownBy(() -> run.finish(QualityRunStatus.FAILED, START.plusSeconds(6)))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> run.record(failed(QualityFeature.SEARCH), 1)).isInstanceOf(IllegalStateException.class);
        assertThat(run.status()).isEqualTo(QualityRunStatus.PASSED);
    }


    @Test
    @DisplayName("도는 상태로는 끝내지 않는다")
    void finishRejectsRunning() {
        assertThatThrownBy(() -> running().finish(QualityRunStatus.RUNNING, START))
            .isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    @DisplayName("30일 정리는 대화와 실행 링크만 비우고 결과와 까닭은 남긴다")
    void dropLinksKeepsVerdicts() {
        QualityRun run = running();
        run.record(failed(QualityFeature.SEARCH), 1);
        run.finish(QualityRunStatus.FAILED, START.plusSeconds(1));

        run.dropLinks();

        FeatureResult kept = run.results().getFirst();
        assertThat(kept.conversationPublicId()).isNull();
        assertThat(kept.executionIds()).isEmpty();
        assertThat(kept.status()).isEqualTo(FeatureStatus.FAILED);
        assertThat(kept.reasonCode()).isEqualTo("NO_SOURCES");
    }


    @Test
    @DisplayName("지우지 못한 대화의 링크는 남기고 지운 대화의 링크만 비운다")
    void dropLinksKeepsUnremovedConversations() {
        QualityRun run = running();
        FeatureResult removed = new FeatureResult(QualityFeature.SEARCH, FeatureStatus.FAILED, "NO_SOURCES", 1, UUID.randomUUID(), List.of(1L));
        FeatureResult kept = new FeatureResult(QualityFeature.IMAGE, FeatureStatus.FAILED, "NO_IMAGE", 1, UUID.randomUUID(), List.of(2L));
        run.record(removed, 1);
        run.record(kept, 1);
        run.finish(QualityRunStatus.FAILED, START.plusSeconds(1));

        run.dropLinks(Set.of(removed.conversationPublicId()));

        assertThat(run.results().get(0).conversationPublicId()).isNull();
        assertThat(run.results().get(0).executionIds()).isEmpty();
        assertThat(run.results().get(1).conversationPublicId()).isEqualTo(kept.conversationPublicId());
        assertThat(run.results().get(1).executionIds()).containsExactly(2L);
    }


    @Test
    @DisplayName("앞 대화 번호는 저장했다 읽어도 남고, 그 칸이 없던 옛 결과는 빈 목록으로 읽힌다")
    void setupConversationIdsSurviveJsonAndDefaultToEmpty() {
        EvalResult.ItemResult item = new EvalResult.ItemResult("service-concepts", "memory-summary-recall", EvalItemStatus.RUNNING, null, List.of(),
            0, START, 32L, null, List.of(), false, List.of(31L));
        EvalResult written = EvalResult.started(null, List.of("service-concepts")).withItem(item);

        EvalResult.ItemResult read = EvalResult.read(EvalResult.write(written)).items().getFirst();
        String old = EvalResult.write(written).replace(",\"setupConversationIds\":[31]", "");
        EvalResult.ItemResult legacy = EvalResult.read(old).items().getFirst();

        assertThat(EvalResult.write(written)).doesNotContain("\"conversationIds\"");
        assertThat(read.setupConversationIds()).containsExactly(31L);
        assertThat(read.conversationIds()).containsExactly(31L, 32L);
        assertThat(old).doesNotContain("setupConversationIds");
        assertThat(legacy.setupConversationIds()).isEmpty();
        assertThat(legacy.conversationIds()).containsExactly(32L);
    }


    @Test
    @DisplayName("문항 점수의 보충 글 칸은 저장했다 읽어도 남고, 그 칸이 없던 옛 결과는 null 로 읽힌다")
    void supplementSurvivesJsonAndDefaultsToNull() {
        EvalResult.AnswerScore score = new EvalResult.AnswerScore("sources", true, 1, 1, 0, 0, new EvalResult.FormatCheck(0), true);
        EvalResult.ItemResult item = new EvalResult.ItemResult("answer-hard", "research-ai-jobs", EvalItemStatus.FAILED, "RULES",
            List.of("SUPPLEMENT_ANSWER"), 0, START, 32L, null, List.of(), true, List.of(), score);
        String json = EvalResult.write(EvalResult.started(null, List.of("answer-hard")).withItem(item));
        String old = json.replace(",\"supplement\":true", "");

        assertThat(EvalResult.read(json).items().getFirst().answer().supplement()).isTrue();
        assertThat(EvalResult.read(json.replace("\"bareUrls\":0", "\"sourceListForm\":true,\"bareUrls\":2,\"longParagraphs\":1")).items().getFirst().answer().format())
            .as("세지 않게 된 옛 참고 칸이 남은 기록도 읽는다").isEqualTo(new EvalResult.FormatCheck(2));
        assertThat(old).doesNotContain("supplement");
        assertThat(EvalResult.read(old).items().getFirst().answer().supplement()).isNull();
    }


    @Test
    @DisplayName("평가 줄은 고른 문항 수를 그대로 두고 결과를 바꿔 적으며, 배포 뒤 확인 메서드는 거절한다")
    void evalRunKeepsItemCountAndRejectsDeployCheckMethods() {
        QualityRun run = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 5, EvalResult.started("MEDIUM", List.of("service-concepts")), START);
        EvalResult.ItemResult item = new EvalResult.ItemResult("service-concepts", "files-put", EvalItemStatus.PASSED, null, List.of(), 1200,
            START, 31L, null, List.of(), false);

        run.recordEval(run.evalResult().withItem(item));

        assertThat(run.kind()).isEqualTo(QualityRunKind.EVAL);
        assertThat(run.itemCount()).isEqualTo(5);
        assertThat(run.modelCallCount()).isZero();
        assertThat(run.evalResult().tier()).isEqualTo("MEDIUM");
        assertThat(run.evalResult().items()).containsExactly(item);
        assertThatThrownBy(run::results).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> run.record(failed(QualityFeature.SEARCH), 1)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> running().evalResult()).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("같은 문항을 다시 적으면 앞 줄을 바꾸고, 끝난 평가도 비우기 끝남을 적을 수 있다")
    void evalItemIsReplacedAndCleanedAfterFinish() {
        QualityRun run = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("b")), START);
        EvalResult.ItemResult started = new EvalResult.ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, START, 31L, null, List.of(), false);
        run.recordEval(run.evalResult().withItem(started));
        run.recordEval(run.evalResult().withItem(new EvalResult.ItemResult("b", "q", EvalItemStatus.FAILED, "MISSING_TOOL", List.of("MISSING_TOOL:task_create"),
            10, START, 31L, UUID.randomUUID(), List.of(5L), false)));
        run.finish(QualityRunStatus.FAILED, START.plusSeconds(5));

        run.replaceEval(run.evalResult().markCleaned());

        assertThat(run.evalResult().items()).singleElement().extracting(EvalResult.ItemResult::status).isEqualTo(EvalItemStatus.FAILED);
        assertThat(run.evalResult().cleaned()).isTrue();
        assertThatThrownBy(() -> run.recordEval(run.evalResult())).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("실행 슬롯은 도는 줄만 쥐고 끝난 뒤에도 놓기 전까지 남으며, 격리 시각은 처음 적은 값을 지킨다")
    void slotIsHeldUntilReleased() {
        QualityRun run = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("b")), START);
        assertThat(run.holdsSlot()).isFalse();

        run.occupySlot();
        run.finish(QualityRunStatus.FAILED, START.plusSeconds(5));

        assertThat(run.holdsSlot()).as("비우기를 마칠 때까지 쥔다").isTrue();
        assertThatThrownBy(run::occupySlot).isInstanceOf(IllegalStateException.class);
        run.replaceEval(run.evalResult().markIsolated(START.plusSeconds(60)).markIsolated(START.plusSeconds(120)));
        run.releaseSlot();
        assertThat(run.holdsSlot()).isFalse();
        assertThat(run.evalResult().isolatedAt()).isEqualTo(START.plusSeconds(60));
        assertThat(EvalResult.read(EvalResult.write(run.evalResult())).isolatedAt()).isEqualTo(START.plusSeconds(60));
    }


    private static ScenarioDefinition definition() {
        return new ScenarioDefinition("card", "카드", 2, false, "chat", null, List.of(
            new ScenarioDefinition.Step("ask", "물어", null, null),
            new ScenarioDefinition.Step("press", null, new ScenarioDefinition.Press("follow-up", "accept"), null)));
    }


    @Test
    @DisplayName("시나리오 줄은 단계를 모두 미실행으로 두고 시작하며, 결과를 적고 다시 읽으면 같은 값이다")
    void scenarioRunStartsWithNotRunSteps() {
        QualityRun run = QualityRun.startScenario(1L, QualityRunTrigger.ADMIN, ScenarioResult.started(definition()), START.plusSeconds(600), START);

        assertThat(run.kind()).isEqualTo(QualityRunKind.SCENARIO);
        assertThat(run.itemCount()).isEqualTo(2);
        assertThat(run.scenarioResult().steps()).extracting(ScenarioResult.StepResult::status)
            .containsExactly(ScenarioStepStatus.NOT_RUN, ScenarioStepStatus.NOT_RUN);
        run.recordScenario(run.scenarioResult().withStep(new ScenarioResult.StepResult("ask", "send", ScenarioStepStatus.PASSED, null, List.of("card=follow-up"),
            List.of("card=follow-up"), START, START.plusSeconds(3), 31L, UUID.randomUUID())));

        assertThat(run.modelCallCount()).isZero();
        assertThat(run.scenarioResult().steps()).extracting(ScenarioResult.StepResult::conversationId).contains(31L);
        assertThat(run.scenarioResult().version()).isEqualTo(2);
        assertThatThrownBy(run::evalResult).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("마감이 지난 도는 시나리오를 끝내면 시작한 단계는 끊김, 시작하지 않은 단계는 미실행으로 남고 줄은 실패다")
    void expireClosesRunningSteps() {
        QualityRun run = QualityRun.startScenario(1L, QualityRunTrigger.ADMIN, ScenarioResult.started(definition()), START.plusSeconds(600), START);
        run.recordScenario(run.scenarioResult().withStep(new ScenarioResult.StepResult("ask", "send", ScenarioStepStatus.RUNNING, null, List.of(),
            List.of(), START, null, 31L, null)));

        assertThat(run.pastDeadline(START.plusSeconds(599))).isFalse();
        assertThat(run.pastDeadline(START.plusSeconds(600))).isTrue();
        run.expire("INTERRUPTED", START.plusSeconds(601));
        run.markIsolated(START.plusSeconds(601));

        assertThat(run.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(run.scenarioResult().steps()).extracting(ScenarioResult.StepResult::status)
            .containsExactly(ScenarioStepStatus.INTERRUPTED, ScenarioStepStatus.NOT_RUN);
        assertThat(run.scenarioResult().isolatedAt()).isEqualTo(START.plusSeconds(601));
    }


    @Test
    @DisplayName("마감이 없는 평가 줄은 오래 돌아도 마감이 지나지 않고, 마감이 지난 평가는 도는 문항을 끊김으로 닫는다")
    void evalDeadline() {
        QualityRun old = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("b")), START);
        assertThat(old.pastDeadline(START.plusSeconds(365L * 24 * 3600))).isFalse();

        QualityRun run = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started("MEDIUM", List.of("b")), START);
        run.limitUntil(START.plusSeconds(60));
        run.recordEval(run.evalResult().withItem(new EvalResult.ItemResult("b", "q", EvalItemStatus.RUNNING, null, List.of(), 0, START, 31L,
            UUID.randomUUID(), List.of(), false)));
        run.expire("INTERRUPTED", START.plusSeconds(61));

        assertThat(run.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(run.evalResult().items()).singleElement().extracting(EvalResult.ItemResult::reasonCode).isEqualTo("INTERRUPTED");
    }
}
