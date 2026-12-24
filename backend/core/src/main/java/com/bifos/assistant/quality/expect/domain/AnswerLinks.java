package com.bifos.assistant.quality.expect.domain;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 답에 든 서비스 안 주소를 찾는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AnswerLinks {

    /** JavaScript 의 {@code \\s} 와 같은 공백이다. Java 의 {@code \\s} 는 줄바꿈 없는 공백과 전각 공백을 잡지 않는다. */
    public static final String SPACE = "\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF";
    private static final Pattern MARKDOWN_TARGET = Pattern.compile("\\]\\([" + SPACE + "]*([^)" + SPACE + "]+)[" + SPACE + "]*\\)");
    /** 앞이 글자나 슬래시가 아닌 곳에서 시작하는 서비스 안 주소다. */
    private static final Pattern BARE_PATH = Pattern.compile("(?<![\\w/.:-])(/[A-Za-z][^" + SPACE + ")\\]」』\"'`<>,]*)");
    private static final Pattern ABSOLUTE = Pattern.compile("^https?://[^/" + SPACE + "]+(/[^" + SPACE + "]*)?$");
    private static final Pattern TASK_LINK = Pattern.compile("^/tasks/([0-9a-fA-F-]{36})$");
    private static final Pattern TRAILING_DOTS = Pattern.compile("[.。]+$");


    /** 마크다운 링크의 대상과 글 속의 맨 주소를 모두 본다. 전체 주소는 경로와 질의 문자열만 남긴다. */
    public static List<String> of(String answer) {
        Set<String> found = new LinkedHashSet<>();
        Matcher markdown = MARKDOWN_TARGET.matcher(answer);
        while (markdown.find()) {
            String path = normalize(markdown.group(1));
            if (path != null) {
                found.add(path);
            }
        }
        Matcher bare = BARE_PATH.matcher(MARKDOWN_TARGET.matcher(answer).replaceAll("]"));
        while (bare.find()) {
            found.add(TRAILING_DOTS.matcher(bare.group(1)).replaceAll(""));
        }
        return List.copyOf(found);
    }


    /** 답이 링크한 예약 작업의 공개 번호다. 그 지시문을 읽어 {@code instructionIncludes} 를 본다. */
    public static List<String> taskIds(String answer) {
        List<String> ids = new ArrayList<>();
        for (String link : of(answer)) {
            Matcher matcher = TASK_LINK.matcher(link);
            if (matcher.matches()) {
                ids.add(matcher.group(1));
            }
        }
        return ids;
    }


    private static String normalize(String target) {
        Matcher absolute = ABSOLUTE.matcher(target);
        if (absolute.matches()) {
            return absolute.group(1) == null ? "/" : absolute.group(1);
        }
        return target.startsWith("/") ? target : null;
    }
}
