package com.bifos.assistant.proactive.check.domain;

import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 조건 지켜보기의 마지막 답 끝 {@code <watch-result>} 블록을 읽는다. 칸은 docs/features/proactive/condition-watch/design.md 의 「확인 실행」 표가 갖는다.
 *
 * <p>새 소식인지와 사이트가 막았는지는 모델이 정한다. 여기서는 꼴만 보고 긴 글을 자른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WatchResultBlock {

    public static final String OPEN_TAG = "<watch-result>";
    public static final String CLOSE_TAG = "</watch-result>";
    public static final int NOTICE_MAX = 80;
    static final int STATE_MAX = 1000;
    static final int HALT_MAX = 300;
    static final int SOURCE_MAX = 2000;

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Pattern FORMAT_CHARS = Pattern.compile("\\p{Cf}+");
    private static final Pattern NEWLINES = Pattern.compile("\\s*\\R\\s*");


    /**
     * 읽은 결과다. 둘 가운데 하나만 찬다.
     *
     * @param invalid 블록을 읽지 못한 까닭
     * @param result 읽은 값
     */
    public record Read(CheckInvalidReason invalid, WatchResult result) {
    }


    /** 마지막 블록을 읽는다. 상태 글이 없거나 알릴지가 참, 거짓이 아니면 읽지 못한 것이다. */
    public static Read read(String answer) {
        if (answer == null || answer.isBlank()) {
            return new Read(CheckInvalidReason.EMPTY_ANSWER, null);
        }
        String text = FORMAT_CHARS.matcher(answer).replaceAll("");
        int close = text.lastIndexOf(CLOSE_TAG);
        int open = close < 0 ? -1 : text.lastIndexOf(OPEN_TAG, close);
        if (open < 0) {
            return new Read(CheckInvalidReason.NO_BLOCK, null);
        }
        JsonNode root = jsonOf(text.substring(open + OPEN_TAG.length(), close));
        if (root == null || !root.isObject()) {
            return new Read(CheckInvalidReason.NOT_JSON, null);
        }
        String state = line(root.get("state"), STATE_MAX);
        JsonNode notify = root.get("notify");
        if (state == null || notify == null || !notify.isBoolean()) {
            return new Read(CheckInvalidReason.BAD_OUTCOME, null);
        }
        String notice = line(root.get("notice"), NOTICE_MAX);
        if (notice == null && notify.booleanValue()) {
            notice = cut(state, NOTICE_MAX);
        }
        return new Read(null, new WatchResult(state, notify.booleanValue(), notice, source(root.get("source")), line(root.get("halt"), HALT_MAX)));
    }


    /** http 나 https 절대 주소만 받는다. 화면이 링크로 그리는 값이다. */
    private static String source(JsonNode node) {
        if (node == null || !node.isString() || node.asString().length() > SOURCE_MAX) {
            return null;
        }
        String value = node.asString().strip();
        try {
            URI uri = new URI(value);
            boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            return http && uri.getHost() != null ? value : null;
        } catch (URISyntaxException ex) {
            return null;
        }
    }


    /** 줄바꿈을 빈칸으로 바꾸고 상한에서 자른 글이다. 글이 아니거나 비었으면 null 이다. */
    private static String line(JsonNode node, int max) {
        if (node == null || !node.isString() || node.asString().isBlank()) {
            return null;
        }
        return cut(NEWLINES.matcher(node.asString().strip()).replaceAll(" "), max);
    }


    private static String cut(String value, int max) {
        return value.codePointCount(0, value.length()) <= max ? value : value.substring(0, value.offsetByCodePoints(0, max));
    }


    private static JsonNode jsonOf(String inner) {
        String body = inner.strip();
        if (body.startsWith("```")) {
            int firstLine = body.indexOf('\n');
            int fence = body.lastIndexOf("```");
            body = firstLine < 0 || fence <= firstLine ? "" : body.substring(firstLine + 1, fence).strip();
        }
        try {
            return JSON.readTree(body);
        } catch (JacksonException ex) {
            return null;
        }
    }
}
