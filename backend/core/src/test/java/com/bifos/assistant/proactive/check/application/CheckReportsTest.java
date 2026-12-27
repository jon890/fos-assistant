package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.testsupport.LogCapture;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

class CheckReportsTest {

    private final ProactiveCheckRepository checks = mock(ProactiveCheckRepository.class);
    private final TextCipher cipher = mock(TextCipher.class);
    private final CheckReports reports = new CheckReports(
        checks, mock(ConversationRepository.class), cipher, mock(TransactionTemplate.class), Clock.systemUTC());


    @Test
    @DisplayName("형식이 맞지 않거나 풀지 못한 보고는 본문 없이 번호만 경고하고 비어 있는 것으로 읽는다")
    void skipsUnreadableReport() {
        String raw = "{\"announced\":123}";
        when(cipher.open(any(), any(), any(), any())).thenReturn(Optional.empty());

        try (LogCapture logs = LogCapture.of(CheckReports.class)) {
            assertThat(reports.of(check(raw, null))).isEmpty();
            assertThat(reports.of(check("sealed-text", 7L))).isEmpty();
            assertThat(logs.messages(Level.WARN)).satisfiesExactly(
                message -> assertThat(message).contains("읽지 못했다 checkId=42").doesNotContain(raw),
                message -> assertThat(message).contains("풀지 못했다 checkId=42").doesNotContain("sealed-text"));
        }
    }


    @Test
    @DisplayName("봉인하지 못한 보고는 평문으로 적지 않고 살펴보기를 실패시키지 않는다")
    void neverStoresPlaintextWhenSealingFails() {
        when(cipher.seal(any(), any(), any())).thenThrow(new IllegalStateException("key 대역 실패"));

        reports.record(check(null, null), new CheckReport(List.of("소식"), List.of(), List.of(), List.of(), List.of()));

        verifyNoInteractions(checks);
    }


    private static ProactiveCheck check(String text, Long keyId) {
        ProactiveCheck check = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.EVENT, false, Instant.parse("2026-12-20T00:00:00Z"));
        ReflectionTestUtils.setField(check, "id", 42L);
        ReflectionTestUtils.setField(check, "reportText", text);
        ReflectionTestUtils.setField(check, "reportKeyId", keyId);
        return check;
    }
}
