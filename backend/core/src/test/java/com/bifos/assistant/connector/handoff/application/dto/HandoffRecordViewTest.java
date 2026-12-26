package com.bifos.assistant.connector.handoff.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("화면 넘기기 기록의 답")
class HandoffRecordViewTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("해당하는 칸 하나만 보내고 알릴 것이 없으면 null 칸 없이 빈 객체를 보낸다")
    void omitsAbsentFields() {
        assertThat(JSON.writeValueAsString(HandoffRecordView.nothing())).isEqualTo("{}");
        assertThat(JSON.writeValueAsString(HandoffRecordView.loginRequired())).isEqualTo("{\"login_needed\":true}");
        assertThat(JSON.writeValueAsString(HandoffRecordView.cardShown())).isEqualTo("{\"login_card\":true}");
    }
}
