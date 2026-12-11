package com.bifos.assistant.chat.reply.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 사람이 없는 실행의 답 끝에 모델이 쓴 알림용 요약 한 줄({@code <notice>…</notice>})을 답에서 떼어 낸다(알림 스펙 DECISION25).
 *
 * <p>예약 작업과 아침 브리핑의 지시가 답 맨 끝 줄에 이 표지를 쓰라고 한다. Control Plane 은 그 줄을 대화에 남기지 않고 알림 본문에만 넣는다.
 * 맨 끝의 빈 줄이 아닌 줄만 본다. 답 중간이나 코드 블록 안의 같은 모양은 예시로 보고 건드리지 않는다. 요약은 한 줄로 접고 {@link #MAX_LENGTH}
 * 글자에서 자른다. 알림 본문에 모델 답 전문을 넣지 않는 규칙(`backend/docs/data-schema.md` 의 「notification」)을 지키려는 상한이다.
 *
 * @param text 표지 줄을 뗀 답. 표지가 없으면 받은 답 그대로다
 * @param summary 요약 한 줄. 표지가 없거나 비었으면 null 이다
 */
public record NoticeSummary(String text, String summary) {

    /** 요약 한 줄의 글자 수 상한이다. 잠금 화면 알림에서 두 줄 안쪽이다. */
    public static final int MAX_LENGTH = 80;

    private static final Pattern NOTICE = Pattern.compile("^<notice>(.*)</notice>$");
    private static final Pattern BLANKS = Pattern.compile(AnswerBlocks.SPACE + "+");


    /** 답의 맨 끝 줄이 표지면 떼어 내고 요약을 돌려준다. null 은 빈 답으로 본다. */
    public static NoticeSummary split(String answer) {
        if (answer == null || answer.isBlank()) {
            return new NoticeSummary(answer == null ? "" : answer, null);
        }
        String trimmed = answer.stripTrailing();
        int lineStart = trimmed.lastIndexOf('\n') + 1;
        Matcher matcher = NOTICE.matcher(trimmed.substring(lineStart).strip());
        if (!matcher.matches()) {
            return new NoticeSummary(answer, null);
        }
        String text = trimmed.substring(0, lineStart).stripTrailing();
        return new NoticeSummary(text, shorten(matcher.group(1)));
    }


    private static String shorten(String raw) {
        String line = BLANKS.matcher(raw).replaceAll(" ").strip();
        if (line.isEmpty()) {
            return null;
        }
        return line.codePointCount(0, line.length()) <= MAX_LENGTH
            ? line
            : line.substring(0, line.offsetByCodePoints(0, MAX_LENGTH - 1)) + "…";
    }
}
