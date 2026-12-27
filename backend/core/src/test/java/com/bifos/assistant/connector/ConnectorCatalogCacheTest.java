package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.config.ConnectorPolicyProperties;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.LogCapture;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ConnectorCatalogCacheTest {
    private static final Duration TTL = Duration.ofSeconds(60);
    private static final Duration FAILURE_TTL = Duration.ofSeconds(5);
    private static final Instant START = Instant.parse("2026-10-01T00:00:00Z");

    private final HermesConnectorClient connector = mock(HermesConnectorClient.class);
    private final MovingClock clock = new MovingClock(START);
    private final ConnectorCatalogCache cache = new ConnectorCatalogCache(
        connector,
        LiveProperties.fixed(
            ConnectorPolicyProperties.class,
            new ConnectorPolicyProperties(TTL, FAILURE_TTL, Duration.ofHours(24), "-")),
        clock);


    @Test
    @DisplayName("보관 시간 안에서는 카탈로그를 한 번만 읽고 처음 읽은 값으로 답한다")
    void readsCatalogOnceWithinTtl() {
        when(connector.readCatalog()).thenReturn(List.of(manifest("demo-notes", "처음")));
        cache.find("demo-notes");
        when(connector.readCatalog()).thenReturn(List.of(manifest("demo-notes", "바뀜")));
        clock.set(START.plus(TTL).minusMillis(1));

        assertThat(cache.find("demo-notes")).map(ConnectorManifest::title).contains("처음");
        verify(connector, times(1)).readCatalog();
    }


    @Test
    @DisplayName("보관 시간이 지나면 카탈로그를 다시 읽어 바뀐 값으로 답한다")
    void rereadsCatalogWhenTtlHasPassed() {
        when(connector.readCatalog()).thenReturn(List.of(manifest("demo-notes", "처음")));
        cache.find("demo-notes");
        when(connector.readCatalog()).thenReturn(List.of(manifest("demo-notes", "바뀜")));
        clock.set(START.plus(TTL));

        assertThat(cache.find("demo-notes")).map(ConnectorManifest::title).contains("바뀜");
        verify(connector, times(2)).readCatalog();
    }


    @Test
    @DisplayName("카탈로그에 없는 번호는 빈 값이다")
    void unknownConnectorIsEmpty() {
        when(connector.readCatalog()).thenReturn(List.of(manifest("demo-notes", "처음")));

        assertThat(cache.find("other")).isEmpty();
    }


    @Test
    @DisplayName("도구 정책을 판정할 수 없는 manifest 는 화면 경로와 같이 없는 것으로 본다")
    void manifestWithUnjudgeablePolicyIsEmpty() {
        ConnectorManifest loose = new ConnectorManifest(
            "demo-notes",
            "느슨함",
            "",
            List.of(),
            "list_scopes",
            "demo",
            2,
            List.of(
                new ConnectorTool("list_scopes", "READ", "none", null, null),
                new ConnectorTool("write_note", "SENSITIVE", "none", null, null)));
        when(connector.readCatalog()).thenReturn(List.of(loose));

        assertThat(cache.find("demo-notes")).isEmpty();
    }


    @Test
    @DisplayName("다시 읽다가 난 예외는 그대로 나오고 옛 값으로 답하지 않는다")
    void readFailureIsThrownInsteadOfServingOldValue() {
        when(connector.readCatalog()).thenReturn(List.of(manifest("demo-notes", "처음")));
        cache.find("demo-notes");
        IllegalStateException failure = new IllegalStateException("catalog is unreachable");
        when(connector.readCatalog()).thenThrow(failure);
        clock.set(START.plus(TTL));

        assertThatThrownBy(() -> cache.find("demo-notes")).isSameAs(failure);
    }


    @Test
    @DisplayName("읽기 실패 뒤 5초 안에는 대시보드를 다시 부르지 않고 같은 예외를 던지며, 지나면 다시 읽는다")
    void readFailureIsRememberedForFailureTtl() {
        IllegalStateException failure = new IllegalStateException("catalog is unreachable");
        when(connector.readCatalog()).thenThrow(failure);
        assertThatThrownBy(() -> cache.find("demo-notes")).isSameAs(failure);
        clock.set(START.plus(FAILURE_TTL).minusMillis(1));

        assertThatThrownBy(() -> cache.find("demo-notes")).isSameAs(failure);
        verify(connector, times(1)).readCatalog();

        // 대시보드가 돌아온 뒤다. 기억한 시간이 지나야 다시 읽는다.
        doReturn(List.of(manifest("demo-notes", "돌아옴"))).when(connector).readCatalog();
        assertThatThrownBy(() -> cache.find("demo-notes")).isSameAs(failure);
        clock.set(START.plus(FAILURE_TTL));

        assertThat(cache.find("demo-notes")).map(ConnectorManifest::title).contains("돌아옴");
        verify(connector, times(2)).readCatalog();
    }


    @Test
    @DisplayName("이어지는 읽기 실패는 첫 실패만 예외 종류로 WARN 을 남기고 메시지는 남기지 않으며, 성공한 뒤의 실패는 다시 남긴다")
    void readFailureWarnsOnceUntilRecovered() {
        when(connector.readCatalog()).thenThrow(new IllegalStateException("SYNTHETIC_DASHBOARD_TEXT"));

        try (LogCapture logs = LogCapture.of(ConnectorCatalogCache.class)) {
            assertThatThrownBy(() -> cache.find("demo-notes")).isInstanceOf(IllegalStateException.class);
            clock.set(START.plus(FAILURE_TTL));
            assertThatThrownBy(() -> cache.find("demo-notes")).isInstanceOf(IllegalStateException.class);
            verify(connector, times(2)).readCatalog();

            assertThat(logs.messages(Level.WARN)).singleElement().asString()
                .contains("kind=IllegalStateException")
                .doesNotContain("SYNTHETIC_DASHBOARD_TEXT");

            doReturn(List.of(manifest("demo-notes", "돌아옴"))).when(connector).readCatalog();
            clock.set(START.plus(FAILURE_TTL.multipliedBy(2)));
            assertThat(cache.find("demo-notes")).isPresent();
            doThrow(new IllegalStateException("again")).when(connector).readCatalog();
            clock.set(START.plus(FAILURE_TTL.multipliedBy(2)).plus(TTL));
            assertThatThrownBy(() -> cache.find("demo-notes")).isInstanceOf(IllegalStateException.class);
            assertThat(logs.messages(Level.WARN)).hasSize(2);
        }
    }


    @Test
    @DisplayName("읽기가 실패하면 범위 이름만 마지막으로 읽은 선언으로 답하고, 판정이 쓰는 find 와 manifests 는 그대로 예외를 던진다")
    void scopeLabelsOutliveReadFailureWhileJudgementFails() {
        when(connector.readCatalog()).thenReturn(List.of(guarded("계좌")));
        assertThat(cache.scopeLabels("demo-financial")).containsExactly(entry("account_seq", "계좌"));
        IllegalStateException failure = new IllegalStateException("catalog is unreachable");
        doThrow(failure).when(connector).readCatalog();
        clock.set(START.plus(TTL));

        assertThat(cache.scopeLabels("demo-financial")).containsExactly(entry("account_seq", "계좌"));
        assertThatThrownBy(() -> cache.find("demo-financial")).isSameAs(failure);
        assertThatThrownBy(cache::manifests).isSameAs(failure);
        verify(connector, times(2)).readCatalog();

        doReturn(List.of(guarded("바뀐 계좌"))).when(connector).readCatalog();
        clock.set(START.plus(TTL).plus(FAILURE_TTL));
        assertThat(cache.scopeLabels("demo-financial")).containsExactly(entry("account_seq", "바뀐 계좌"));
    }


    @Test
    @DisplayName("한 번도 읽지 못했거나 지금 카탈로그에 없는 번호의 범위 이름은 비어 있다")
    void scopeLabelsAreEmptyWhenUnknown() {
        when(connector.readCatalog()).thenThrow(new IllegalStateException("catalog is unreachable"));
        assertThat(cache.scopeLabels("demo-financial")).isEmpty();

        doReturn(List.of(guarded("계좌"))).when(connector).readCatalog();
        clock.set(START.plus(FAILURE_TTL));
        assertThat(cache.scopeLabels("demo-financial")).isNotEmpty();
        doReturn(List.of(manifest("demo-notes", "남음"))).when(connector).readCatalog();
        clock.set(START.plus(FAILURE_TTL).plus(TTL));
        assertThat(cache.scopeLabels("demo-financial")).isEmpty();
        assertThat(cache.scopeLabels("demo-notes")).isEmpty();
    }


    private static ConnectorManifest guarded(String label) {
        return new ConnectorManifest("demo-financial", "합성 금융", "",
            List.of(new ConnectorField("account", "TEST_ACCOUNT", label, "", false, true, null, null)),
            "list_scopes", "demo", 2, List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)), List.of(), null,
            false, false, null,
            JsonMapper.shared().readTree("{\"scope_fields\":[{\"arg\":\"account_seq\",\"field\":\"account\"}]}"));
    }


    private static ConnectorManifest manifest(String id, String title) {
        return new ConnectorManifest(
            id,
            title,
            "",
            List.of(),
            "list_scopes",
            "demo",
            2,
            List.of(new ConnectorTool("list_scopes", "READ", "none", null, null)));
    }


    /** 검사가 시각을 옮기는 시계다. */
    private static final class MovingClock extends Clock {
        private Instant now;


        private MovingClock(Instant now) {
            this.now = now;
        }


        private void set(Instant now) {
            this.now = now;
        }


        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }


        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }


        @Override
        public Instant instant() {
            return now;
        }
    }
}
