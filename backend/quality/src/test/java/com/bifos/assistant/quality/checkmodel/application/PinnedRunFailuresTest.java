package com.bifos.assistant.quality.checkmodel.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.modelchoice.application.dto.PinnedRunFailed;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration.FailureKind;
import com.bifos.assistant.quality.domain.type.CheckReason;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 고정한 실행의 실패 종류를 확인의 까닭으로 바꾸고, 그 기능에 속하지 않은 실행의 실패를 빼는지 본다. */
class PinnedRunFailuresTest {

    private final PinnedRunFailures failures = new PinnedRunFailures();


    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "QUOTA, MODEL_QUOTA_EXHAUSTED", "AUTH, MODEL_CREDENTIAL_REJECTED", "OVERLOAD, MODEL_UNAVAILABLE", "CONNECT_FAILED, MODEL_UNAVAILABLE"})
    @DisplayName("한도와 토큰 거절은 저마다의 까닭이고 나머지는 MODEL_UNAVAILABLE 이다")
    void mapsKinds(FailureKind kind, CheckReason reason) {
        failures.remember(new PinnedRunFailed(9L, kind));

        assertThat(failures.reasonOf(List.of(9L))).contains(reason);
    }


    @Test
    @DisplayName("다른 실행의 실패는 까닭이 아니고, 여러 실행이 실패했으면 나중 실행의 까닭이다")
    void usesOnlyGivenExecutions() {
        failures.remember(new PinnedRunFailed(9L, FailureKind.QUOTA));
        failures.remember(new PinnedRunFailed(8L, FailureKind.AUTH));

        assertThat(failures.reasonOf(List.of(7L))).isEmpty();
        assertThat(failures.reasonOf(List.of(8L, 9L))).contains(CheckReason.MODEL_QUOTA_EXHAUSTED);
    }


    @Test
    @DisplayName("오래된 실패는 버려 기억하는 수가 상한을 넘지 않는다")
    void forgetsOldest() {
        for (long id = 1; id <= PinnedRunFailures.LIMIT + 1; id++) {
            failures.remember(new PinnedRunFailed(id, FailureKind.QUOTA));
        }

        assertThat(failures.reasonOf(List.of(1L))).isEmpty();
        assertThat(failures.reasonOf(List.of(2L))).isPresent();
    }
}
