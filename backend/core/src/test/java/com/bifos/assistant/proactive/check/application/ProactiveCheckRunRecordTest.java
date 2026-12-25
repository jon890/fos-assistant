package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

class ProactiveCheckRunRecordTest {

    private static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");


    @Test
    @DisplayName("살펴보기를 마치면 끝난 상태를 먼저 저장하고 보고를 적는다. 도는 줄에 보고가 있으면 읽음 표시가 끝난 상태를 덮을 수 있다")
    void savesFinishedStateBeforeReport() {
        ProactiveCheckRepository checks = mock(ProactiveCheckRepository.class);
        CheckReports reports = mock(CheckReports.class);
        ProactiveCheckRun.Deps deps = mock(ProactiveCheckRun.Deps.class);
        when(deps.checks()).thenReturn(checks);
        when(deps.reports()).thenReturn(reports);
        when(deps.clock()).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        when(checks.save(any())).thenAnswer(call -> {
            ProactiveCheck saved = call.getArgument(0);
            assertThat(saved.finishedAt()).as("저장할 때 이미 끝난 상태다").isEqualTo(NOW);
            return saved;
        });
        ProactiveCheck check = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.MANUAL, true, NOW.minusSeconds(60));
        CheckReport report = new CheckReport(List.of("소식"), List.of(), List.of(), List.of(), List.of());
        ProactiveCheckRun run = new ProactiveCheckRun(null, 2L, check, false, false, null, List.of(), BriefingContext.EMPTY, SuggestContext.EMPTY, null, deps);
        Object results = ReflectionTestUtils.getField(run, "results");
        ReflectionTestUtils.setField(results, "outcome", CheckOutcome.FINDINGS);
        ReflectionTestUtils.setField(results, "pendingReport", report);

        run.record(0);

        InOrder order = inOrder(checks, reports);
        order.verify(checks).save(check);
        order.verify(reports).record(check, report);
    }
}
