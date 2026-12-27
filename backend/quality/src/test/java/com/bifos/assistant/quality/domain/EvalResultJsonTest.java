package com.bifos.assistant.quality.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.ModelUsage;
import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.domain.type.EvalTurnStep;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결과 JSON 을 읽고 다시 쓴다. 뒤에 더한 칸이 없는 글과 깨진 글도 본다. */
class EvalResultJsonTest {

    @Test
    @DisplayName("결과를 적기 전이면 종류마다 빈 결과로 읽는다")
    void readsNullAsEmpty() {
        assertThat(FeatureResultsConverter.read(null)).isEmpty();
        assertThat(EvalResult.read(null).items()).isEmpty();
    }


    @Test
    @DisplayName("뒤에 더한 칸이 없는 옛 평가 결과도 문항과 쓴 양을 읽고, 없는 칸은 비어 있다")
    void readsOldEvalResult() {
        String old = """
            {"tier":"MEDIUM","bundles":[],"items":[
              {"bundle":"demo","question":"first","status":"FAILED","reasonCode":"RULES","failures":[],"elapsedMs":1200,
               "startedAt":"2026-12-01T00:00:00Z","conversationId":1,"conversationPublicId":null,"executionIds":[2],"keep":false},
              {"bundle":"demo","question":"second","status":"PASSED","reasonCode":null,"failures":[],"elapsedMs":900,
               "startedAt":"2026-12-01T00:01:00Z","executionIds":[],"keep":false,
               "usage":{"executions":1,"toolCalls":0,"inputTokens":10,"outputTokens":5,"costMicros":null,"currency":null}}
            ],"cleaned":true}
            """;

        EvalResult eval = EvalResult.read(old);

        assertThat(eval.model()).isNull();
        assertThat(eval.items()).hasSize(2);
        assertThat(eval.items().getFirst().usage()).isNull();
        assertThat(eval.items().getFirst().tag()).isNull();
        assertThat(eval.items().getLast().usage().costMicros()).isNull();
        assertThat(eval.items().getLast().usage().served()).isEmpty();
    }


    @Test
    @DisplayName("깨진 글은 어느 결과를 읽지 못했는지 알리며 실패한다")
    void failsOnBrokenText() {
        assertThatThrownBy(() -> FeatureResultsConverter.read("{")).isInstanceOf(IllegalStateException.class).hasMessage("cannot read quality results");
        assertThatThrownBy(() -> EvalResult.read("{")).isInstanceOf(IllegalStateException.class).hasMessage("cannot read eval result");
        assertThatThrownBy(() -> ScenarioResult.read("{")).isInstanceOf(IllegalStateException.class).hasMessage("cannot read scenario result");
    }


    @Test
    @DisplayName("차례와 모델마다의 합이 생기기 전에 저장한 문항은 빈 목록으로 읽고, 새 값은 적은 그대로 읽는다")
    void readsItemsWithoutTurnsAsEmpty() {
        ItemResult old = EvalResult.read("""
            {"bundles":[],"items":[{"bundle":"demo","question":"q","status":"FAILED","reasonCode":"RULES","failures":["MISSING_TOOL:task_create"],
            "elapsedMs":1200,"startedAt":"2026-12-01T00:00:00Z","conversationId":3,"executionIds":[1],"keep":false}],"cleaned":true}""").items().getFirst();

        assertThat(old.turns()).isEmpty();
        assertThat(old.usageByModel()).isEmpty();
        assertThat(old.failures()).containsExactly("MISSING_TOOL:task_create");

        ItemResult written = old.withTurns(List.of(new TurnTrace(1, Instant.parse("2026-12-01T00:00:00Z"), 900L, EvalTurnState.STOPPED, EvalTurnStep.JUDGE)))
            .withUsageByModel(List.of(new ModelUsage("openrouter", "vendor/model", 1, 10, 2, null, true)));
        EvalResult result = EvalResult.started(null, List.of("demo")).withItem(written);

        assertThat(EvalResult.read(EvalResult.write(result))).isEqualTo(result);
    }
}
