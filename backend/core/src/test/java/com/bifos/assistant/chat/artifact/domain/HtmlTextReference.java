package com.bifos.assistant.chat.artifact.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * {@link HtmlTextStream} 의 결과를 맞춰 볼 기준 구현이다. 운영의 {@link HtmlText#of} 가 흐름으로 바뀌기 전 구현을 그대로 옮겼다. 정규식과 글 전체 훑기라
 * 흐름 구현과 방식이 달라 두 구현이 같은 글을 내는지로 흐름 구현의 결함을 찾는다.
 *
 * <p>태그와 블록은 정규식 대신 원문을 앞에서부터 한 번 훑어 뺀다. 닫히지 않은 여는 표시가 많은 글에서 정규식이 표시마다 끝까지 다시 훑지 않게 하려는 것이다. 대소문자는
 * 원문에서 바로 무시하고 비교한다. 소문자로 바꾼 사본은 글자에 따라 길이가 달라져 원문 위치와 어긋난다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class HtmlTextReference {
    /** 글이 아닌 내용을 담는 태그다. 여는 태그부터 닫는 태그까지 뺀다. */
    private static final List<String> HIDDEN = List.of("script", "style", "noscript", "template");
    /** 닫히면 줄을 바꾸는 태그다. {@code br} 은 여는 태그도 줄을 바꾼다. */
    private static final Set<String> BLOCK_END = Set.of("/p", "/div", "/li", "/tr", "/h1", "/h2", "/h3", "/h4", "/h5", "/h6", "/section",
        "/article", "/table", "br", "br/");
    private static final Pattern ENTITY = Pattern.compile("&(amp|lt|gt|quot|apos|nbsp|#39);");
    private static final Map<String, String> ENTITIES = Map.of(
        "amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ", "#39", "'");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0B\\f\\r]+");


    static String of(String html) {
        Matcher entity = ENTITY.matcher(withoutMarkup(html));
        StringBuilder unescaped = new StringBuilder();
        while (entity.find()) {
            entity.appendReplacement(unescaped, Matcher.quoteReplacement(ENTITIES.get(entity.group(1))));
        }
        entity.appendTail(unescaped);
        return SPACES.matcher(unescaped).replaceAll(" ").lines()
            .map(String::strip)
            .filter(line -> !line.isEmpty())
            .collect(Collectors.joining("\n"));
    }


    /**
     * 주석, 숨길 블록, 태그를 뺀 글이다. 태그 자리는 공백, 줄을 바꾸는 태그 자리는 줄바꿈이 된다. 닫히지 않은 주석이나 숨길 블록, 태그는 그 뒤를 모두 뺀다. 글자로 쓴
     * {@code <}(예: {@code 3 < 5})는 태그가 아니라 그대로 둔다.
     */
    static String withoutMarkup(String html) {
        StringBuilder kept = new StringBuilder(html.length());
        int at = 0;
        int length = html.length();
        while (at < length) {
            int open = html.indexOf('<', at);
            if (open < 0) {
                kept.append(html, at, length);
                break;
            }
            kept.append(html, at, open);
            if (html.startsWith("<!--", open)) {
                int close = html.indexOf("-->", open + 4);
                if (close < 0) {
                    break;
                }
                kept.append(' ');
                at = close + 3;
                continue;
            }
            if (open + 1 >= length || !tagStart(html.charAt(open + 1))) {
                kept.append('<');
                at = open + 1;
                continue;
            }
            int end = html.indexOf('>', open);
            if (end < 0) {
                break;
            }
            String hidden = hiddenName(html, open + 1);
            if (hidden != null) {
                int after = closingEnd(html, end + 1, hidden);
                if (after < 0) {
                    break;
                }
                kept.append(' ');
                at = after;
                continue;
            }
            kept.append(BLOCK_END.contains(tagName(html, open + 1, end)) ? '\n' : ' ');
            at = end + 1;
        }
        return kept.toString();
    }


    private static boolean tagStart(char next) {
        return next == '/' || next == '!' || next == '?' || Character.isLetter(next);
    }


    /** 그 자리에서 시작하는 태그가 숨길 블록의 여는 태그면 그 이름이다. 이름 뒤가 공백, {@code >}, {@code /} 여야 같은 이름이다. */
    private static String hiddenName(String html, int from) {
        for (String name : HIDDEN) {
            if (html.regionMatches(true, from, name, 0, name.length()) && nameEnds(html, from + name.length())) {
                return name;
            }
        }
        return null;
    }


    /** 그 자리부터 찾은 {@code </name>} 닫는 태그의 바로 뒤 위치다. 없으면 -1 이다. 한 블록은 한 번만 앞으로 훑는다. */
    private static int closingEnd(String html, int from, String name) {
        int at = html.indexOf("</", from);
        while (at >= 0) {
            int nameAt = at + 2;
            if (html.regionMatches(true, nameAt, name, 0, name.length()) && nameEnds(html, nameAt + name.length())) {
                int end = html.indexOf('>', nameAt + name.length());
                return end < 0 ? -1 : end + 1;
            }
            at = html.indexOf("</", at + 2);
        }
        return -1;
    }


    private static boolean nameEnds(String html, int at) {
        if (at >= html.length()) {
            return true;
        }
        char next = html.charAt(at);
        return next == '>' || next == '/' || Character.isWhitespace(next);
    }


    /** 태그 이름을 ASCII 소문자로 읽는다. 닫는 태그는 앞에 {@code /} 가 붙고, 스스로 닫는 {@code br/} 은 뒤의 {@code /} 까지 붙는다. */
    private static String tagName(String html, int from, int end) {
        StringBuilder name = new StringBuilder();
        for (int at = from; at < end; at++) {
            char c = html.charAt(at);
            if (Character.isWhitespace(c)) {
                break;
            }
            name.append(c >= 'A' && c <= 'Z' ? (char)(c + ('a' - 'A')) : c);
        }
        return name.toString();
    }
}
