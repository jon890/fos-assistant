package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalCleanupOutcome;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.screenaction.application.EvalMadeCleaner;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

class EvalRunsCleanupTest {

    private static final Long RUN_ID = 1L;
    private static final Instant FINISHED_AT = Instant.parse("2026-12-11T06:00:00Z");

    private final EvalRunStore repository = mock(EvalRunStore.class);
    private final QualityRunSlot slot = mock(QualityRunSlot.class);
    private final EvalRuns runs = new EvalRuns(repository, mock(AppUserRepository.class), slot, Clock.fixed(FINISHED_AT, ZoneOffset.UTC),
        mock(QualityModelCalls.class), mock(ConversationWriter.class), mock(EvalResponseTimes.class), mock(TransactionTemplate.class));
    private final QualityRun run = QualityRun.startEval(1L, QualityRunTrigger.ADMIN, 1,
        EvalResult.started(null, List.of("workspace")), FINISHED_AT.minusSeconds(60));


    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(run, "id", RUN_ID);
        run.occupySlot();
        when(slot.underLock(any())).thenAnswer(call -> call.<Supplier<?>>getArgument(0).get());
        when(repository.findById(RUN_ID)).thenReturn(Optional.of(run));
        when(repository.findEnded(QualityRunKind.EVAL)).thenReturn(List.of(run));
    }


    @Test
    @DisplayName("다시 보낼 수 없는 파일 삭제만 남으면 정리 미완료를 기록하고 실행 슬롯을 놓는다")
    void releasesSlotWhenOnlyRejectionRemains() {
        runs.finish(RUN_ID, List.of(), false, EvalCleanupOutcome.REJECTED);

        assertAbandoned();
    }


    @Test
    @DisplayName("다시 시도할 정리가 남아 있으면 실행 슬롯을 유지하고 다음 정리에서 요청 형식 오류만 남을 때 놓는다")
    void releasesSlotAfterRetryableCleanupFinishes() {
        MadeThing file = new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval-import-check.md");
        MadeThing rejected = new MadeThing(EvalMadeCleaner.REJECTED_WORKSPACE_PATH, file.id());
        ItemResult item = new ItemResult("workspace", "import", EvalItemStatus.PASSED, null, List.of(), 0, null, 1L, null, List.of(), false);
        run.recordEval(run.evalResult().withItem(item.withMade(file)));
        runs.finish(RUN_ID, List.of(), false, EvalCleanupOutcome.RETRY);
        runs.recordCleanupRejection(RUN_ID, "workspace", "import", rejected);

        assertThat(run.holdsSlot()).isTrue();
        assertThat(runs.uncleaned()).containsExactly(RUN_ID);
        assertThat(runs.madeOf(RUN_ID, "workspace", "import")).containsExactly(file, rejected);

        runs.settleCleanup(RUN_ID, EvalCleanupOutcome.REJECTED);

        assertAbandoned();
    }


    private void assertAbandoned() {
        assertThat(run.cleaned()).isFalse();
        assertThat(run.evalResult().isolatedAt()).isEqualTo(FINISHED_AT);
        assertThat(run.holdsSlot()).isFalse();
        assertThat(runs.uncleaned()).isEmpty();
    }
}
