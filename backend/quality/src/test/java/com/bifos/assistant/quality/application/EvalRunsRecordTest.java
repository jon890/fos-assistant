package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.domain.type.EvalTurnStep;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionTemplate;

/** 평가 줄에 문항 결과와 차례를 적는 것을 본다. */
@ExtendWith(OutputCaptureExtension.class)
class EvalRunsRecordTest {

    private static final Long RUN_ID = 1L;
    private static final Instant NOW = Instant.parse("2026-12-11T06:00:00Z");
    private static final String WARNING = "어긴 규칙의 이름 없이 규칙 미달을 적는다";

    private final EvalRunStore repository = mock(EvalRunStore.class);
    private final QualityRunSlot slot = mock(QualityRunSlot.class);
    private final EvalResponseTimes responseTimes = mock(EvalResponseTimes.class);
    private final EvalRuns runs = new EvalRuns(repository, mock(AppUserRepository.class), slot, Clock.fixed(NOW, ZoneOffset.UTC),
        mock(QualityModelCalls.class), mock(ConversationWriter.class), responseTimes,
        mock(TransactionTemplate.class), mock(EvaluationSessions.class));
    private final QualityRun run = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1, EvalResult.started(null, List.of("b")), NOW);


    @BeforeEach
    void setUp() {
        when(slot.underLock(any())).thenAnswer(call -> call.<Supplier<?>>getArgument(0).get());
        when(repository.findById(RUN_ID)).thenReturn(Optional.of(run));
        when(responseTimes.attach(any())).thenAnswer(call -> call.getArgument(0));
    }


    @ParameterizedTest
    @CsvSource(delimiter = ';', nullValues = "-", value = {
        "RULES;MISSING_TOOL:task_create;false",
        "RULES;MISSING_SOURCE;false",
        "RULES;1번째 차례: 권장 선택지가 기대와 달라요;true",
        "RULES;-;true",
        "ACTION_FAILED;1번째 차례 뒤 동작 approval-close: 닫을 승인이 없어요;false",
        "TIMED_OUT;-;false"})
    @DisplayName("어긴 규칙의 이름 없이 규칙 미달을 적으려 하면 경고를 남기고, 실패 문구는 로그에 적지 않은 채 결과는 저장한다")
    void warnsAboutNamelessRuleFailure(String reason, String failure, boolean warned, CapturedOutput output) {
        List<String> failures = failure == null ? List.of() : List.of(failure);

        runs.record(RUN_ID, item(EvalItemStatus.FAILED, reason, failures));

        assertThat(output.getAll().contains(WARNING)).isEqualTo(warned);
        assertThat(output.getAll()).doesNotContain("권장 선택지가");
        assertThat(line().failures()).isEqualTo(failures);
    }


    @Test
    @DisplayName("차례를 적은 뒤 문항이 새 대화를 열어 줄을 다시 적어도 지난 차례가 남는다")
    void keepsTurnsWhenQuestionOpensAnotherConversation() {
        List<TurnTrace> turns = List.of(new TurnTrace(1, NOW, 100L, EvalTurnState.DONE, EvalTurnStep.ANSWER),
            new TurnTrace(2, NOW, null, EvalTurnState.RUNNING, EvalTurnStep.PREPARE));
        runs.record(RUN_ID, item(EvalItemStatus.RUNNING, null, List.of()));
        runs.recordTurns(RUN_ID, "b", "q", turns);

        runs.record(RUN_ID, item(EvalItemStatus.RUNNING, null, List.of()));

        assertThat(line().turns()).isEqualTo(turns);
    }


    @Test
    @DisplayName("시작한 적이 없는 문항의 차례는 적지 않고 거절한다")
    void refusesTurnsOfUnknownQuestion() {
        assertThatThrownBy(() -> runs.recordTurns(RUN_ID, "b", "none", List.of())).isInstanceOf(IllegalStateException.class);
    }


    private ItemResult line() {
        return run.evalResult().items().getFirst();
    }


    private static ItemResult item(EvalItemStatus status, String reason, List<String> failures) {
        return new ItemResult("b", "q", status, reason, failures, 0, NOW, 3L, null, List.of(), false);
    }
}
