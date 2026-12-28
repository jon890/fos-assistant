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
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.application.dto.EvalView;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.CardAction;
import com.bifos.assistant.quality.domain.type.EvalCause;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.overview.application.dto.EvalComparison;
import com.bifos.assistant.quality.overview.application.dto.EvalComparisonItem;
import com.bifos.assistant.quality.overview.application.dto.EvalExpectEntry;
import com.bifos.assistant.quality.overview.application.dto.EvalPreviousResult;
import com.bifos.assistant.quality.overview.application.dto.EvalQuestionDetail;
import com.bifos.assistant.quality.overview.application.dto.EvalQuestionResult;
import com.bifos.assistant.quality.overview.application.dto.EvalQuestionRow;
import com.bifos.assistant.quality.overview.application.dto.EvalTurnView;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EvalQuestionHistoryTest {

    private final EvalRunStore rows = mock(EvalRunStore.class);
    private final EvalBundles bundles = mock(EvalBundles.class);
    private final EvalQuestionHistory history = new EvalQuestionHistory(rows, bundles, Clock.fixed(NOW, ZoneOffset.UTC));


    @Test
    @DisplayName("같은 문항을 같은 모델로 돌린 가장 가까운 앞 결과를 고르고, 다른 모델의 결과는 고르지 않는다")
    void comparesSameModelOnly() {
        QualityRun run = run(9, 1, null, MODEL_A, passed("q", null), passed("new", null));
        earlier(run,
            run(8, 2, null, MODEL_B, passed("q", cost(1L, "USD"))),
            run(7, 3, "MEDIUM", null, passed("q", cost(2L, "USD"))),
            run(6, 4, null, MODEL_A, failed("q", "RULES", cost(3L, "USD"))),
            run(5, 5, null, MODEL_A, passed("q", cost(4L, "USD"))));

        EvalComparison compared = history.comparison(ADMIN, run.publicId());

        assertThat(compared.items()).containsExactly(
            new EvalComparisonItem("demo", "q", new EvalPreviousResult(run(6, 4).publicId(), EvalItemStatus.FAILED, 1000, 100L, 10L, 3L, "USD")),
            new EvalComparisonItem("demo", "new", null));
    }


    @Test
    @DisplayName("단계로 돈 평가는 같은 단계끼리 견주고, 건너뛰었거나 보내지 못했거나 도는 중이거나 끊긴 결과는 지나친다")
    void comparesSameTierAndSkipsUnsent() {
        QualityRun run = run(9, 1, passed("q", null));
        ItemResult notRun = new ItemResult("demo", "q", EvalItemStatus.FAILED, "NOT_RUN", List.of(), 0, null, null, null, List.of(), false);
        earlier(run,
            run(8, 2, skipped("q")),
            run(7, 3, notRun),
            run(3, 3, interrupted("q")),
            run(6, 4, item("q", EvalItemStatus.RUNNING, null, List.of(), null)),
            run(5, 5, "HIGH", null, passed("q", null)),
            run(4, 6, passed("q", null)));

        EvalPreviousResult previous = history.comparison(ADMIN, run.publicId()).items().getFirst().previous();

        assertThat(previous.runPublicId()).isEqualTo(run(4, 6).publicId());
        assertThat(previous.costMicros()).as("기록이 없는 비용은 0 이 아니라 null 이다").isNull();
    }


    @Test
    @DisplayName("가까운 평가 한 쪽에 앞 결과가 없으면 더 앞 쪽까지 찾는다")
    void looksBeyondFirstPage() {
        QualityRun run = run(100, 1, passed("q", null));
        List<QualityRun> page = new ArrayList<>(LongStream.range(0, EvalQuestionHistory.PAGE_SIZE).mapToObj(index -> run(99 - index, 2)).toList());
        earlier(run, page.toArray(QualityRun[]::new));
        earlier(page.getLast(), run(3, 3, passed("q", null)));

        assertThat(history.comparison(ADMIN, run.publicId()).items().getFirst().previous().runPublicId()).isEqualTo(run(3, 3).publicId());
    }


    @Test
    @DisplayName("앞 평가가 같은 문항을 여러 번 돌렸으면 마지막 회차와 견준다")
    void comparesLastAttempt() {
        QualityRun run = local(run(9, 1, passed("q", null)));
        earlier(run, local(run(8, 2, passed("q", cost(1L, "USD")), passed("other", null), failed("q", "RULES", cost(2L, "USD")))),
            local(run(7, 3, passed("q", cost(3L, "USD")))));

        EvalPreviousResult previous = history.comparison(ADMIN, run.publicId()).items().getFirst().previous();

        assertThat(previous.runPublicId()).isEqualTo(run(8, 2).publicId());
        assertThat(previous.status()).isEqualTo(EvalItemStatus.FAILED);
        assertThat(previous.costMicros()).isEqualTo(2L);
    }


    @Test
    @DisplayName("한 평가가 같은 문항을 여러 번 돌린 결과는 회차로 가르고 마지막 회차부터 준다. 평가 하나의 응답도 같은 회차를 준다")
    void tellsAttemptsApart() {
        bundle();
        QualityRun repeated = local(run(1, 3, passed("a", null), passed("b", null), failed("a", "RULES", null, "RULE")));
        within(90, repeated);

        assertThat(history.question(ADMIN, "demo", "a", 90).results()).extracting(EvalQuestionResult::attempt, EvalQuestionResult::status)
            .containsExactly(tuple(2, EvalItemStatus.FAILED), tuple(1, EvalItemStatus.PASSED));
        assertThat(EvalView.of(repeated).items()).extracting(EvalView.ItemView::question, EvalView.ItemView::attempt)
            .containsExactly(tuple("a", 1), tuple("b", 1), tuple("a", 2));
    }


    @Test
    @DisplayName("다른 그룹의 평가는 없는 평가와 같다")
    void hidesOtherGroup() {
        QualityRun run = run(9, 1, passed("q", null));
        when(rows.findByPublicId(run.publicId())).thenReturn(Optional.of(run));
        CurrentUser other = new CurrentUser(3L, "other@example.com", "다른 관리자", 11L, UserRole.ADMIN);

        assertThatThrownBy(() -> history.comparison(other, run.publicId()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.QUALITY_EVAL_NOT_FOUND));
    }


    @Test
    @DisplayName("묶음의 문항을 파일 순서로 주고 마지막 결과가 없으면 null 이다. 모르는 묶음은 거절한다")
    void listsQuestionsWithLastResult() {
        bundle();
        within(90, run(1, 5, passed("b", null)), run(2, 3, failed("b", "RULES", null, "NO_ASK:-")));

        List<EvalQuestionRow> listed = history.questions(ADMIN, "demo");

        assertThat(listed).extracting(EvalQuestionRow::question).containsExactly("a", "b");
        assertThat(listed.getFirst().lastResult()).isNull();
        assertThat(listed.getLast().lastResult().cause()).isEqualTo(EvalCause.ANSWER);
        assertThat(listed.getLast().lastResult().rule()).isEqualTo("NO_ASK");
        assertThatThrownBy(() -> history.questions(ADMIN, "missing"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.QUALITY_EVAL_BUNDLE_UNKNOWN));
    }


    @Test
    @DisplayName("문항 하나는 차례와 기대, 상한을 주고 결과를 최근 것부터 정한 모델, 답한 모델과 함께 준다")
    void readsQuestion() {
        bundle();
        within(30,
            run(1, 5, passed("a", null), passed("b", null)),
            run(2, 3, null, MODEL_A, atTurn(failed("a", "MODEL_MISMATCH", cost(1L, "USD", served(MODEL_B))), 2, EvalTurnState.STOPPED)));

        EvalQuestionDetail detail = history.question(ADMIN, "demo", "a", 30);

        assertThat(detail.bundleTitle()).isEqualTo("보기 묶음");
        assertThat(detail.text().timeoutMinutes()).isEqualTo(10);
        assertThat(detail.text().turns()).containsExactly(new EvalTurnView("할 일을 적어 줘", null, false, "approve", List.of()));
        assertThat(detail.text().expect()).containsExactly(
            new EvalExpectEntry("tools", "[\"save\",\"read\"]"), new EvalExpectEntry("asks", "true"), new EvalExpectEntry("meaning", "적었다고 답한다"));
        assertThat(detail.results()).hasSize(2);
        EvalQuestionResult last = detail.results().getFirst();
        assertThat(last.model()).isEqualTo(MODEL_A);
        assertThat(last.served()).containsExactly(served(MODEL_B));
        assertThat(last.mismatched()).isTrue();
        assertThat(last.cause()).isEqualTo(EvalCause.ENVIRONMENT);
        assertThat(last.stoppedTurn()).isEqualTo(2);
        assertThat(detail.results().getLast().cause()).isNull();
        assertThat(detail.results().getLast().stoppedTurn()).isNull();
    }


    @Test
    @DisplayName("돌지 않는 옛 문항은 글 없이 결과를 주고, 결과도 없으면 찾지 못한 것이다")
    void keepsRemovedQuestion() {
        within(90, run(1, 5, passed("old", null)));

        EvalQuestionDetail detail = history.question(ADMIN, "demo", "old", 90);

        assertThat(detail.text()).isNull();
        assertThat(detail.bundleTitle()).isEqualTo("demo");
        assertThat(detail.results()).hasSize(1);
        when(bundles.titles()).thenReturn(Map.of("demo", "쉬는 묶음"));
        assertThat(history.question(ADMIN, "demo", "old", 90).bundleTitle()).as("쉬는 묶음도 제목은 있다").isEqualTo("쉬는 묶음");
        assertThatThrownBy(() -> history.question(ADMIN, "demo", "missing", 90))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.QUALITY_EVAL_NOT_FOUND));
    }


    @Test
    @DisplayName("문항 목록의 마지막 결과는 운영 것만 보고, 문항 하나의 결과에는 로컬 것도 온 곳과 함께 보인다")
    void marksLocalResults() {
        bundle();
        QualityRun operations = run(1, 3, passed("a", null));
        within(90, operations, local(run(2, 2, failed("a", "RULES", null, "RULE").withDefinitionVersion(3))));

        assertThat(history.questions(ADMIN, "demo").getFirst().lastResult().runPublicId()).isEqualTo(operations.publicId());
        assertThat(history.question(ADMIN, "demo", "a", 90).results()).extracting(EvalQuestionResult::source)
            .containsExactly(EvalRunSource.LOCAL, EvalRunSource.OPERATIONS);
        assertThat(history.question(ADMIN, "demo", "a", 90).results()).extracting(EvalQuestionResult::definitionVersion).containsExactly(3, null);
    }


    /** 문항 a 와 b 가 있는 묶음이다. */
    private void bundle() {
        EvalExpect expect = EvalExpect.NONE.with(ExpectKeys.TOOLS, List.of("save", "read")).with(ExpectKeys.ASKS, true)
            .with(ExpectKeys.MEANING, "적었다고 답한다");
        EvalQuestion first = new EvalQuestion("a", "tag", List.of(new EvalTurn("할 일을 적어 줘", null, CardAction.APPROVE)), expect, false);
        EvalQuestion second = new EvalQuestion("b", "tag", List.of(new EvalTurn("할 일을 읽어 줘", null, null)), null, false);
        when(bundles.titles()).thenReturn(Map.of("demo", "보기 묶음"));
        when(bundles.find("demo")).thenReturn(Optional.of(new EvalBundle("demo", "보기 묶음", null, null, List.of(first, second))));
    }


    /** 이 평가보다 앞선 평가다. 최근 것부터다. */
    private void earlier(QualityRun run, QualityRun... found) {
        when(rows.findByPublicId(run.publicId())).thenReturn(Optional.of(run));
        when(rows.findStartedEarlier(run, EvalQuestionHistory.PAGE_SIZE)).thenReturn(List.of(found));
    }


    /** 기간 안의 평가다. 오래된 것부터다. */
    private void within(int days, QualityRun... found) {
        when(rows.findStartedSince(ADMIN.groupId(), QualityRunKind.EVAL,
            NOW.minus(Duration.ofDays(days)))).thenReturn(List.of(found));
        when(rows.findOperationsStartedSince(ADMIN.groupId(), QualityRunKind.EVAL,
            NOW.minus(Duration.ofDays(days)))).thenReturn(Stream.of(found).filter(run -> run.source() == EvalRunSource.OPERATIONS).toList());
    }
}
