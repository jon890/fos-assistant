package com.bifos.assistant.quality.checkmodel.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.modelchoice.application.dto.PinnedRunFailed;
import com.bifos.assistant.hermes.application.dto.ModelProviderDeclaration.FailureKind;
import com.bifos.assistant.quality.domain.type.CheckReason;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 고정한 실행의 실패 종류를 확인의 까닭으로 바꾸고, 그 기능이 시작하기 전의 실패와 다른 에이전트의 실패를 빼는지 본다. */
class PinnedRunFailuresTest {

    private static final Instant NOW = Instant.parse("2026-12-23T00:00:00Z");

    private final PinnedRunFailures failures = new PinnedRunFailures(Clock.fixed(NOW, ZoneOffset.UTC));


    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "QUOTA, MODEL_QUOTA_EXHAUSTED", "AUTH, MODEL_CREDENTIAL_REJECTED", "OVERLOAD, MODEL_UNAVAILABLE", "CONNECT_FAILED, MODEL_UNAVAILABLE"})
    @DisplayName("한도와 토큰 거절은 저마다의 까닭이고 나머지는 MODEL_UNAVAILABLE 이다")
    void mapsKinds(FailureKind kind, CheckReason reason) {
        failures.remember(new PinnedRunFailed(9L, "personal-provider", kind));

        assertThat(failures.reasonSince(List.of(9L), "personal-provider", NOW)).contains(reason);
    }


    @Test
    @DisplayName("기능이 시작하기 전의 실패, 다른 에이전트나 다른 provider 의 실패는 까닭이 아니다")
    void ignoresUnrelatedFailures() {
        failures.remember(new PinnedRunFailed(9L, "personal-provider", FailureKind.QUOTA));

        assertThat(failures.reasonSince(List.of(9L), "personal-provider", NOW.plusMillis(1))).isEmpty();
        assertThat(failures.reasonSince(List.of(8L), "personal-provider", NOW)).isEmpty();
        assertThat(failures.reasonSince(List.of(9L), "other-provider", NOW)).isEmpty();
    }
}
