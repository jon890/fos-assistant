package com.bifos.assistant.feedback.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code decision_feedback_event.detail} 의 저장 글을 고정한다(ADR-20261015 / memory-maintenance). */
class MaintenanceDetailConverterTest {
    private final MaintenanceDetailConverter converter = new MaintenanceDetailConverter();


    @ParameterizedTest
    @DisplayName("보관 사건과 옛 후보, 옛 확인 사건을 읽어 다시 쓰면 규칙이 지금 모르는 신호까지 글자 그대로다")
    @ValueSource(strings = {
        "{\"ruleVersion\":4,\"mode\":\"APPLY\",\"evidence\":{\"idleDays\":90,\"unwantedMarks\":1,\"retrieval\":\"SEARCH\"}}",
        "{\"ruleVersion\":4,\"mode\":\"APPLY\",\"evidence\":{\"keepMemoryId\":7,\"sameCount\":2}}",
        "{\"ruleVersion\":1,\"mode\":\"PROPOSE\",\"evidence\":{\"oldSignal\":[1,2],\"archivable\":true,\"note\":null}}",
        "{\"candidateId\":3}"
    })
    void keepsStoredText(String stored) {
        assertThat(converter.convertToDatabaseColumn(converter.convertToEntityAttribute(stored))).isEqualTo(stored);
    }


    @Test
    @DisplayName("모르는 모드가 저장돼 있어도 예외 없이 읽고 근거는 그대로 준다")
    void readsUnknownMode() {
        MaintenanceDetail detail = converter.convertToEntityAttribute("{\"ruleVersion\":9,\"mode\":\"LATER\",\"evidence\":{\"idleDays\":1}}");

        assertThat(detail.mode()).isNull();
        assertThat(detail.evidence().toString()).isEqualTo("{\"idleDays\":1}");
    }
}
