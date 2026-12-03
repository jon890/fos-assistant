package com.bifos.assistant.chat.conversation.domain;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 대기 줄에서 합쳐 저장한 사용자 메시지의 글마다 경계다({@code chat_message.sent_parts}, instant-bubble 설계).
 *
 * <p>본문은 글을 {@link PendingMessages#SEPARATOR} 로 이은 것이라 길이로 다시 자를 수 있다. 글 내용은 담지 않는다. 화면이
 * 보낸 대로 말풍선을 나누고, 대기 말풍선과 행 말풍선을 대기 번호로 같은 글로 알아본다.
 *
 * <p>JSON 은 {@code {"version":1,"parts":[{"pendingId":1,"length":3,"sentAt":"ISO-8601"}]}} 이다. 모르는 버전이나 깨진 값은
 * 칸이 없는 것으로 읽는다. 표시에만 쓰는 칸이라 오류로 올려 이력을 못 읽게 하지 않는다.
 *
 * @param parts 대기 줄 순서다. 비지 않는다
 */
public record SentParts(List<Part> parts) {

    static final int VERSION = 1;

    private static final JsonMapper JSON = JsonMapper.builder().build();


    public SentParts {
        parts = List.copyOf(parts);
        if (parts.isEmpty()) {
            throw new IllegalArgumentException("sent parts must not be empty");
        }
    }


    /**
     * 글 하나의 경계다.
     *
     * @param pendingId 그 글의 대기 번호({@link PendingMessage#id()})
     * @param length 그 글의 UTF-16 길이({@code String.length()})
     * @param sentAt 서버가 그 글을 받은 시각
     */
    public record Part(long pendingId, int length, Instant sentAt) {
    }


    public String encode() {
        List<StoredPart> stored = parts.stream()
            .map(part -> new StoredPart(part.pendingId(), part.length(), part.sentAt().toString()))
            .toList();
        return JSON.writeValueAsString(new Stored(VERSION, stored));
    }


    /** 저장된 값을 읽는다. 비었거나 읽지 못하면 null 이다. */
    public static SentParts decode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            Stored stored = JSON.readValue(value, Stored.class);
            if (stored == null || stored.version() == null || stored.version() != VERSION || stored.parts() == null
                || stored.parts().isEmpty() || stored.parts().stream().anyMatch(StoredPart::incomplete)) {
                return null;
            }
            return new SentParts(stored.parts().stream()
                .map(part -> new Part(part.pendingId(), part.length(), Instant.parse(part.sentAt())))
                .toList());
        } catch (JacksonException | DateTimeParseException ex) {
            return null;
        }
    }


    /** 저장하는 JSON 의 모양이다. 칸 이름이 저장되므로 바꾸려면 버전을 올린다. */
    private record Stored(Integer version, List<StoredPart> parts) {
    }

    private record StoredPart(Long pendingId, Integer length, String sentAt) {

        boolean incomplete() {
            return pendingId == null || length == null || length < 0 || sentAt == null;
        }
    }
}
