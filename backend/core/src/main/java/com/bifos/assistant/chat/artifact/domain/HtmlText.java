package com.bifos.assistant.chat.artifact.domain;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** HTML 결과물에서 사람이 읽는 글만 꺼낸다. 스크립트와 스타일을 빼고 태그를 지운 뒤 자주 쓰는 문자 참조를 풀고 공백을 접는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HtmlText {
    /** 글이 아닌 내용을 담는 태그다. 여는 태그부터 닫는 태그까지 뺀다. */
    private static final List<String> HIDDEN = List.of("script", "style", "noscript", "template");
    private static final Pattern COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern BLOCK_END = Pattern.compile("(?i)<(br|/p|/div|/li|/tr|/h[1-6]|/section|/article|/table)\\b[^>]*>");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern ENTITY = Pattern.compile("&(amp|lt|gt|quot|apos|nbsp|#39);");
    private static final Map<String, String> ENTITIES = Map.of(
        "amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ", "#39", "'");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0B\\f\\r]+");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n\\s*\\n+");


    public static String of(String html) {
        String text = withoutHidden(html);
        text = COMMENT.matcher(text).replaceAll(" ");
        text = BLOCK_END.matcher(text).replaceAll("\n");
        text = TAG.matcher(text).replaceAll(" ");
        Matcher entity = ENTITY.matcher(text);
        StringBuilder unescaped = new StringBuilder();
        while (entity.find()) {
            entity.appendReplacement(unescaped, Matcher.quoteReplacement(ENTITIES.get(entity.group(1))));
        }
        entity.appendTail(unescaped);
        text = SPACES.matcher(unescaped).replaceAll(" ");
        text = BLANK_LINES.matcher(text).replaceAll("\n");
        return text.lines().map(String::strip).filter(line -> !line.isEmpty()).reduce((a, b) -> a + "\n" + b).orElse("");
    }


    /**
     * 스크립트와 스타일 같은 블록을 뺀다. 정규식 대신 앞에서부터 한 번 훑는다. 닫히지 않은 여는 태그가 많은 글에서 정규식이 끝까지 되풀이해 훑지 않게 하려는 것이다.
     * 닫는 태그가 없으면 그 뒤를 모두 뺀다.
     */
    static String withoutHidden(String html) {
        String lower = html.toLowerCase(Locale.ROOT);
        StringBuilder kept = new StringBuilder(html.length());
        int at = 0;
        while (at < html.length()) {
            int open = -1;
            String tag = null;
            for (String name : HIDDEN) {
                int found = lower.indexOf("<" + name, at);
                if (found >= 0 && (open < 0 || found < open)) {
                    open = found;
                    tag = name;
                }
            }
            if (open < 0) {
                kept.append(html, at, html.length());
                break;
            }
            kept.append(html, at, open).append(' ');
            int close = lower.indexOf("</" + tag, open);
            if (close < 0) {
                break;
            }
            int end = lower.indexOf('>', close);
            at = end < 0 ? html.length() : end + 1;
        }
        return kept.toString();
    }
}
