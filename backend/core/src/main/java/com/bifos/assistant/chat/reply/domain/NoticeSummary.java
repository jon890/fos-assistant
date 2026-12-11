package com.bifos.assistant.chat.reply.domain;

import com.bifos.assistant.chat.artifact.domain.MediaPathMask;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 사람이 없는 실행의 답 끝에 모델이 쓴 알림용 요약 한 줄({@code <notice>…</notice>})을 답에서 떼어 낸다(알림 스펙 DECISION25).
 *
 * <p>예약 작업과 아침 브리핑의 지시가 답 끝에 이 표지 줄을 쓰라고 한다. Control Plane 은 그 줄을 대화에 남기지 않고 알림 본문에만 넣는다.
 * 답 끝에 다른 표지 줄({@code <resume-done/>}, 선택 카드 {@code <ask>})이 뒤따를 수 있어 맨 끝 줄만 보지 않고, 코드 블록 밖에서 줄 전체가 표지인
 * 마지막 줄을 뗀다. 코드 블록 안의 같은 모양은 예시라 건드리지 않는다. 요약은 그림 경로를 가리고 한 줄로 접어 {@link #MAX_LENGTH} 글자에서
 * 자른다. 알림 본문에 모델 답 전문을 넣지 않는 규칙(`backend/docs/data-schema.md` 의 「notification」)을 지키려는 상한이다.
 *
 * @param text 표지 줄을 뗀 답. 표지가 없으면 받은 답 그대로다
 * @param summary 요약 한 줄. 표지가 없거나 비었으면 null 이다
 */
public record NoticeSummary(String text, String summary) {

    /** 요약 한 줄의 글자 수 상한이다. 잠금 화면 알림에서 두 줄 안쪽이다. */
    public static final int MAX_LENGTH = 80;

    private static final String OPEN = "<notice>";
    private static final Pattern NOTICE = Pattern.compile("^<notice>(.*)</notice>$");
    private static final Pattern FENCE = Pattern.compile("^(`{3,}|~{3,})");
    private static final Pattern BLANKS = Pattern.compile(AnswerBlocks.SPACE + "+");


    /** 코드 블록 밖의 마지막 표지 줄을 떼어 내고 요약을 돌려준다. null 은 빈 답으로 본다. */
    public static NoticeSummary split(String answer) {
        if (answer == null || answer.isBlank()) {
            return new NoticeSummary(answer == null ? "" : answer, null);
        }
        List<String> lines = new ArrayList<>(List.of(answer.split("\n", -1)));
        int found = -1;
        String fence = null;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (fence == null && NOTICE.matcher(line).matches()) {
                found = i;
            }
            fence = nextFence(fence, line);
        }
        if (found < 0) {
            return new NoticeSummary(answer, null);
        }
        Matcher matcher = NOTICE.matcher(lines.get(found).strip());
        matcher.matches();
        lines.remove(found);
        // 뗀 줄 양쪽이 모두 빈 줄이면 빈 줄 하나를 함께 지워 문단 사이가 두 칸이 되지 않게 한다
        if (found > 0 && found < lines.size() && lines.get(found - 1).isBlank() && lines.get(found).isBlank()) {
            lines.remove(found);
        }
        return new NoticeSummary(String.join("\n", lines).stripTrailing(), shorten(matcher.group(1)));
    }


    /**
     * 흘러나오는 답 가운데 화면에 보낼 글이다. 다 온 표지 줄은 빼고, 아직 다 오지 않은 끝 줄이 표지로 시작할 수 있으면 다음 조각까지 보류한다.
     * 다 온 표지 줄은 보류된 동안 보낸 적이 없으므로, 앞서 보낸 글은 늘 이 값의 앞부분이다. 저장할 때 떼는 {@link #split} 과 같은 표지만 본다.
     *
     * @param streamed 지금까지 받은 답 조각을 이은 글
     */
    public static String visibleWhileStreaming(String streamed) {
        String[] lines = streamed.split("\n", -1);
        StringBuilder visible = new StringBuilder();
        String fence = null;
        for (int i = 0; i < lines.length - 1; i++) {
            String line = lines[i].strip();
            boolean notice = fence == null && NOTICE.matcher(line).matches();
            fence = nextFence(fence, line);
            if (!notice) {
                visible.append(lines[i]).append('\n');
            }
        }
        String tail = lines[lines.length - 1];
        String head = tail.strip();
        boolean maybeNotice = fence == null && !head.isEmpty() && (OPEN.startsWith(head) || head.startsWith(OPEN));
        return maybeNotice ? visible.toString() : visible.append(tail).toString();
    }


    /** 그 줄을 지난 뒤의 코드 블록 상태다. 블록 밖이면 null, 안이면 여는 울타리 세 글자다. */
    private static String nextFence(String fence, String line) {
        Matcher opening = FENCE.matcher(line);
        if (fence == null) {
            return opening.find() ? opening.group(1).substring(0, 3) : null;
        }
        return line.startsWith(fence) ? null : fence;
    }


    private static String shorten(String raw) {
        String line = BLANKS.matcher(MediaPathMask.strip(raw)).replaceAll(" ").strip();
        if (line.isEmpty()) {
            return null;
        }
        return line.codePointCount(0, line.length()) <= MAX_LENGTH
            ? line
            : line.substring(0, line.offsetByCodePoints(0, MAX_LENGTH - 1)) + "…";
    }
}
