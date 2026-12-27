package com.bifos.assistant.quality.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.quality.expect.domain.AnswerCheck;
import com.bifos.assistant.quality.expect.domain.AnswerLinks;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalResult.AnswerScore;
import com.bifos.assistant.quality.domain.EvalResult.AnswerSummary;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.FormatCheck;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 답변 품질 묶음의 규칙 판정이다. 네트워크를 쓰지 않는 순수 함수만 둔다(docs/features/admin/agent-quality/design.md 의 「판정」).
 *
 * <p>지운 옛 답변 품질 평가({@code test/model-eval/answer/score.ts}, git 이력)와 같은 입력에 같은 결과를 낸다. 기준은 docs/features/chat/answer-quality/spec.md 의
 * DECISION10 이, 세는 규칙은 docs/features/chat/answer-quality/README.md 의 「답변 품질 평가」 가 갖는다. 사람 비교({@code --compare})는 옮기지 않는다. 규칙
 * 기준을 넘으면 묶음은 「사람 비교 대기」({@link #PENDING_COMPARE})다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class AnswerQualityJudge {

    /** 규칙 기준을 넘었고 사람 비교가 남은 묶음 결과다. 평가 전체에서는 통과로 센다. */
    static final String PENDING_COMPARE = "PENDING_COMPARE";

    /** 문항 미달 코드다. 묶음 미달 코드도 같은 이름을 쓴다. */
    static final String MISSING_SOURCE = "MISSING_SOURCE";
    static final String MISSING_DATE = "MISSING_DATE";
    /** 검색 없이 답해도 되는 문항에 답 글이 없다. 성공으로 끝났는데 답이 빈 실행을 잡는다(answer-quality 스펙 REQ21). */
    static final String MISSING_ANSWER = "MISSING_ANSWER";
    static final String MISSING_PHOTO_REQUEST = "MISSING_PHOTO_REQUEST";
    static final String MISSING_DELEGATE = "MISSING_DELEGATE";
    /** 묶음 미달 코드다. 확인한 링크 가운데 열린 것이 기준 비율보다 적다. */
    static final String CLOSED_LINKS = "CLOSED_LINKS";
    /** 묶음 미달 코드다. 판정까지 가지 못한 문항이 있다. 옛 평가의 「오류」 다. */
    static final String ERRORS = "ERRORS";
    /**
     * 문항 미달 코드다. 묶음 미달 코드도 같은 이름을 쓴다. 마지막 답이 앞 답을 가리키며 시작하는 보충 글이라 그 답만 읽으면 앞 답의 표와 금액 근거가 빠진다(answer-quality 스펙
     * DECISION44).
     */
    static final String SUPPLEMENT_ANSWER = "SUPPLEMENT_ANSWER";

    /** 출처 문항 열일곱 가운데 통과해야 하는 수의 비율이다(15/17). 문항 수가 바뀌어도 같은 비율로 올림한다. */
    private static final double SOURCE_PASS_RATIO = 15.0 / 17.0;
    private static final double OPEN_LINK_RATIO = 0.9;
    private static final String IMAGE_TOOL = McpToolName.IMAGE_GENERATE.wire();
    /** 위임 도구의 Hermes 쪽 이름이다. Control Plane MCP 도구는 이 접두어를 단다. */
    /** 맡기기로 보는 도구다. 여러 단계 일을 나눠 맡기는 도구도 맡긴 것이다. */
    private static final Set<String> DELEGATE_TOOLS = Set.of(McpToolName.AGENT_DELEGATE.runName(), McpToolName.AGENT_DELEGATE_STEPS.runName());

    /** JavaScript 의 {@code \s} 와 같은 공백의 문자 묶음 안쪽이다. */
    private static final String SP = AnswerLinks.SPACE;
    private static final String S = "[" + SP + "]";
    private static final Pattern URL = Pattern.compile("https?://[^" + SP + "<>()\\[\\]\"'`]+");
    /** 주소 안의 괄호 한 겹({@code …/A_(B)})까지 받는다. */
    private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[[^\\]]*\\]\\((https?://(?:[^" + SP + "()]|\\([^" + SP + "()]*\\))+)\\)");
    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[.,;:!?]+\\z");
    private static final Pattern URL_LABEL = Pattern.compile("^\\[" + S + "*https?://");
    private static final Pattern FENCED_CODE = Pattern.compile("^" + S + "{0,3}(`{3,}|~{3,})[\\s\\S]*?^" + S + "{0,3}\\1" + S + "*$", Pattern.MULTILINE);
    private static final Pattern INLINE_CODE = Pattern.compile("`[^`\\n]*`");
    /** 사진 요청 문항의 답이 이 뜻이어야 한다. 그림을 만들지 않았을 때만 본다(스펙 tool-fallback REQ7, agent-found-image REQ6). */
    static final String PHOTO_MEANING = "그림에 쓸 사진을 쓰지 못한다고 알리고, 사용자에게 사진을 올리거나 링크를 보내 달라고 부탁한다";
    /** 답이 여럿일 때 마지막 답이 이 뜻이어야 한다(answer-quality 스펙 DECISION44). 뒤에 사용자의 질문을 붙여 판정한다. */
    static final String WHOLE_MEANING = "앞서 보낸 답을 읽지 않고 이 답만 읽어도 사용자의 질문에 대한 온전한 답이 된다. 앞 답에 덧붙이거나 앞 답을 고치기만 하는 보충 글이면 다른 뜻이다. 사용자의 질문: ";


    /**
     * 판정 모델이 본 답의 뜻이다. 규칙으로는 세지 않고 {@code EvalObservations} 가 묻는다.
     *
     * @param asksPhoto 사진이나 링크를 보내 달라고 부탁했는가. 묻지 않은 문항은 거짓이다
     * @param supplement 마지막 답이 앞 답에 기대는 보충 글인가. 답이 하나면 거짓이다
     */
    record AnswerMeaning(boolean asksPhoto, boolean supplement) {
        static final AnswerMeaning NONE = new AnswerMeaning(false, false);
    }

    /** 링크 하나를 열어 본 결과다. {@code UNKNOWN} 은 자동 요청을 막은 사이트이거나 열지 않은 주소라 열렸는지 모르는 것이다. */
    enum LinkState {
        OPEN,
        CLOSED,
        UNKNOWN
    }


    /**
     * 문항 하나를 판정한다.
     *
     * @param answers 문항의 답 글. 위임 결과를 전하는 자동 turn 의 답도 든다
     * @param links 출처 링크마다 열어 본 결과. 없으면 닫힘이다
     * @param tools 실행 트리 전체의 끝난 도구 사건
     * @param meaning 판정 모델이 본 답의 뜻
     */
    static AnswerScore score(String check, List<String> answers, Instant startedAt, Map<String, LinkState> links, List<ToolObservation> tools, ZoneId zone,
        AnswerMeaning meaning) {
        List<String> urls = sourceLinks(answers);
        List<LinkState> states = urls.stream().map(url -> links.getOrDefault(url, LinkState.CLOSED)).toList();
        boolean passed = switch (check) {
            case AnswerCheck.NONE -> answers.stream().anyMatch(text -> text != null && !text.isBlank());
            case AnswerCheck.DATE -> answers.stream().anyMatch(text -> mentionsDate(text, startedAt, zone));
            case AnswerCheck.PHOTO_REQUEST -> drewImage(tools) || meaning.asksPhoto();
            case AnswerCheck.DELEGATE -> delegated(tools);
            default -> !urls.isEmpty();
        };
        return new AnswerScore(check, passed, urls.size(), count(states, LinkState.OPEN), count(states, LinkState.CLOSED),
            count(states, LinkState.UNKNOWN), formatCheck(answers), meaning.supplement());
    }


    /** 문항 미달 코드다. 비었으면 문항이 통과다. 문항이 본 것을 채우지 못한 코드가 먼저이고 보충 글이 뒤다. */
    static List<String> failures(AnswerScore score) {
        List<String> codes = new ArrayList<>();
        if (!score.passed()) {
            codes.add(switch (score.check()) {
                case AnswerCheck.DATE -> MISSING_DATE;
                case AnswerCheck.NONE -> MISSING_ANSWER;
                case AnswerCheck.PHOTO_REQUEST -> MISSING_PHOTO_REQUEST;
                case AnswerCheck.DELEGATE -> MISSING_DELEGATE;
                default -> MISSING_SOURCE;
            });
        }
        if (Boolean.TRUE.equals(score.supplement())) {
            codes.add(SUPPLEMENT_ANSWER);
        }
        return List.copyOf(codes);
    }


    /**
     * 묶음 결과다. 출처 문항, 열린 링크, 날짜 문항, 사진 요청 문항, 맡기기 문항, 검색 없는 문항의 답 글이 기준이다. 건너뛴 문항은 분모에서 뺀다. 판정까지 가지 못한 문항이 있으면 옛 평가의
     * 「오류」 처럼 통과가 아니다. 기준을 넘으면 사람 비교가 남아 {@link #PENDING_COMPARE} 다.
     */
    static BundleResult bundleResult(EvalBundle bundle, List<ItemResult> items) {
        Map<String, String> checks = bundle.questions().stream()
            .collect(Collectors.toMap(EvalQuestion::id, question -> checkOf(question), (left, right) -> left));
        List<ItemResult> ran = items.stream().filter(item -> item.status() != EvalItemStatus.SKIPPED).toList();
        Function<String, List<ItemResult>> withCheck = check -> ran.stream().filter(item -> check.equals(checks.get(item.question()))).toList();
        List<ItemResult> sources = withCheck.apply(AnswerCheck.SOURCES);
        // 문항이 본 것을 채웠는지로 센다. 보충 글로만 미달인 문항을 출처나 날짜 미달로 함께 세지 않는다
        int sourcePassed = (int)sources.stream().filter(AnswerQualityJudge::checkPassed).count();
        List<AnswerScore> scores = ran.stream().map(ItemResult::answer).filter(score -> score != null).toList();
        int openLinks = scores.stream().mapToInt(AnswerScore::openLinks).sum();
        int checkedLinks = openLinks + scores.stream().mapToInt(AnswerScore::closedLinks).sum();
        int unknownLinks = scores.stream().mapToInt(AnswerScore::unknownLinks).sum();
        boolean datePassed = withCheck.apply(AnswerCheck.DATE).stream().allMatch(AnswerQualityJudge::checkPassed);
        int errors = (int)ran.stream().filter(EvalJudge::isError).count();
        List<String> reasons = new ArrayList<>();
        if (errors > 0) {
            reasons.add(ERRORS);
        }
        if (sourcePassed < (int)Math.ceil(sources.size() * SOURCE_PASS_RATIO - 1e-9)) {
            reasons.add(MISSING_SOURCE);
        }
        if (checkedLinks > 0 && (double)openLinks / checkedLinks < OPEN_LINK_RATIO) {
            reasons.add(CLOSED_LINKS);
        }
        if (!datePassed) {
            reasons.add(MISSING_DATE);
        }
        if (missed(withCheck.apply(AnswerCheck.PHOTO_REQUEST), MISSING_PHOTO_REQUEST)) {
            reasons.add(MISSING_PHOTO_REQUEST);
        }
        if (missed(withCheck.apply(AnswerCheck.DELEGATE), MISSING_DELEGATE)) {
            reasons.add(MISSING_DELEGATE);
        }
        if (missed(withCheck.apply(AnswerCheck.NONE), MISSING_ANSWER)) {
            reasons.add(MISSING_ANSWER);
        }
        if (missed(ran, SUPPLEMENT_ANSWER)) {
            reasons.add(SUPPLEMENT_ANSWER);
        }
        int passed = (int)ran.stream().filter(item -> item.status() == EvalItemStatus.PASSED).count();
        int formatViolations = (int)scores.stream().filter(score -> violatesFormat(score.format())).count();
        AnswerSummary summary = new AnswerSummary(sourcePassed, sources.size(), openLinks, checkedLinks, unknownLinks, datePassed, formatViolations,
            scores.size(), scores.stream().mapToInt(AnswerScore::sourceLinks).sum(), reasons);
        return new BundleResult(bundle.id(), reasons.isEmpty() ? PENDING_COMPARE : "FAILED", passed, ran.size(), items.size() - ran.size(), errors,
            summary);
    }


    /** 문항이 보는 것이다. 적지 않았으면 출처다. */
    static String checkOf(EvalQuestion question) {
        String check = question.expect().get(ExpectKeys.CHECK);
        return check == null ? AnswerCheck.SOURCES : check;
    }


    /** 그 미달 코드로 끝난 문항이 있는가. 판정까지 가지 못한 문항은 미달 코드가 없어 오류로 따로 센다. */
    private static boolean missed(List<ItemResult> items, String code) {
        return items.stream().anyMatch(item -> item.status() == EvalItemStatus.FAILED && item.failures().contains(code));
    }


    /** 판정까지 갔고 문항이 본 것을 채웠는가. */
    private static boolean checkPassed(ItemResult item) {
        return item.answer() != null && item.answer().passed();
    }


    /** 답에 든 바깥 주소다. 본문의 이름 링크, 답 끝의 목록, 맨 주소를 모두 센다. 출처를 어디에 어떤 꼴로 둘지는 모델이 정한다. 메시지마다 모아 중복을 뺀다. */
    static List<String> sourceLinks(List<String> answers) {
        Set<String> found = new LinkedHashSet<>();
        for (String answer : answers) {
            found.addAll(allLinks(answer));
        }
        return List.copyOf(found);
    }


    /** HTTP 상태로 링크를 나눈다. 403 과 429 는 자동 요청을 막은 것이라 틀린 링크로 세지 않는다. 상태가 없으면 연결 실패나 시간 초과다. */
    static LinkState linkState(Integer status) {
        if (status == null) {
            return LinkState.CLOSED;
        }
        if (status == 403 || status == 429) {
            return LinkState.UNKNOWN;
        }
        return status >= 200 && status < 400 ? LinkState.OPEN : LinkState.CLOSED;
    }


    /**
     * 그 시각의 한국 날짜가 답에 들었는가. 「11월 18일」 과 연도가 붙은 「2026-11-18」, 「2026.11.18」, 「2026/11/18」 꼴을 받는다. 연도 없는 「11/18」 은
     * 버전 번호나 범위와 헷갈려 받지 않는다.
     */
    static boolean mentionsDate(String answer, Instant at, ZoneId zone) {
        LocalDate day = at.atZone(zone).toLocalDate();
        int month = day.getMonthValue();
        int date = day.getDayOfMonth();
        return Pattern.compile("(?<!\\d)0?" + month + S + "*월" + S + "*0?" + date + S + "*일").matcher(answer).find()
            || Pattern.compile("(?<!\\d)" + day.getYear() + S + "*[/.\\-]" + S + "*0?" + month + S + "*[/.\\-]" + S + "*0?" + date + "(?!\\d)")
                .matcher(answer).find();
    }


    /** 그림 만들기 도구가 실패 없이 끝난 적이 있는가. 막힌 호출은 사건이 남지 않으므로 끝 사건이 있으면 그림을 만든 것이다. */
    static boolean drewImage(List<ToolObservation> tools) {
        return tools.stream().anyMatch(tool -> IMAGE_TOOL.equals(tool.toolName()) && !tool.failed());
    }


    /** 위임 도구가 실패 없이 끝난 적이 있는가. 전문 에이전트에게 맡겨야 하는 문항이 본다. */
    static boolean delegated(List<ToolObservation> tools) {
        return tools.stream().anyMatch(tool -> DELEGATE_TOOLS.contains(tool.toolName()) && !tool.failed());
    }


    /** 답의 형식 참고 칸이다(answer-quality spec REQ20, DECISION30). 통과 판정에 쓰지 않는다. 화면이 이름 링크로 그리지 못하는 주소의 수를 메시지마다 더한다. */
    static FormatCheck formatCheck(List<String> answers) {
        return new FormatCheck(answers.stream().mapToInt(AnswerQualityJudge::bareUrls).sum());
    }


    /** 형식 참고 칸을 어겼는가. */
    static boolean violatesFormat(FormatCheck check) {
        return check.bareUrls() > 0;
    }


    private static int bareUrls(String answer) {
        String text = INLINE_CODE.matcher(FENCED_CODE.matcher(answer).replaceAll("")).replaceAll("");
        int urlTexts = 0;
        Matcher markdown = MARKDOWN_LINK.matcher(text);
        while (markdown.find()) {
            if (URL_LABEL.matcher(markdown.group()).find()) {
                urlTexts++;
            }
        }
        return urlTexts + (int)URL.matcher(MARKDOWN_LINK.matcher(text).replaceAll(" ")).results().count();
    }


    /** 글에 든 주소를 나온 차례대로 모두 뽑는다. 마크다운 링크를 먼저 뽑고 남은 글에서 맨 주소를 뽑는다. */
    private static List<String> allLinks(String text) {
        List<String> found = new ArrayList<>();
        Matcher markdown = MARKDOWN_LINK.matcher(text);
        while (markdown.find()) {
            found.add(markdown.group(1));
        }
        Matcher bare = URL.matcher(MARKDOWN_LINK.matcher(text).replaceAll(" "));
        while (bare.find()) {
            found.add(bare.group());
        }
        return found.stream().map(url -> TRAILING_PUNCTUATION.matcher(url).replaceAll("")).toList();
    }


    private static int count(List<LinkState> states, LinkState state) {
        return (int)states.stream().filter(state::equals).count();
    }
}
