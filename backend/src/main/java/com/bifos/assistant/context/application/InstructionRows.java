package com.bifos.assistant.context.application;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

/**
 * 공통 지침 한 절의 {@code group_setting} 줄({@code INSTRUCTION.<열쇠>}) JSON 을 읽고 쓴다({@code docs/features/admin/shared-instructions/design.md} 의
 * 「저장」). {@link SharedInstructions} 가 쓴다. 값 타입은 application 직하에 두지 않으므로 중첩 record 로 둔다.
 *
 * <p>{@code body} 는 지금 글이고 기본값을 따르면 null 이다. {@code baseDefault} 는 마지막 저장 때의 기본값 본문이다. {@code versions} 는
 * 새것부터 최대 {@link #MAX_VERSIONS} 개다. 실행은 {@link #readBody} 로 {@code versions} 앞에서 읽기를 멈추므로 칸 순서를 고정한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class InstructionRows {

    /** 줄 하나다. 칸의 뜻은 클래스 설명과 설계 「저장」 이 갖는다. */
    @JsonPropertyOrder({"version", "revision", "body", "baseDefault", "versions"})
    record Row(Integer version, Long revision, String body, String baseDefault, List<Version> versions) {

        String encode() {
            return JSON.writeValueAsString(this);
        }
    }


    /** 지금 쓰는 JSON 의 버전이다. 모양을 바꾸면 올리고 옛 버전을 읽는 길을 함께 둔다. */
    static final int VERSION = 1;

    /** 절마다 남기는 버전 수다(스펙 REQ4). */
    static final int MAX_VERSIONS = 20;

    private static final JsonMapper JSON = JsonMapper.builder().build();


    /**
     * 버전 하나다. {@code body} 가 null 이면 기본값으로 되돌린 버전이다. {@code savedAt} 은 ISO-8601 시각이다. {@code reason} 은 사람이 아닌
     * 쓰기의 까닭이고 그때 {@code savedBy} 는 null 이다.
     */
    @JsonPropertyOrder({"revision", "body", "savedBy", "savedAt", "restoredFrom", "reason"})
    record Version(Long revision, String body, Long savedBy, String savedAt, Long restoredFrom, String reason) {
    }

    /** 실행이 읽은 지금 글이다. {@code readable} 이 false 면 모르는 버전이나 깨진 JSON 이다. {@code body} 가 null 이면 기본값을 따른다. */
    record BodyRead(boolean readable, String body) {
    }


    /** 줄 전체를 읽는다. 모르는 버전이나 깨진 JSON, 칸이 빠진 줄이면 비어 있다. */
    static Optional<Row> decode(String raw) {
        try {
            Row stored = JSON.readValue(raw, Row.class);
            if (stored == null || stored.version() == null || stored.version() != VERSION || stored.revision() == null
                || stored.revision() < 0 || stored.versions() == null
                || stored.versions().stream().anyMatch(v -> v == null || v.revision() == null)) {
                return Optional.empty();
            }
            return Optional.of(stored);
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }


    /**
     * 실행이 쓸 지금 글만 읽는다. {@code versions} 칸에 닿으면 멈춰 이력의 본문을 해석하지 않는다(설계 「조립」).
     */
    static BodyRead readBody(String raw) {
        Integer version = null;
        String body = null;
        try (JsonParser parser = JSON.createParser(raw)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                return new BodyRead(false, null);
            }
            while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                String field = parser.currentName();
                if ("versions".equals(field)) {
                    break;
                }
                JsonToken value = parser.nextToken();
                if ("version".equals(field) && value == JsonToken.VALUE_NUMBER_INT) {
                    version = parser.getIntValue();
                } else if ("body".equals(field) && (value == JsonToken.VALUE_STRING || value == JsonToken.VALUE_NULL)) {
                    body = value == JsonToken.VALUE_NULL ? null : parser.getValueAsString();
                } else {
                    parser.skipChildren();
                }
            }
        } catch (JacksonException ex) {
            return new BodyRead(false, null);
        }
        if (version == null || version != VERSION) {
            return new BodyRead(false, null);
        }
        return new BodyRead(true, body);
    }
}
