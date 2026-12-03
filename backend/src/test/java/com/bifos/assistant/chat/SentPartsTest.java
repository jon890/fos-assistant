package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.SentParts;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 사용자 메시지의 글마다 경계 칸({@code chat_message.sent_parts})을 본다(instant-bubble 설계). */
class SentPartsTest {

    @Test
    @DisplayName("경계는 저장한 JSON 에서 같은 값으로 읽힌다")
    void roundTrips() {
        SentParts parts = new SentParts(List.of(
            new SentParts.Part(1733193600123456L, 3, Instant.parse("2026-12-03T01:02:03.123456Z")),
            new SentParts.Part(1733193600123457L, 2, Instant.parse("2026-12-03T01:02:04Z"))));

        assertThat(parts.encode()).startsWith("{\"version\":1,");
        assertThat(SentParts.decode(parts.encode())).isEqualTo(parts);
    }


    @Test
    @DisplayName("비었거나 깨졌거나 모르는 버전인 값은 칸이 없는 것으로 읽는다")
    void unreadableValueIsAbsent() {
        assertThat(SentParts.decode(null)).isNull();
        assertThat(SentParts.decode(" ")).isNull();
        assertThat(SentParts.decode("{깨진")).isNull();
        assertThat(SentParts.decode("{\"version\":2,\"parts\":[{\"pendingId\":1,\"length\":1,\"sentAt\":\"2026-12-03T00:00:00Z\"}]}"))
            .isNull();
        assertThat(SentParts.decode("{\"version\":1,\"parts\":[]}")).isNull();
        assertThat(SentParts.decode("{\"version\":1,\"parts\":[{\"pendingId\":1,\"sentAt\":\"2026-12-03T00:00:00Z\"}]}"))
            .isNull();
        assertThat(SentParts.decode("{\"version\":1,\"parts\":[{\"pendingId\":1,\"length\":1,\"sentAt\":\"어제\"}]}"))
            .isNull();
    }
}
