package com.bifos.assistant.orchestration.subtask.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.orchestration.subtask.domain.WorkPlan.Question;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan.Step;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 계획 JSON 의 상한과 기한 계산을 고정한다(docs/features/agent/plan-preview/design.md 의 「계획 저장」, 「기한」). */
class WorkPlanTest {

    private static final Instant PLANNED = Instant.parse("2026-12-07T00:00:00Z");


    @Test
    @DisplayName("질문 셋, 칩 여섯, 단계마다 설명이 있는 계획은 고칠 곳이 없다")
    void acceptsPlanWithinLimits() {
        List<Question> questions = IntStream.range(0, 3)
            .mapToObj(index -> new Question("q" + index, "질문" + index, List.of("1", "2", "3", "4", "5", "상관없음")))
            .toList();
        WorkPlan plan = WorkPlan.of(questions, List.of("가족 넷"), List.of(new Step("숙소를 찾아 비교한다"), new Step("예약 직전까지 한다")));

        assertThat(plan.problems(2)).isEmpty();
    }


    @Test
    @DisplayName("질문 넷, 칩 일곱, 41자 칩, 같은 key, 빈 설명, 단계 수와 다른 설명 수는 칸 이름으로 거절 까닭이 된다")
    void reportsEachBrokenField() {
        Question tooManyChips = new Question("budget", "예산", List.of("1", "2", "3", "4", "5", "6", "7"));
        Question longChip = new Question("room", "방", List.of("가".repeat(WorkPlan.MAX_CHIP + 1)));
        Question sameKey = new Question("room", "방 다시", List.of("한 방"));
        Question fourth = new Question("date", "날짜", List.of("토요일"));

        List<String> problems = WorkPlan.of(List.of(tooManyChips, longChip, sameKey, fourth), List.of(), List.of(new Step(" ")))
            .problems(2);

        assertThat(problems).anyMatch(text -> text.startsWith("questions: 0~3"))
            .anyMatch(text -> text.startsWith("questions.chips: 1~6"))
            .anyMatch(text -> text.startsWith("questions.chips: 칩마다"))
            .anyMatch(text -> text.startsWith("questions.key"))
            .anyMatch(text -> text.equals("steps.summary: 단계마다 하나"))
            .anyMatch(text -> text.startsWith("steps.summary: 비지 않고"));
    }


    @Test
    @DisplayName("기한은 마지막으로 만들거나 고친 때부터 24시간이고 그 순간부터 지난 것으로 본다")
    void expiresTwentyFourHoursAfterPlanned() {
        assertThat(WorkPlan.expiresAt(PLANNED)).isEqualTo(PLANNED.plus(Duration.ofHours(24)));
        assertThat(WorkPlan.expired(PLANNED, PLANNED.plus(Duration.ofHours(24)).minusNanos(1000))).isFalse();
        assertThat(WorkPlan.expired(PLANNED, PLANNED.plus(Duration.ofHours(24)))).isTrue();
    }
}
