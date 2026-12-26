package com.bifos.assistant.finishedwork.domain;

import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 결과 답 본문(마크다운)의 첫 문장을 사람이 읽을 글로 자른다. 완료한 일의 맡긴 일 줄을 펼쳤을 때의 결과 한 줄과 비서가 한 일의 제목이다(todo-screen 스펙 DECISION10, DECISION25).
 *
 * <p>코드 블록과 머리글 줄은 건너뛰고, 첫 번째 글 줄에서 인용, 목록 표시와 강조, 인라인 코드, 링크 기호를 지운 뒤 마침표, 물음표, 느낌표 뒤 공백이나 줄 끝에서
 * 자른다. 소수점처럼 뒤에 공백이 없는 마침표는 자르지 않는다. {@link #LIMIT} 자를 넘으면 잘라 말줄임표를 붙인다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FirstSentence {
    /** 결과 한 줄의 최대 글자 수다. 화면 한두 줄에 들어가는 길이로 정했다. */
    public static final int LIMIT = 120;

    private static final Pattern HEADING = Pattern.compile("#{1,6}\\s");
    private static final Pattern LEAD = Pattern.compile("^(?:>\\s*|[-*+]\\s+|\\d+[.)]\\s+)+");
    private static final Pattern IMAGE_OR_LINK = Pattern.compile("!?\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern STRONG = Pattern.compile("\\*\\*|__|~~");
    private static final Pattern EMPHASIS = Pattern.compile("(^|[^\\p{L}\\p{N}])[*_]([^*_]+)[*_](?=[^\\p{L}\\p{N}]|$)");

    /** 답 앞에 붙는 대답 말이다. 뒤에 문장 부호가 있을 때만 뗀다. */
    private static final String REPLIES = "네|넵|넹|예|응|그래|그래요|좋아|좋아요|알겠어|알겠어요|알겠습니다|알았어|알았어요|오케이";


    /** @return 첫 문장. 글이 없으면 null */
    public static String of(String markdown) {
        return of(markdown, UnaryOperator.identity());
    }


    /**
     * 앞에 붙은 부르는 이름(「지수야,」, 「지수님,」)과 대답 말(「응!」)을 뗀 첫 문장이다. 이름 뒤에 문장 부호가 없으면 「지수 생일을 넣었어」 처럼 문장의 일부일 수 있어 떼지 않는다.
     *
     * @param name 사용자를 부르는 이름. 모르면 null
     * @return 첫 문장. 떼고 남는 글이 없으면 null
     */
    public static String withoutCall(String markdown, String name) {
        String words = name == null || name.isBlank() ? REPLIES : Pattern.quote(name.strip()) + "(?:아|야|이|님|씨)?|" + REPLIES;
        Pattern call = Pattern.compile("^(?:(?:" + words + ")\\s*[,.!~…]+\\s*)+");
        return of(markdown, text -> call.matcher(text).replaceFirst(""));
    }


    private static String of(String markdown, UnaryOperator<String> lead) {
        if (markdown == null) {
            return null;
        }
        boolean fence = false;
        for (String line : markdown.split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                fence = !fence;
                continue;
            }
            String plain = fence || HEADING.matcher(trimmed).lookingAt() ? "" : lead.apply(clean(trimmed));
            if (!plain.isEmpty()) {
                return cut(plain);
            }
        }
        return null;
    }


    private static String clean(String line) {
        String text = LEAD.matcher(line).replaceFirst("");
        text = IMAGE_OR_LINK.matcher(text).replaceAll("$1");
        text = STRONG.matcher(text).replaceAll("");
        text = EMPHASIS.matcher(text).replaceAll("$1$2");
        return text.replace("`", "").strip();
    }


    private static String cut(String text) {
        int end = text.length();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean last = i + 1 == text.length();
            if (c == '。' || (c == '.' || c == '?' || c == '!') && (last || Character.isWhitespace(text.charAt(i + 1)))) {
                end = i + 1;
                break;
            }
        }
        return clip(text.substring(0, end).strip());
    }


    /** 한도를 넘으면 말줄임표를 붙여 자른다. 이모지를 반으로 자르지 않게 코드 포인트로 센다. */
    static String clip(String text) {
        return text.codePointCount(0, text.length()) <= LIMIT ? text
            : text.substring(0, text.offsetByCodePoints(0, LIMIT)).stripTrailing() + "…";
    }
}
