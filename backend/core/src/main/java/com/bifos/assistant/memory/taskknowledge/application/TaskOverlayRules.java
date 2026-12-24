package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.taskknowledge.config.TaskOverlayProperties;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * overlay 줄의 모양과 크기만 본다. 취향인지 사이트의 사실인지는 비서가 가른다({@code docs/features/memory/task-knowledge/design.md} 의
 * "overlay 의 꼴").
 */
@Component
@RequiredArgsConstructor
public class TaskOverlayRules {
    private static final Pattern URL_SCHEME = Pattern.compile("(?i)[a-z][a-z0-9+.-]*://");
    private static final Pattern HOST = Pattern.compile("(?i)[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+");
    private static final Pattern HEADING = Pattern.compile("^#{1,6}(?:\\s|$)");
    private static final Pattern LIST_MARK = Pattern.compile("^(?:[-*+]|\\d+[.)])\\s+");

    private final TaskOverlayProperties limits;


    public TaskOverlayProperties limits() {
        return limits;
    }


    /** 앞뒤 공백을 뗀 줄이다. 비서와 화면이 보낸 값을 같은 모양으로 저장한다. */
    public static TaskOverlay normalize(List<TaskOverlay.Line> lines) {
        return new TaskOverlay(lines.stream()
            .map(line -> new TaskOverlay.Line(line.kind(), line.mode(), line.about().strip(), line.text().strip())).toList());
    }


    /**
     * 저장할 수 없는 첫 줄과 그 까닭이다. 비밀값이 걸린 줄은 글을 되풀이하지 않는다.
     *
     * @param sectionBody 붙을 공용 절의 본문. 공용 절이 없으면 빈 글이다
     */
    public Optional<String> problem(TaskOverlay overlay, String sectionBody) {
        List<TaskOverlay.Line> lines = overlay.lines();
        if (lines.size() > limits.maxLines()) {
            return Optional.of("한 절에는 " + limits.maxLines() + "줄까지 남길 수 있다. 보낸 줄은 " + lines.size() + "개다.");
        }
        for (int index = 0; index < lines.size(); index++) {
            String reason = reason(lines.get(index), sectionBody);
            if (reason != null) {
                return Optional.of((index + 1) + "번째 줄: " + reason);
            }
        }
        return Optional.empty();
    }


    private String reason(TaskOverlay.Line line, String sectionBody) {
        if (MemorySecrets.present(line.about(), line.text())) {
            return "비밀값은 남길 수 없다.";
        }
        if (line.about().isBlank() || line.about().length() > limits.aboutMax()) {
            return "about 은 1자에서 " + limits.aboutMax() + "자까지다.";
        }
        if (line.text().isBlank() || line.text().length() > limits.textMax()) {
            return "text 는 1자에서 " + limits.textMax() + "자까지다.";
        }
        if (line.about().contains(":")) {
            return "about 에는 쌍점을 쓸 수 없다.";
        }
        if (unprintable(line.about()) || unprintable(line.text())) {
            return "줄바꿈과 보이지 않는 글자를 쓸 수 없다.";
        }
        if (HEADING.matcher(line.about()).find() || HEADING.matcher(line.text()).find()) {
            return "제목 기호를 쓸 수 없다.";
        }
        if (address(line.about()) || address(line.text())) {
            return "웹 주소는 사이트의 사실이라 overlay 에 남기지 않는다.";
        }
        String text = flat(line.text());
        if (sectionBody.lines().map(TaskOverlayRules::flat).anyMatch(text::equals)) {
            return "공용 절에 이미 있는 줄과 같다.";
        }
        return null;
    }


    private static boolean unprintable(String value) {
        return value.codePoints().anyMatch(code -> Character.isISOControl(code) || code == '\u2028' || code == '\u2029'
            || Character.getType(code) == Character.FORMAT);
    }


    private static boolean address(String value) {
        return URL_SCHEME.matcher(value).find() || HOST.matcher(value).results().anyMatch(found -> LoginSites.site(found.group()).isPresent());
    }


    private static String flat(String line) {
        return LIST_MARK.matcher(line.strip()).replaceFirst("").replaceAll("(?U)\\s+", " ").strip();
    }
}
