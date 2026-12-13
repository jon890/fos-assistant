package com.bifos.assistant.connector.workloop.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.workloop.application.dto.SiteChangeAnswer;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SiteChangesTest {
    private static final Instant DEADLINE = Instant.parse("2026-12-13T01:00:00Z");


    @Test
    @DisplayName("사이트 변경은 하루가 되는 순간부터 선택할 수 없다")
    void expiresAtDeadline() {
        assertThat(SiteChanges.state(null, DEADLINE, DEADLINE.minusNanos(1))).isEqualTo("OPEN");
        assertThat(SiteChanges.state(null, DEADLINE, DEADLINE)).isEqualTo("EXPIRED");
    }


    @Test
    @DisplayName("선택한 카드와 새 확인으로 대체한 카드는 기한이 지난 뒤에도 접수 결과를 유지한다")
    void decisionOutlivesDeadline() {
        assertThat(SiteChanges.state(new SiteChangeAnswer("KEEP", null), DEADLINE, DEADLINE)).isEqualTo("ANSWERED");
        assertThat(SiteChanges.state(new SiteChangeAnswer(null, UUID.randomUUID()), DEADLINE, DEADLINE)).isEqualTo("SUPERSEDED");
    }
}
