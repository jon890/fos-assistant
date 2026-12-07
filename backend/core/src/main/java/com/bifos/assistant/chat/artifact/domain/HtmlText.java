package com.bifos.assistant.chat.artifact.domain;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** HTML 결과물에서 사람이 읽는 글만 꺼낸다. 스크립트와 스타일을 빼고 태그를 지운 뒤 자주 쓰는 문자 참조를 풀고 공백을 접는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HtmlText {
    private static final Pattern HIDDEN = Pattern.compile("(?is)<(script|style|noscript|template)\\b.*?</\\1\\s*>");
    private static final Pattern COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern BLOCK_END = Pattern.compile("(?i)<(br|/p|/div|/li|/tr|/h[1-6]|/section|/article|/table)\\b[^>]*>");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern ENTITY = Pattern.compile("&(amp|lt|gt|quot|apos|nbsp|#39);");
    private static final Map<String, String> ENTITIES = Map.of(
        "amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ", "#39", "'");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0B\\f\\r]+");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n\\s*\\n+");


    public static String of(String html) {
        String text = HIDDEN.matcher(html).replaceAll(" ");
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
}
