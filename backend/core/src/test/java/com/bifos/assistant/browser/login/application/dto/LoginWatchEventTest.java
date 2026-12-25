package com.bifos.assistant.browser.login.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("로그인 창 구독의 사건 종류")
class LoginWatchEventTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @ParameterizedTest
    @CsvSource({"dialog_closed,DIALOG_CLOSED", "choice,CHOICE", "alert,ALERT", "submitted,SUBMITTED", "unread,UNREAD", "popup,POPUP", "destroyed,DESTROYED",
        "navigated,NAVIGATED", "document_request,DOCUMENT_REQUEST", "'',OTHER", "ALERT,OTHER", "new_event,OTHER"})
    @DisplayName("서비스가 보내는 글을 종류로 읽고 모르는 글은 버릴 사건으로 읽는다")
    void readsWireWord(String wire, LoginWatchEvent expected) {
        assertThat(LoginWatchEvent.of(JSON.createObjectNode().put("type", wire))).isEqualTo(expected);
    }


    @Test
    @DisplayName("종류가 없거나 글이 아니어도 던지지 않는다")
    void toleratesMissingType() {
        assertThat(LoginWatchEvent.of(JSON.createObjectNode())).isEqualTo(LoginWatchEvent.OTHER);
        assertThat(LoginWatchEvent.of(JSON.createObjectNode().put("type", 3))).isEqualTo(LoginWatchEvent.OTHER);
        assertThat(LoginWatchEvent.of(JSON.createObjectNode().putNull("type"))).isEqualTo(LoginWatchEvent.OTHER);
    }
}
