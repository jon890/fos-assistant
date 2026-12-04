package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.application.dto.RoomResult;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결과 메시지의 본문(머리 {@link RoomLines#RESULT_HEAD} 와 JSON)을 쓰고 읽는다. 저장 모양은
 * {@code docs/features/proactive/check-result-message/design.md} 의 「결과 메시지의 저장 모양」 이 갖는다.
 *
 * <p>읽을 수 있는 글은 답장 인용과 답장 상자 앞부분이 쓴다. 화면의 {@code web/src/lib/room.ts} 의 {@code roomResultText} 가 같은 규칙이고
 * {@code test/repo/room-notice.test.ts} 가 같은 표본으로 두 쪽을 대조한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RoomResults {

    /** 모르는 버전이나 읽지 못한 JSON 을 대신하는 글이다. 화면도 같은 글을 보인다. */
    public static final String UNREADABLE = "결과를 보이지 못했어요";

    private static final JsonMapper JSON = JsonMapper.builder()
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build();


    /** 기본 대화에 적을 본문이다. */
    public static String content(RoomResult result) {
        return RoomLines.RESULT_HEAD + JSON.writeValueAsString(result);
    }


    /** 결과 메시지의 값이다. 머리가 없거나, 읽지 못했거나, 모르는 버전이면 비어 있다. */
    public static Optional<RoomResult> read(String content) {
        if (content == null || !content.startsWith(RoomLines.RESULT_HEAD)) {
            return Optional.empty();
        }
        try {
            RoomResult result = JSON.readValue(content.substring(RoomLines.RESULT_HEAD.length()), RoomResult.class);
            return result != null && result.v() == RoomResult.VERSION ? Optional.of(result) : Optional.empty();
        } catch (JacksonException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }


    /**
     * 사람이 읽는 글이다. 첫 줄 「이름의 결과」, 줄마다의 글, 빈 줄, 자세히 보기 차례다. 결과 메시지가 아니면 원문 그대로이고, 읽지 못한 결과
     * 메시지면 {@link #UNREADABLE} 이다.
     */
    public static String readable(String content) {
        if (content == null || !content.startsWith(RoomLines.RESULT_HEAD)) {
            return content;
        }
        return read(content).map(RoomResults::readable).orElse(UNREADABLE);
    }


    private static String readable(RoomResult result) {
        List<String> rows = new ArrayList<>();
        String name = result.agent() == null || result.agent().name() == null || result.agent().name().isBlank()
            ? "비서"
            : result.agent().name();
        rows.add(name + (endsWithHangul(name) ? "" : " ") + "의 결과");
        result.lines().stream()
            .map(RoomResult.Line::text)
            .filter(text -> text != null && !text.isBlank())
            .forEach(rows::add);
        String text = String.join("\n", rows);
        String detail = result.detail() == null ? "" : result.detail().strip();
        return detail.isEmpty() ? text : text + "\n\n" + detail;
    }


    /** 이름이 한글 음절로 끝나면 조사를 바로 붙이고, 아니면 한 칸 띄운다(스펙의 「Gmail 을」, 「네이버 쇼핑을」). */
    private static boolean endsWithHangul(String word) {
        char last = word.charAt(word.length() - 1);
        return last >= '가' && last <= '힣';
    }
}
