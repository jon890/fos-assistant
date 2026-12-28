package com.bifos.assistant.orchestration.subtask.domain;

import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 맡은 에이전트의 보고를 검사하고 가린다(docs/features/agent/multi-task-card/design.md 의 「맡은 에이전트의 결과 보고(PR2)」).
 *
 * <p>가림은 두 겹이다. 모델이 {@code sensitive} 로 표시한 칸과, 전후 값이 비밀값 규칙이나 개인 식별 값 형식에 걸린 칸은 전과 후를 버린다. 그 밖의 글은
 * 걸린 부분만 가린다(spec DECISION44, DECISION57). 이름에 계좌나 카드가 든 칸도 전과 후를 버린다. 단추 주소는 고칠 수 없으므로 {@code https} 가 아니거나 개인 식별 값, 비밀 이름 값이 있으면 그 단추를
 * 버린다. 퍼센트 인코딩을 푼 주소도 같게 본다. 주소에는 긴 글자 규칙을 쓰지 않는다. 문서 주소의 긴 id 가 걸려 정상 단추가 사라지기 때문이다.
 *
 * @param summaryMaxChars 결과 한 줄의 길이 상한. 목표를 이루지 못한 보고는 {@link #UNACHIEVED_SUMMARY_MAX_CHARS} 까지 둔다
 * @param basisMaxChars 기준 한 줄의 길이 상한
 * @param evidenceMaxChars 확인한 근거 한 줄의 길이 상한
 * @param fieldNameMaxChars 칸 이름의 길이 상한
 * @param fieldValueMaxChars 칸 전후 값의 길이 상한
 * @param waitLabelMaxChars 기다림 알약 글의 길이 상한
 * @param labelMaxChars 단추 글의 길이 상한
 * @param urlMaxChars 단추 주소의 길이 상한. 넘으면 단추를 버린다
 * @param maxFields 칸 수 상한. 넘으면 거절한다
 */
public record SubtaskReportRules(
    int summaryMaxChars, int basisMaxChars, int evidenceMaxChars, int fieldNameMaxChars, int fieldValueMaxChars, int waitLabelMaxChars,
    int labelMaxChars, int urlMaxChars, int maxFields) {


    /** 목표를 이루지 못한 보고의 결과 한 줄 상한이다. 비서는 실패한 일의 까닭을 이 글로만 받아 다른 보고보다 길게 둔다. */
    public static final int UNACHIEVED_SUMMARY_MAX_CHARS = 600;

    private static final String ELLIPSIS = "…";

    /** 이름에 이 낱말이 든 칸은 전후 값을 버린다. 붙여 쓴 계좌번호처럼 형식으로 알 수 없는 값을 모델이 표시하지 않았을 때를 막는 안전 경계다. */
    private static final List<String> SENSITIVE_NAMES = List.of("계좌", "카드");
    private static final String HTTPS = "https://";

    /** 다시 불러야 하는 까닭과 고칠 방법이다. 받아도 되면 빈 값이다. */
    public Optional<String> problem(SubtaskReport raw) {
        if (blank(raw.summary())) {
            return Optional.of("summary 에 결과 한 줄을 넣어 다시 부른다.");
        }
        if (raw.fields().size() > maxFields) {
            return Optional.of("칸을 묶어 " + maxFields + "개 안으로 다시 부른다.");
        }
        for (SubtaskReport.Field field : raw.fields()) {
            if (blank(field.name())) {
                return Optional.of("칸마다 name 을 넣어 다시 부른다.");
            }
            if (field.state() == null || !SubtaskReport.STATES.contains(field.state())) {
                return Optional.of("state 는 " + String.join(", ", SubtaskReport.STATES) + " 가운데 하나다.");
            }
        }
        return Optional.empty();
    }


    /**
     * 자르고 가린 보고다. {@link #problem} 이 빈 값인 보고에만 부른다. 목표를 이뤘으면 사이트가 막아 멈춘 것이 아니고, 막아 멈췄으면 {@code achieved} 를
     * 빠뜨렸어도 이루지 못한 것이다.
     */
    public SubtaskReport clean(SubtaskReport raw) {
        String kind = raw.kind() == null ? null : raw.kind().strip().toLowerCase(Locale.ROOT);
        boolean siteBlocked = raw.siteBlocked() && !Boolean.TRUE.equals(raw.achieved());
        Boolean achieved = siteBlocked ? Boolean.FALSE : raw.achieved();
        int summaryMax = Boolean.FALSE.equals(achieved) ? Math.max(summaryMaxChars, UNACHIEVED_SUMMARY_MAX_CHARS) : summaryMaxChars;
        return new SubtaskReport(
            kind != null && SubtaskReport.KINDS.contains(kind) ? kind : null,
            hide(raw.basis(), basisMaxChars),
            hide(raw.summary(), summaryMax),
            raw.fields().stream().map(this::field).toList(),
            link(raw.nextAction()),
            link(raw.view()),
            null,
            null,
            raw.steps(),
            achieved,
            siteBlocked,
            raw.verified(),
            hide(raw.evidence(), evidenceMaxChars));
    }


    private SubtaskReport.Field field(SubtaskReport.Field raw) {
        boolean sensitive = raw.sensitive() || namesSensitive(raw.name()) || leaks(raw.before()) || leaks(raw.after());
        return new SubtaskReport.Field(
            hide(raw.name(), fieldNameMaxChars),
            sensitive ? null : clip(trimmed(raw.before()), fieldValueMaxChars),
            sensitive ? null : clip(trimmed(raw.after()), fieldValueMaxChars),
            raw.state(),
            hide(raw.waitLabel(), waitLabelMaxChars),
            sensitive,
            stage(raw.stage()));
    }


    /** 아는 단계 종류 코드만 남긴다. 모르는 값은 저장하지 않고 그 칸은 종류 없는 단계다. */
    private static String stage(String raw) {
        String stage = raw == null ? null : raw.strip().toLowerCase(Locale.ROOT);
        return stage != null && SubtaskReport.STAGES.contains(stage) ? stage : null;
    }


    private SubtaskReport.Link link(SubtaskReport.Link raw) {
        if (raw == null || blank(raw.label()) || blank(raw.url())) {
            return null;
        }
        String url = raw.url().strip();
        boolean safe = url.regionMatches(true, 0, HTTPS, 0, HTTPS.length())
            && url.length() <= urlMaxChars
            && url.chars().noneMatch(Character::isWhitespace)
            && revealsNothing(url)
            && decoded(url).filter(SubtaskReportRules::revealsNothing).isPresent();
        return safe ? new SubtaskReport.Link(hide(raw.label(), labelMaxChars), url) : null;
    }


    private static boolean namesSensitive(String name) {
        return name != null && SENSITIVE_NAMES.stream().anyMatch(name::contains);
    }


    /** 주소에 개인 식별 값 형식이나 비밀 이름의 값이 없는가. */
    private static boolean revealsNothing(String url) {
        return !PersonalDataPatterns.found(url) && !ToolDetailRedactor.namesSecret(url);
    }


    /** 퍼센트 인코딩을 푼 주소다. 인코딩한 이메일({@code %40})도 검사하려는 것이다. 풀지 못하면 빈 값이라 단추를 버린다. */
    private static Optional<String> decoded(String url) {
        try {
            return Optional.of(URLDecoder.decode(url, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }


    /** 비밀값 규칙이나 개인 식별 값 형식에 걸리는가. */
    private static boolean leaks(String text) {
        return text != null && (PersonalDataPatterns.found(text) || !ToolDetailRedactor.redactPlain(text).equals(text));
    }


    /** 걸린 부분을 가린 뒤 자른다. 자른 뒤 가리면 반쯤 잘린 값을 알아보지 못한다. */
    private static String hide(String text, int max) {
        String value = trimmed(text);
        return value == null ? null : clip(PersonalDataPatterns.mask(ToolDetailRedactor.redactPlain(value)), max);
    }


    private static String clip(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        int end = Math.max(0, max - 1);
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end) + ELLIPSIS;
    }


    private static String trimmed(String text) {
        return blank(text) ? null : text.strip();
    }


    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }
}
