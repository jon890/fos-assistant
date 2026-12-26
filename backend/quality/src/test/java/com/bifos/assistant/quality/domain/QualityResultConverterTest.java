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

class QualityResultConverterTest {

    private final QualityResultConverter converter = new QualityResultConverter();


    @Test
    @DisplayName("종류마다 다른 모양과 모르는 칸을 읽어 다시 써도 저장된 글 그대로다")
    void keepsStoredText() {
        for (String stored : List.of("[]", "{\"bundles\":[],\"items\":[],\"cleaned\":false,\"later\":1}", "{\"scenarioId\":\"demo\",\"steps\":[]}")) {
            assertThat(converter.convertToDatabaseColumn(converter.convertToEntityAttribute(stored))).isEqualTo(stored);
        }
    }


    @Test
    @DisplayName("결과를 적기 전이면 NULL 로 오가고 기능 결과와 평가 결과는 빈 결과다")
    void readsNullAsEmpty() {
        QualityResult none = converter.convertToEntityAttribute(null);

        assertThat(none.features()).isEmpty();
        assertThat(none.eval().items()).isEmpty();
        assertThat(converter.convertToDatabaseColumn(none)).isNull();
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

        EvalResult eval = converter.convertToEntityAttribute(old).eval();

        assertThat(eval.model()).isNull();
        assertThat(eval.items()).hasSize(2);
        assertThat(eval.items().getFirst().usage()).isNull();
        assertThat(eval.items().getFirst().tag()).isNull();
        assertThat(eval.items().getLast().usage().costMicros()).isNull();
        assertThat(eval.items().getLast().usage().served()).isEmpty();
    }


    @Test
    @DisplayName("깨진 글은 줄을 읽을 때가 아니라 결과를 꺼낼 때 실패한다")
    void failsOnlyWhenResultIsRead() {
        QualityResult broken = converter.convertToEntityAttribute("{");

        assertThatThrownBy(broken::features).isInstanceOf(IllegalStateException.class).hasMessage("cannot read quality results");
        assertThatThrownBy(broken::eval).isInstanceOf(IllegalStateException.class).hasMessage("cannot read eval result");
        assertThatThrownBy(broken::scenario).isInstanceOf(IllegalStateException.class).hasMessage("cannot read scenario result");
    }


    @Test
    @DisplayName("차례와 모델마다의 합이 생기기 전에 저장한 문항은 빈 목록으로 읽고, 새 값은 적은 그대로 읽는다")
    void readsItemsWithoutTurnsAsEmpty() {
        ItemResult old = converter.convertToEntityAttribute("""
            {"bundles":[],"items":[{"bundle":"demo","question":"q","status":"FAILED","reasonCode":"RULES","failures":["MISSING_TOOL:task_create"],
            "elapsedMs":1200,"startedAt":"2026-12-01T00:00:00Z","conversationId":3,"executionIds":[1],"keep":false}],"cleaned":true}""").eval().items().getFirst();

        assertThat(old.turns()).isEmpty();
        assertThat(old.usageByModel()).isEmpty();
        assertThat(old.failures()).containsExactly("MISSING_TOOL:task_create");

        ItemResult written = old.withTurns(List.of(new TurnTrace(1, Instant.parse("2026-12-01T00:00:00Z"), 900L, EvalTurnState.STOPPED, EvalTurnStep.JUDGE)))
            .withUsageByModel(List.of(new ModelUsage("openrouter", "vendor/model", 1, 10, 2, null, true)));
        EvalResult result = EvalResult.started(null, List.of("demo")).withItem(written);

        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(QualityResult.of(result))).eval()).isEqualTo(result);
    }


    @Test
    @DisplayName("같은 평가 결과를 다시 적으면 저장된 값과 같다")
    void equalsStoredValue() {
        EvalResult eval = EvalResult.started("HIGH", List.of("demo"));
        QualityResult stored = converter.convertToEntityAttribute(converter.convertToDatabaseColumn(QualityResult.of(eval)));

        assertThat(QualityResult.of(stored.eval())).isEqualTo(stored);
    }
}
