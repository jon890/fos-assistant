package com.bifos.assistant.chat.reply.domain;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 결과 항목의 보이는 이름과 주소를 나눈다. 웹 {@code result-block.ts} 의 {@code itemLink} 와 같은 규칙이다.
 *
 * <p>모델 지시는 주소를 {@code href} 에 두고 이름에는 마크다운을 넣지 말라고 한다. 이미 저장된 답은 이름 전체가
 * {@code [글](주소)} 인 경우가 있어, 그 꼴이면 보이는 글과 주소로 나눈 뒤 글만 길이 상한을 적용한다.
 * 주소는 {@code http} 나 {@code https} 만 받고 자르지 않는다. 상한을 넘거나 그 둘이 아니면 링크 없이 글만 남긴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ResultItemLink {

    /** 주소 상한이다. 넘으면 자르지 않고 링크를 뺀다. 발견의 {@code sourceUrl} 상한과 같다 */
    static final int MAX_HREF = 2000;

    /**
     * 이름 전체가 마크다운 링크 하나일 때만 나눈다. 1번 무리는 보이는 글, 2번 무리는 주소다.
     * 점은 {@link AnswerBlocks#ANY} 다. 자바 기본 점은 U+0085 를 받지 않아 웹과 갈라진다
     */
    private static final Pattern MARKDOWN_LINK = Pattern.compile(
        "^\\[([^\\[\\]]+)\\]\\((" + AnswerBlocks.ANY + "+)\\)$");

    /** 스킴 뒤의 호스트와, 있으면 경로다. 공백은 앞서 거른다. 점은 {@link AnswerBlocks#ANY} 다 */
    private static final Pattern HTTP_REST = Pattern.compile("^[^/?#]+(?:[/?#]" + AnswerBlocks.ANY + "*)?$");


    /**
     * @param rawLabel 이스케이프를 푼 항목 이름
     * @param explicitHref {@code href} 속성. 속성이 없으면 null 이다. 빈 글도 속성이 있는 것이다
     */
    static Split split(String rawLabel, String explicitHref) {
        String trimmed = AnswerBlocks.trim(rawLabel == null ? "" : rawLabel);
        String text = trimmed;
        String embedded = null;
        Matcher match = MARKDOWN_LINK.matcher(trimmed);
        if (match.matches()) {
            String name = AnswerBlocks.trim(match.group(1));
            if (!name.isEmpty()) {
                text = name;
                embedded = match.group(2);
            }
        }
        // 속성이 있으면 그 주소만 본다. 잘못됐어도 이름 안의 주소로 대신하지 않는다.
        String href = explicitHref != null ? httpUrl(explicitHref) : httpUrl(embedded);
        return new Split(text, href);
    }


    /** 빈 값, 상한을 넘는 값, http 와 https 가 아닌 값은 null 이다. 상한에서 자르지 않는다. */
    static String httpUrl(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = AnswerBlocks.trim(value);
        if (trimmed.isEmpty() || trimmed.codePointCount(0, trimmed.length()) > MAX_HREF || hasSpace(trimmed)) {
            return null;
        }
        int scheme = trimmed.indexOf("://");
        if (scheme < 1) {
            return null;
        }
        String name = trimmed.substring(0, scheme).toLowerCase(Locale.ROOT);
        if (!name.equals("http") && !name.equals("https")) {
            return null;
        }
        return HTTP_REST.matcher(trimmed.substring(scheme + 3)).matches() ? trimmed : null;
    }


    private static boolean hasSpace(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (AnswerBlocks.jsSpace(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }


    /** @param href 규칙에 맞는 주소. 없으면 null */
    record Split(String text, String href) {
    }
}
