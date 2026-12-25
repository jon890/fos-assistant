package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 먼저 살펴보기 turn 이 계기마다 작업 폴더 단락을 받는지 고정한다(docs/features/agent/file-space-read/design.md 의 「"작업 폴더" 단락」). */
class ProactiveCheckRunWorkFolderTest {

    /**
     * 계기마다 작업 폴더 단락을 받는지다. 하루 정리, 프로필 처음 나누기, 비서 제안은 파일 쓰기와 셸 계열 도구를 받지 않아 단락을 받지 않는다. 새 계기를 더하면
     * 여기에 값을 정해 넣어야 아래 테스트가 통과한다.
     */
    private static final Map<CheckTrigger, Boolean> EXPECTED = Map.of(
        CheckTrigger.MANUAL, true,
        CheckTrigger.SCHEDULED, true,
        CheckTrigger.EVENT, true,
        CheckTrigger.BRIEFING, true,
        CheckTrigger.KNOWLEDGE_SEED, true,
        CheckTrigger.MEMORY_ORGANIZE, false,
        CheckTrigger.PROFILE_SEED, false,
        CheckTrigger.TASK_SUGGEST, false,
        CheckTrigger.WATCH, false);


    @Test
    @DisplayName("모든 살펴보기 계기에 작업 폴더 단락을 받는지 정해 둔 값이 있다. 새 계기를 더하고 값을 정하지 않으면 실패한다")
    void everyTriggerHasDecision() {
        assertThat(EXPECTED.keySet()).isEqualTo(EnumSet.allOf(CheckTrigger.class));
    }


    @ParameterizedTest
    @EnumSource(CheckTrigger.class)
    @DisplayName("살펴보기 turn 은 계기마다 정해 둔 대로 작업 폴더 단락을 받는다. 수동과 매일 깨우기, 사건, 아침 브리핑, 지식 처음 채우기는 받고 하루 정리와 프로필 처음 나누기, 비서 제안, 지켜보기는 받지 않는다")
    void readsWorkFolderPerTrigger(CheckTrigger trigger) {
        ProactiveCheck check = ProactiveCheck.started(1L, 2L, 3L, trigger, true, Instant.parse("2026-12-10T00:00:00Z"));
        ProactiveCheckRun run = new ProactiveCheckRun(null, 2L, check, false, false, null, List.of(), BriefingContext.EMPTY, SuggestContext.EMPTY, null, null);

        assertThat(run.readsWorkFolder()).as(trigger.name()).isEqualTo(EXPECTED.get(trigger));
        assertThat(trigger.readsWorkFolder()).as(trigger.name()).isEqualTo(EXPECTED.get(trigger));
    }
}
