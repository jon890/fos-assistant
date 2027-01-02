package com.bifos.assistant.followup.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StartDetailTest {

    @Test
    @DisplayName("완료 확인 표시가 없는 기존 시작을 읽고, 표시를 더해도 시작 글과 자리를 보존한다")
    void keepsStartedPlaceWhenCompletionRequiresConfirmation() {
        StartDetail original = StartDetail.decode("{\"startText\":\"할 일\",\"started\":{\"conversationId\":1,\"afterMessageId\":2}}").orElseThrow();
        assertThat(original.started()).isEqualTo(new StartDetail.Started(1, 2));

        StartDetail revised = original.requireCompletionConfirmation();
        assertThat(StartDetail.decode(revised.encode())).contains(original.startedAt(new StartDetail.Started(1, 2, true, 1L)));
        StartDetail again = revised.requireCompletionConfirmation();
        assertThat(StartDetail.decode(again.encode())).contains(original.startedAt(new StartDetail.Started(1, 2, true, 2L)));
        StartDetail.Started restarted = again.startedAt(new StartDetail.Started(1, 3)).started();
        assertThat(restarted.requiresCompletionConfirmation()).isFalse();
        assertThat(restarted.revisionNumber()).isZero();
        StartDetail legacy = StartDetail.decode("{\"startText\":\"할 일\",\"started\":{\"conversationId\":1,\"afterMessageId\":2,\"completionConfirmationRequired\":true}}").orElseThrow();
        assertThat(legacy.started().requiresCompletionConfirmation()).isTrue();
        assertThat(legacy.started().revisionNumber()).isZero();
        assertThat(legacy.requireCompletionConfirmation().started().revisionNumber()).isEqualTo(1);
    }
}
