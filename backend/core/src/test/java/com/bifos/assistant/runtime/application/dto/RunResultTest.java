package com.bifos.assistant.runtime.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.runtime.domain.TokenUsage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RunResultTest {

    @Test
    @DisplayName("이어 보낸 run 과 합치면 답과 run 번호는 나중 run 의 것이고 사용량은 칸마다 더한다")
    void followedByTakesLaterAnswerAndSumsUsage() {
        RunResult merged = result("run-1", "", null, new TokenUsage(10L, null, 5L, 15L))
            .followedBy(result("run-2", "답", null, new TokenUsage(3L, 2L, null, 4L)));

        assertThat(merged.runId()).isEqualTo("run-2");
        assertThat(merged.output()).isEqualTo("답");
        assertThat(merged.usage()).isEqualTo(new TokenUsage(13L, 2L, 5L, 19L));
    }


    @Test
    @DisplayName("넣지 못한 글은 이어 보낸 run 의 것만 남는다")
    void followedByKeepsLaterPendingSteer() {
        assertThat(result("run-1", "", null, null).followedBy(result("run-2", "답", "B", null)).pendingSteer()).isEqualTo("B");
        assertThat(result("run-1", "", null, null).followedBy(result("run-2", "답", null, null)).pendingSteer()).isNull();
    }


    @Test
    @DisplayName("run 번호만 바꾸면 사용량과 답은 그대로다")
    void withRunIdKeepsTheRest() {
        RunResult changed = result("run-1", "", null, new TokenUsage(10L, null, 5L, 15L)).withRunId("run-2");

        assertThat(changed.runId()).isEqualTo("run-2");
        assertThat(changed.usage()).isEqualTo(new TokenUsage(10L, null, 5L, 15L));
    }


    private static RunResult result(String runId, String output, String pendingSteer, TokenUsage usage) {
        return new RunResult(runId, "session", RunOutcome.SUCCEEDED, "completed", output, "model", "provider", null, usage, null,
            pendingSteer, true, false);
    }
}
