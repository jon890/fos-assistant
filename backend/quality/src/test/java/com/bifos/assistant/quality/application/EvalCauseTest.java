package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.type.EvalCause;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 까닭 코드마다의 나눔이다. 실행기가 적는 상수를 그대로 넣어, 상수의 글이 바뀌면 여기서 드러난다. */
class EvalCauseTest {

    static Stream<Arguments> codes() {
        return Stream.of(
            Arguments.of(EvalRunner.RULES, EvalCause.ANSWER),
            Arguments.of(EvalJudge.NO_ANSWER, EvalCause.ANSWER),
            Arguments.of(EvalUsageReader.MODEL_MISMATCH, EvalCause.ENVIRONMENT),
            Arguments.of(EvalRunner.RUN_FAILED, EvalCause.ENVIRONMENT),
            Arguments.of(EvalRunner.JUDGE_FAILED, EvalCause.ENVIRONMENT),
            Arguments.of(EvalRunner.BUSY, EvalCause.ENVIRONMENT),
            Arguments.of(EvalRunner.ENVIRONMENT, EvalCause.ENVIRONMENT),
            Arguments.of(EvalRuns.INTERRUPTED, EvalCause.ENVIRONMENT),
            Arguments.of(EvalRunner.NOT_RUN, EvalCause.ENVIRONMENT),
            Arguments.of(EvalRunner.TIMED_OUT, EvalCause.TIMED_OUT),
            Arguments.of(EvalRunner.ACTION_FAILED, EvalCause.UNKNOWN),
            Arguments.of(EvalRunner.CARD_FAILED, EvalCause.UNKNOWN),
            Arguments.of("LATER_CODE", EvalCause.UNKNOWN),
            Arguments.of(null, EvalCause.UNKNOWN));
    }


    @ParameterizedTest(name = "{0} 은 {1} 이다")
    @DisplayName("까닭 코드마다 정한 나눔이고 모르는 코드와 빈 코드는 UNKNOWN 이다")
    @MethodSource("codes")
    void classifiesCode(String code, EvalCause expected) {
        assertThat(EvalCause.of(code, true)).isEqualTo(expected);
    }


    @Test
    @DisplayName("어긴 규칙의 이름이 남지 않은 규칙 미달은 UNKNOWN 이다")
    void namelessRuleIsUnknown() {
        assertThat(EvalCause.of(EvalRunner.RULES, false)).isEqualTo(EvalCause.UNKNOWN);
    }
}
