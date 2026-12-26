package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.quality.application.dto.OpenedEval;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 평가 한 번의 실행 마감을 본다. 마감이 지난 평가는 다음 시작이 끝내므로 정상으로 도는 평가보다 길어야 한다. */
class EvalServiceDeadlineTest {

    private static final Instant NOW = Instant.parse("2026-12-25T00:00:00Z");


    @Test
    @DisplayName("실행 마감은 문항마다 금액이 확정되기를 기다리는 시간까지 더해, 왕복을 잃은 문항이 이어져도 도는 평가를 끝내지 않는다")
    void deadlineCoversCostWaitOfEveryQuestion() {
        EvaluationUserService evaluationUsers = mock(EvaluationUserService.class);
        EvalBundles bundles = mock(EvalBundles.class);
        EvalRuns runs = mock(EvalRuns.class);
        Duration timeout = Duration.ofMinutes(10);
        Duration cleanup = Duration.ofMinutes(30);
        QualityProperties properties = new QualityProperties(timeout, Duration.ofMillis(10), Duration.ofDays(30), "0 15 5 * * *",
            "classpath:quality/bundles/", null, cleanup);
        EvalService service = new EvalService(evaluationUsers, bundles, runs, mock(EvalRunner.class), mock(EvalCleaner.class), null, null, null, null,
            null, null, LiveProperties.fixed(QualityProperties.class, properties), Clock.fixed(NOW, ZoneOffset.UTC), null, null);
        when(evaluationUsers.find(1L)).thenReturn(Optional.of(AppUser.of("evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER)));
        when(evaluationUsers.primaryAgent(any())).thenReturn(Optional.of(mock(Agent.class)));
        EvalQuestion question = new EvalQuestion("q", "평가", List.of(new EvalTurn("안녕", null, null)), null, false, null, null, null);
        EvalBundle bundle = new EvalBundle("b", "평가", 10, null, List.of(question, question));
        when(bundles.all()).thenReturn(List.of(bundle));
        QualityRun row = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, null, 2, EvalResult.started(null, List.of("b")), NOW);
        when(runs.open(any(), any(), any(), any(), anyInt(), any(), any())).thenReturn(new OpenedEval(row, false));

        service.start(new CurrentUser(7L, "dad@example.com", "dad", 1L, UserRole.ADMIN), List.of(), ModelTier.MEDIUM);

        ArgumentCaptor<Instant> deadline = ArgumentCaptor.forClass(Instant.class);
        verify(runs).open(any(), any(), any(), any(), anyInt(), any(), deadline.capture());
        // 문항마다 상한 10분, 멈춤 2분, 금액 대기 2분이고 정리 30분이 한 번이다
        assertThat(Duration.between(NOW, deadline.getValue())).isEqualTo(Duration.ofMinutes(2 * (10 + 2 + 2) + 30));
    }
}
