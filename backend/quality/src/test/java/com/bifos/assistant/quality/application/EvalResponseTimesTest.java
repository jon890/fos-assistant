package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.quality.application.dto.EvalResponseTimeRow;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemTiming;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeBundles;
import com.bifos.assistant.usage.responsetime.application.dto.RunTiming;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 평가 문항에 첫 차례의 응답 시간을 붙이고 같은 묶음의 평가끼리 비교하는 규칙을 본다(응답 시간 추이 스펙 REQ11, DECISION19, DECISION32). */
class EvalResponseTimesTest {

    private static final Instant START = Instant.parse("2026-12-08T07:00:00Z");
    private static final CurrentUser ADMIN = new CurrentUser(2L, "dad@example.com", "아빠", 10L, UserRole.ADMIN);

    private final TurnDriver driver = mock(TurnDriver.class);
    private final ResponseTimeBundles bundles = mock(ResponseTimeBundles.class);
    private final EvalRunStore rows = mock(EvalRunStore.class);
    private final EvalResponseTimes times = new EvalResponseTimes(driver, bundles, rows);


    @Test
    @DisplayName("문항이 처음 쓴 대화의 첫 실행 시간을 붙이고, 문항이 쓴 대화마다 받아 둔 번호를 비운다")
    void attachesFirstTurnOfFirstConversation() {
        ItemResult item = item("b", 31L, List.of(30L));
        when(driver.takeFirstStarted(30L)).thenReturn(501L);
        when(driver.takeFirstStarted(31L)).thenReturn(502L);
        when(bundles.timingOf(501L)).thenReturn(Optional.of(new RunTiming(800L, 2500L, null)));

        ItemResult attached = times.attach(item);

        assertThat(attached.timing()).isEqualTo(new ItemTiming(800L, 2500L, null));
        verify(driver).takeFirstStarted(31L);
        verify(bundles, never()).timingOf(502L);
    }


    @Test
    @DisplayName("실행 전에 거절돼 시작한 실행이 없으면 시간 없이 둔다")
    void rejectedBeforeRunHasNoTiming() {
        ItemResult item = item("b", 31L, List.of());
        when(driver.takeFirstStarted(31L)).thenReturn(null);

        assertThat(times.attach(item).timing()).isNull();
        verify(bundles, never()).timingOf(any());
    }


    @Test
    @DisplayName("같은 묶음의 평가만 최근 것부터 한 줄씩 비교하고, 시간 기록이 없는 평가는 빼며 모델을 고정한 평가는 그 모델을 보인다")
    void comparesSameBundleRuns() {
        QualityRun pinned = run(new EvalResult.PinnedModel("openai", "gpt-x", "high"),
            timed("b", 1000L, 3000L, 9000L), timed("b", 3000L, 5000L, null), timed("other", 1L, 1L, 1L));
        QualityRun tiered = run(null, timed("b", 2000L, 4000L, 6000L));
        QualityRun before = run(null, item("b", 40L, List.of()));
        when(rows.findRecentOperations(eq(10L), eq(QualityRunKind.EVAL), anyInt())).thenReturn(List.of(pinned, tiered, before));

        List<EvalResponseTimeRow> compared = times.compare(ADMIN, "b");

        assertThat(compared).hasSize(2);
        assertThat(compared.get(0).model()).isEqualTo("gpt-x");
        assertThat(compared.get(0).tier()).isNull();
        assertThat(compared.get(0).firstDisplayMedianMs()).isEqualTo(2000L);
        assertThat(compared.get(0).completedMedianMs()).isEqualTo(9000L);
        assertThat(compared.get(0).measuredItems()).isEqualTo(2);
        assertThat(compared.get(1).tier()).isEqualTo("MEDIUM");
        assertThat(compared.get(1).model()).isNull();
    }


    @Test
    @DisplayName("보관 기간이 지나 대화 링크를 비워도 문항의 응답 시간은 남아 비교에 든다")
    void timingSurvivesDroppedLinks() {
        ItemResult kept = timed("b", 1000L, 3000L, 9000L).withoutLinks();

        assertThat(kept.timing()).isEqualTo(new ItemTiming(1000L, 3000L, 9000L));
        assertThat(kept.conversationPublicId()).isNull();
    }


    private static QualityRun run(EvalResult.PinnedModel model, ItemResult... items) {
        EvalResult started = EvalResult.started("MEDIUM", List.of("b"));
        EvalResult result = new EvalResult(started.tier(), started.bundles(), List.of(items), false, null, model);
        return QualityRun.startEval(10L, QualityRunTrigger.ADMIN, items.length, result, START);
    }


    private static ItemResult timed(String bundle, Long display, Long answer, Long completed) {
        return item(bundle, 31L, List.of()).withTiming(new ItemTiming(display, answer, completed));
    }


    private static ItemResult item(String bundle, Long conversationId, List<Long> setup) {
        return new ItemResult(bundle, "q-" + display(conversationId), EvalItemStatus.PASSED, null, List.of(), 1200, START, conversationId, null,
            List.of(), false, setup);
    }


    private static String display(Long id) {
        return String.valueOf(id);
    }
}
