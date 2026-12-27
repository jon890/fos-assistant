package com.bifos.assistant.subscription.application.service;

import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.subscription.domain.ProviderCredentials;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** 사람 없는 실행이 개인 구독 토큰을 거절됨이나 만료로 보는 경계를 확인한다. */
class StoredPersonalCredentialsTest {

    private static final Instant SAVED = Instant.parse("2026-01-01T00:00:00Z");
    private static final String PROVIDER = "personal-sub";


    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
        만료 직전 | -1 | false
        만료되는 순간 | 0 | true
        만료가 지난 뒤 | 86400 | true
        """)
    @DisplayName("넣은 날로부터 수명이 지난 토큰은 입력됨이어도 사람 없는 실행에 쓰지 않는다")
    void expiryBoundary(String name, long secondsFromExpiry, boolean expected) {
        Instant now = SAVED.plus(Duration.ofDays(365)).plusSeconds(secondsFromExpiry);
        StoredPersonalCredentials credentials = credentials(now);

        assertThat(credentials.rejectedOrExpired(1L, PROVIDER, OptionalInt.of(365))).isEqualTo(expected);
        assertThat(credentials.usable(1L, PROVIDER)).isTrue();
    }


    @Test
    @DisplayName("선언이 수명을 밝히지 않으면 오래된 토큰도 만료로 보지 않는다")
    void noLifetimeNeverExpires() {
        assertThat(credentials(SAVED.plus(Duration.ofDays(3650))).rejectedOrExpired(1L, PROVIDER, OptionalInt.empty())).isFalse();
    }


    @Test
    @DisplayName("넣은 시각이 없는 토큰 항목은 만들어지지 않는다")
    void savedAtIsRequired() {
        assertThatThrownBy(() -> ProviderCredential.saved(PROVIDER, 1L, "sealed", "sk-a", null, "r1"))
            .isInstanceOf(NullPointerException.class);
    }


    private static StoredPersonalCredentials credentials(Instant now) {
        ProviderCredentialStore store = mock(ProviderCredentialStore.class);
        when(store.read(1L)).thenReturn(new ProviderCredentials(
            List.of(ProviderCredential.saved(PROVIDER, 1L, "sealed", "sk-a", SAVED, "r1"))));
        return new StoredPersonalCredentials(store, Clock.fixed(now, ZoneOffset.UTC));
    }
}
