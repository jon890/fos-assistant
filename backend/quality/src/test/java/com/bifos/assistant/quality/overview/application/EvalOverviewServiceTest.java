package com.bifos.assistant.quality.overview.application;

import static com.bifos.assistant.quality.overview.application.EvalSamples.ADMIN;
import static com.bifos.assistant.quality.overview.application.EvalSamples.MODEL_A;
import static com.bifos.assistant.quality.overview.application.EvalSamples.MODEL_B;
import static com.bifos.assistant.quality.overview.application.EvalSamples.NOW;
import static com.bifos.assistant.quality.overview.application.EvalSamples.atTurn;
import static com.bifos.assistant.quality.overview.application.EvalSamples.cost;
import static com.bifos.assistant.quality.overview.application.EvalSamples.failed;
import static com.bifos.assistant.quality.overview.application.EvalSamples.interrupted;
import static com.bifos.assistant.quality.overview.application.EvalSamples.item;
import static com.bifos.assistant.quality.overview.application.EvalSamples.local;
import static com.bifos.assistant.quality.overview.application.EvalSamples.passed;
import static com.bifos.assistant.quality.overview.application.EvalSamples.run;
import static com.bifos.assistant.quality.overview.application.EvalSamples.served;
import static com.bifos.assistant.quality.overview.application.EvalSamples.skipped;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalCause;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.overview.application.dto.EvalCauseCounts;
import com.bifos.assistant.quality.overview.application.dto.EvalCauseRow;
import com.bifos.assistant.quality.overview.application.dto.EvalModelUsage;
import com.bifos.assistant.quality.overview.application.dto.EvalOverview;
import com.bifos.assistant.quality.overview.application.dto.EvalOverviewSource;
import com.bifos.assistant.quality.overview.application.dto.RunningEval;
import com.bifos.assistant.quality.overview.application.dto.StuckQuestion;
import com.bifos.assistant.shared.error.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EvalOverviewServiceTest {

    private final EvalRunStore rows = mock(EvalRunStore.class);
    private final EvalBundles bundles = mock(EvalBundles.class);
    private final EvalOverviewService service = new EvalOverviewService(rows, bundles, Clock.fixed(NOW, ZoneOffset.UTC));


    @Test
    @DisplayName("마지막 결과까지 두 번 이상 이어서 막힌 문항만 나오고, 한 번 막혔거나 마지막에 통과한 문항은 나오지 않는다")
    void listsOnlyStuckQuestions() {
        EvalOverview overview = overview(
            run(1, 5, passed("twice", cost(1L, "USD")), failed("recovered", "RULES", null), passed("once", null)),
            run(2, 4, failed("twice", "TIMED_OUT", cost(2L, "USD")), failed("recovered", "RULES", null), passed("once", null)),
            run(3, 3, failed("twice", "RULES", cost(4L, "USD"), "NO_ASK:-"), passed("recovered", null), failed("once", "RULES", null)));

        assertThat(overview.stuck()).singleElement().satisfies(stuck -> {
            assertThat(stuck.question()).isEqualTo("twice");
            assertThat(stuck.bundleTitle()).as("묶음 파일에 없는 묶음은 식별자를 보인다").isEqualTo("demo");
            assertThat(stuck.ran()).isEqualTo(3);
            assertThat(stuck.notPassed()).isEqualTo(2);
            assertThat(stuck.streak()).isEqualTo(2);
            assertThat(stuck.streakCauses()).isEqualTo(new EvalCauseCounts(1, 0, 1, 0));
            assertThat(stuck.lastReasonCode()).isEqualTo("RULES");
            assertThat(stuck.lastRule()).isEqualTo("NO_ASK");
            assertThat(stuck.lastStoppedTurn()).as("차례를 적기 전의 기록이다").isNull();
            assertThat(stuck.lastPassedAt()).isNotNull();
            assertThat(stuck.costMicros()).isEqualTo(7L);
            assertThat(stuck.lastRunPublicId().getLeastSignificantBits()).isEqualTo(3L);
        });
    }


    @Test
    @DisplayName("막힌 문항의 멈춘 차례는 마지막 결과의 것이다")
    void readsStoppedTurnOfLastResult() {
        EvalOverview overview = overview(
            run(1, 2, atTurn(failed("q", "TIMED_OUT", null), 1, EvalTurnState.STOPPED)),
            run(2, 1, atTurn(failed("q", "RULES", null, "NO_ASK:-"), 3, EvalTurnState.STOPPED)));

        assertThat(overview.stuck()).extracting(StuckQuestion::lastStoppedTurn).containsExactly(3);
    }


    @Test
    @DisplayName("건너뛴 결과와 도는 문항은 이어진 횟수를 늘리거나 끊지 않고, 정한 모델이 달라도 이어서 센다")
    void skippedResultKeepsStreak() {
        EvalOverview overview = overview(
            run(1, 5, null, MODEL_A, failed("q", "RUN_FAILED", null)),
            run(2, 4, skipped("q")),
            run(3, 3, null, MODEL_B, failed("q", "RUN_FAILED", null)),
            run(4, 2, item("q", EvalItemStatus.RUNNING, null, List.of(), null)));

        assertThat(overview.stuck()).singleElement().satisfies(stuck -> {
            assertThat(stuck.streak()).isEqualTo(2);
            assertThat(stuck.ran()).isEqualTo(2);
            assertThat(stuck.lastPassedAt()).isNull();
        });
        assertThat(overview.current().skipped()).isEqualTo(1);
        assertThat(overview.current().items()).isEqualTo(2);
        assertThat(overview.current().runs()).as("건너뛰기만 했거나 아직 끝난 문항이 없는 평가는 세지 않는다").isEqualTo(2);
    }


    @Test
    @DisplayName("막힌 문항은 이어진 횟수, 통과하지 못한 수, 비용이 큰 순서이고 비용을 모르는 문항은 뒤다")
    void sortsStuckQuestions() {
        ItemResult[] each = {failed("unknown", "RULES", null), failed("cheap", "RULES", cost(1L, "USD")), failed("dear", "RULES", cost(9L, "USD"))};
        EvalOverview overview = overview(
            run(1, 6, failed("long", "RULES", null), failed("often", "RULES", null)),
            run(2, 5, failed("long", "RULES", null), passed("often", null)),
            run(3, 4, append(each, failed("long", "RULES", null), failed("often", "RULES", null))),
            run(4, 3, append(each, failed("long", "RULES", null), failed("often", "RULES", null))));

        assertThat(overview.stuck()).extracting(StuckQuestion::question).containsExactly("long", "often", "dear", "cheap", "unknown");
    }


    @Test
    @DisplayName("막힌 문항은 50개까지만 준다")
    void limitsStuckQuestions() {
        List<ItemResult> items = new ArrayList<>();
        for (int index = 0; index < 51; index++) {
            items.add(failed("q" + index, "RULES", null));
        }
        ItemResult[] each = items.toArray(ItemResult[]::new);

        assertThat(overview(run(1, 2, each), run(2, 1, each)).stuck()).hasSize(50);
    }


    @Test
    @DisplayName("앞 기간에 돈 문항이 없으면 앞 합계는 null 이고, 있으면 앞 기간의 것만 센다")
    void splitsPeriods() {
        assertThat(overview(run(2, 1, passed("q", null))).previous()).isNull();
        assertThat(overview(run(1, 20, skipped("q")), run(2, 1, passed("q", null))).previous()).as("건너뛰기만 한 기간").isNull();

        EvalOverview both = overview(run(1, 20, failed("q", "RULES", null)), run(2, 14, passed("q", null)));

        assertThat(both.from()).isEqualTo(NOW.minus(Duration.ofDays(14)));
        assertThat(both.to()).isEqualTo(NOW);
        assertThat(both.previous().items()).isEqualTo(1);
        assertThat(both.previous().passed()).isZero();
        assertThat(both.current().items()).as("기간이 시작하는 순간의 평가는 이번 기간이다").isEqualTo(1);
        assertThat(both.current().passed()).isEqualTo(1);
    }


    @Test
    @DisplayName("비용이 비어 있는 문항은 0 으로 더하지 않고 모르는 수로 센다")
    void countsUnknownCost() {
        EvalOverview overview = overview(run(1, 1, passed("a", cost(5L, "USD")), passed("b", cost(null, null)), passed("c", null)));
        EvalOverview none = overview(run(1, 1, passed("a", null)));

        assertThat(overview.current().costMicros()).isEqualTo(5L);
        assertThat(overview.current().currency()).isEqualTo("USD");
        assertThat(overview.current().costUnknown()).isEqualTo(2);
        assertThat(overview.current().inputTokens()).isEqualTo(200L);
        assertThat(none.current().costMicros()).isNull();
        assertThat(none.current().costUnknown()).isEqualTo(1);
    }


    @Test
    @DisplayName("화폐가 섞이면 비용을 비우고 센 문항을 모두 모르는 수로 센다")
    void clearsMixedCurrency() {
        EvalOverview overview = overview(run(1, 1, passed("a", cost(5L, "USD")), passed("b", cost(7L, "KRW"))));

        assertThat(overview.current().costMicros()).isNull();
        assertThat(overview.current().currency()).isNull();
        assertThat(overview.current().costUnknown()).isEqualTo(2);
    }


    @Test
    @DisplayName("까닭마다 횟수와 서로 다른 문항 수를 세고, 규칙을 여럿 어긴 결과도 한 줄에만 든다")
    void groupsCauses() {
        EvalOverview overview = overview(
            run(1, 2, failed("a", "RULES", cost(1L, "USD"), "MISSING_WORD:x", "NO_ASK:-"), failed("b", "RULES", null), failed("c", "BUSY", null)),
            run(2, 1, failed("a", "RULES", cost(2L, "USD"), "MISSING_WORD:y"), passed("b", null), failed("c", "ACTION_FAILED", null, "PRESS:x")));

        assertThat(overview.causes()).containsExactlyInAnyOrder(
            new EvalCauseRow(EvalCause.ANSWER, "RULES", "MISSING_WORD", 2, 1, 3L, "USD", 0),
            new EvalCauseRow(EvalCause.UNKNOWN, "RULES", null, 1, 1, null, null, 1),
            new EvalCauseRow(EvalCause.ENVIRONMENT, "BUSY", null, 1, 1, null, null, 1),
            new EvalCauseRow(EvalCause.UNKNOWN, "ACTION_FAILED", null, 1, 1, null, null, 1));
        assertThat(overview.causes().getFirst().rule()).as("횟수가 많은 것부터다").isEqualTo("MISSING_WORD");
        assertThat(overview.current().causes()).isEqualTo(new EvalCauseCounts(2, 1, 0, 2));
    }


    @Test
    @DisplayName("대상 없이 이름만 남는 답변 품질 실패도 규칙 이름마다 따로 센다")
    void countsRulesWithoutTargetByName() {
        EvalOverview overview = overview(run(1, 1, failed("a", "RULES", null, "MISSING_DATE"), failed("b", "RULES", null, "MISSING_SOURCE")));

        assertThat(overview.causes()).extracting(EvalCauseRow::rule).containsExactlyInAnyOrder("MISSING_DATE", "MISSING_SOURCE");
    }


    @Test
    @DisplayName("규칙 이름 없이 문장으로 남은 실패는 몇 번째 차례인지를 규칙 이름으로 삼지 않고, 비서의 답이 다른 것으로 센다")
    void sentenceFailureHasNoRule() {
        EvalOverview overview = overview(run(1, 1, failed("a", "RULES", null, "1번째 차례: 질문 카드가 없다")));

        assertThat(overview.causes()).containsExactly(new EvalCauseRow(EvalCause.ANSWER, "RULES", null, 1, 1, null, null, 1));
    }


    @Test
    @DisplayName("도는 중에 서버가 다시 떠 끊긴 문항은 걸린 시간을 재지 못했으므로 평균 시간에서 뺀다")
    void averageSkipsInterrupted() {
        EvalOverview overview = overview(run(1, 1, null, MODEL_A, passed("a", null), interrupted("b")));

        assertThat(overview.models().getFirst().averageElapsedMs()).isEqualTo(1000L);
    }


    @Test
    @DisplayName("정한 모델마다 실제로 답한 모델과 다른 모델이 답한 수를 세고, 평균 시간에서 보내지 못한 문항은 뺀다")
    void groupsModels() {
        ItemResult notRun = new ItemResult("demo", "c", EvalItemStatus.FAILED, "NOT_RUN", List.of(), 0, null, null, null, List.of(), false);
        EvalOverview overview = overview(
            run(1, 2, null, MODEL_A, passed("a", cost(1L, "USD", served(MODEL_A))),
                failed("b", "MODEL_MISMATCH", cost(1L, "USD", served(MODEL_A), served(MODEL_B))), notRun),
            run(2, 1, passed("a", cost(1L, "USD", served(MODEL_B)))));

        assertThat(overview.models()).hasSize(2);
        assertThat(overview.models().getFirst()).satisfies(pinned -> {
            assertThat(pinned.model()).isEqualTo(MODEL_A);
            assertThat(pinned.tier()).isNull();
            assertThat(pinned.served()).containsExactly(served(MODEL_A), served(MODEL_B));
            assertThat(pinned.ran()).isEqualTo(3);
            assertThat(pinned.passed()).isEqualTo(1);
            assertThat(pinned.averageElapsedMs()).isEqualTo(1000L);
            assertThat(pinned.mismatched()).isEqualTo(1);
        });
        assertThat(overview.models().getLast()).satisfies(tiered -> {
            assertThat(tiered.tier()).isEqualTo("MEDIUM");
            assertThat(tiered.model()).isNull();
            assertThat(tiered.mismatched()).as("단계로 돈 평가는 정한 모델이 없다").isZero();
        });
    }


    @Test
    @DisplayName("묶음마다 제목과 합계를 주고, 도는 중인 평가는 지금 문항과 차례, 끝낸 문항 수를 준다")
    void showsBundlesAndRunning() {
        when(bundles.titles()).thenReturn(Map.of("demo", "보기 묶음"));
        QualityRun running = run(9, 0, passed("a", null), skipped("b"),
            atTurn(item("c", EvalItemStatus.RUNNING, null, List.of(), null), 2, EvalTurnState.RUNNING));
        when(rows.findRunning(ADMIN.groupId(), QualityRunKind.EVAL))
            .thenReturn(Optional.of(running));

        EvalOverview overview = overview(running);

        assertThat(overview.bundles()).singleElement().satisfies(bundle -> {
            assertThat(bundle.bundleTitle()).isEqualTo("보기 묶음");
            assertThat(bundle.ran()).isEqualTo(1);
            assertThat(bundle.passed()).isEqualTo(1);
        });
        assertThat(overview.running())
            .isEqualTo(new RunningEval(running.publicId(), running.startedAt(), 3, 2, "demo", "보기 묶음", "c", NOW, 2));
    }


    @Test
    @DisplayName("로컬 결과는 함께 보기를 고를 때만 합계에 들고, 고르더라도 계속 막힘의 횟수에는 들지 않는다")
    void countsLocalOnlyWhenAsked() {
        QualityRun[] runs = {
            run(1, 3, failed("a", "RULES", null, "RULE")),
            local(run(2, 2, failed("a", "RULES", null, "RULE"), failed("b", "RULES", null, "RULE"), failed("b", "RULES", null, "RULE")))};

        EvalOverview operations = overview(EvalOverviewSource.OPERATIONS, runs);
        EvalOverview all = overview(EvalOverviewSource.ALL, runs);

        assertThat(operations.current().items()).isEqualTo(1);
        assertThat(operations.current().runs()).isEqualTo(1);
        assertThat(all.current().items()).isEqualTo(4);
        assertThat(all.current().runs()).isEqualTo(2);
        assertThat(operations.stuck()).isEmpty();
        assertThat(all.stuck()).isEmpty();
    }


    @Test
    @DisplayName("로컬 결과를 함께 세도 모델의 평균 시간은 운영 결과만으로 내고, 운영 결과가 없는 모델은 평균이 없다")
    void averageSkipsLocal() {
        ItemResult slow = new ItemResult("demo", "a", EvalItemStatus.PASSED, null, List.of(), 9000, NOW, null, null, List.of(), false);
        EvalOverview all = overview(EvalOverviewSource.ALL,
            run(1, 3, null, MODEL_A, passed("a", null)),
            local(run(2, 2, null, MODEL_A, slow)),
            local(run(3, 1, null, MODEL_B, passed("a", null))));

        assertThat(all.models()).extracting(EvalModelUsage::model).containsExactly(MODEL_A, MODEL_B);
        assertThat(all.models().getFirst().ran()).as("수에는 로컬도 든다").isEqualTo(2);
        assertThat(all.models().getFirst().averageElapsedMs()).isEqualTo(1000L);
        assertThat(all.models().getLast().averageElapsedMs()).isNull();
    }


    @ParameterizedTest
    @ValueSource(ints = {0, 91})
    @DisplayName("날 수가 1 부터 90 밖이면 거절한다")
    void rejectsDaysOutsideRange(int days) {
        assertThatThrownBy(() -> service.overview(ADMIN, days, EvalOverviewSource.OPERATIONS)).isInstanceOf(ApiException.class);
    }


    /** 오래된 평가부터 준다. 저장소는 앞 기간의 시작부터 읽는다. */
    private EvalOverview overview(QualityRun... runs) {
        return overview(EvalOverviewSource.OPERATIONS, runs);
    }


    private EvalOverview overview(EvalOverviewSource source, QualityRun... runs) {
        when(rows.findStartedSince(ADMIN.groupId(), QualityRunKind.EVAL,
            NOW.minus(Duration.ofDays(28)))).thenReturn(List.of(runs));
        when(rows.findOperationsStartedSince(ADMIN.groupId(), QualityRunKind.EVAL,
            NOW.minus(Duration.ofDays(28)))).thenReturn(Stream.of(runs).filter(run -> run.source() == EvalRunSource.OPERATIONS).toList());
        return service.overview(ADMIN, 14, source);
    }


    private static ItemResult[] append(ItemResult[] items, ItemResult... more) {
        List<ItemResult> all = new ArrayList<>(List.of(items));
        all.addAll(List.of(more));
        return all.toArray(ItemResult[]::new);
    }
}
