package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.application.dto.ToolObservation;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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

    static final String SOURCES = "sources";
    static final String DATE = "date";
    static final String NONE = "none";
    static final String PHOTO_REQUEST = "photo-request";
    static final String DELEGATE = "delegate";
    static final Set<String> CHECKS = Set.of(SOURCES, DATE, NONE, PHOTO_REQUEST, DELEGATE);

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
    private static final String IMAGE_TOOL = "image_generate";
    /** 위임 도구의 Hermes 쪽 이름이다. Control Plane MCP 도구는 이 접두어를 단다. */
    /** 맡기기로 보는 도구다. 여러 단계 일을 나눠 맡기는 도구도 맡긴 것이다. */
    private static final Set<String> DELEGATE_TOOLS = Set.of("mcp__fos_assistant__agent_delegate", "mcp__fos_assistant__agent_delegate_steps");

    /** JavaScript 의 {@code \s} 와 같은 공백의 문자 묶음 안쪽이다. */
    private static final String SP = EvalJudge.SPACE;
    private static final String S = "[" + SP + "]";
    /** JavaScript 의 {@code .} 과 같다. Java 의 {@code .} 은 {@code \u0085} 도 줄바꿈으로 본다. */
    private static final String ANY = "[^\\n\\r\\u2028\\u2029]";
    private static final Pattern LINE_BREAK = Pattern.compile("\\r?\\n");
    /** JavaScript 의 {@code trim} 이 지우는 앞뒤 공백이다. Java 의 {@code trim} 은 줄바꿈 없는 공백과 전각 공백을 남긴다. */
    private static final Pattern EDGE_SPACE = Pattern.compile("^" + S + "+|" + S + "+\\z");
    /** 「출처」 가 든 마크다운 제목 줄이다. {@code ## 출처 목록}, {@code ### 참고 출처}, 그림 문자가 앞에 붙은 제목을 받는다. */
    private static final Pattern HASH_HEADING = Pattern.compile("^" + S + "{0,3}#{1,6}" + S + ANY + "*출처");
    /** 제목 표시 없이 「출처」 로 시작하는 줄이다. 콜론 뒤 같은 줄의 글은 절의 본문이다. */
    private static final Pattern PLAIN_HEADING = Pattern.compile("^(?:참고" + S + "*)?출처(?:" + S + "*목록)?" + S + "*(?:\\*\\*|__)?" + S
        + "*(?:[:：]" + S + "*(?:\\*\\*|__)?(" + ANY + "*)|(?:\\([^)]*\\))?" + S + "*)\\z");
    private static final Pattern LEADING_MARKS = Pattern.compile("^[" + SP + ">*_\\-•·]+");
    private static final Pattern NEXT_HEADING = Pattern.compile("^" + S + "{0,3}(?:#{1,6}" + S + "+[^" + SP + "]|(?:\\*\\*|__)[^*_]+(?:\\*\\*|__)" + S
        + "*:?" + S + "*\\z)");
    private static final Pattern URL = Pattern.compile("https?://[^" + SP + "<>()\\[\\]\"'`]+");
    /** 주소 안의 괄호 한 겹({@code …/A_(B)})까지 받는다. */
    private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[[^\\]]*\\]\\((https?://(?:[^" + SP + "()]|\\([^" + SP + "()]*\\))+)\\)");
    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[.,;:!?]+\\z");
    private static final Pattern SOURCE_HASH_HEADING = Pattern.compile("^" + S + "{0,3}#{1,6}" + S + "+출처" + S + "*[:：]?" + S + "*\\z");
    private static final Pattern SOURCE_LIST_ITEM = Pattern.compile("^" + S + "*[-*+]" + S + "+\\[([^\\]]+)\\]\\((https?://[^" + SP + "]+)\\)" + S + "*\\z");
    private static final Pattern URL_LABEL = Pattern.compile("^\\[" + S + "*https?://");
    private static final Pattern SENTENCE_END = Pattern.compile("[.?!](?=" + S + "|\\z)");
    private static final Pattern FENCED_CODE = Pattern.compile("^" + S + "{0,3}(`{3,}|~{3,})[\\s\\S]*?^" + S + "{0,3}\\1" + S + "*$", Pattern.MULTILINE);
    private static final Pattern INLINE_CODE = Pattern.compile("`[^`\\n]*`");
    private static final Pattern PARAGRAPH_BREAK = Pattern.compile("\\n" + S + "*\\n");
    /** 목록, 표, 인용, 제목과 답 안의 태그 블록(선택 카드, 정리된 결과)은 문단으로 세지 않는다. */
    private static final Pattern NOT_PARAGRAPH = Pattern.compile("^(?:[-*+]" + S + "|\\d+[.)]" + S + "|\\||>|#|<)");
    private static final Pattern SAME_URL = Pattern.compile("^(https?://[^/?]+)(" + ANY + "*)\\z", Pattern.CASE_INSENSITIVE);
    /** 보충 글을 볼 때 첫 줄 앞에서 지우는 표시다. 제목, 인용, 굵은 글, 목록 표시가 든다. */
    private static final Pattern LEAD_MARKS = Pattern.compile("^[" + SP + ">*_\\-•·#]+");
    /**
     * 마지막 답의 첫 문장이 앞 답을 가리키는 말이다(answer-quality 스펙 DECISION44). 「추가로 확인된」, 「추가 조사에서」 로 시작하거나 「앞서 제안한」, 「이전 답변」,
     * 「정정할 점」 이 든다. 2026-11-29 어려운 답변과 답변 품질 묶음의 마지막 답에서 보충 글 다섯을 모두 잡고 나머지 답은 잡지 않았다.
     */
    private static final Pattern SUPPLEMENT_LEAD = Pattern.compile("^(?:추가|더)" + S + "*(?:로는|로)?" + S + "*(?:확인|조사|검색|찾)"
        + "|앞서" + S + "*(?:제안|드린|적|정리|답|안내|추천|말씀드린|보낸|알려)"
        + "|(?:앞|이전|앞선|지난)" + S + "*(?:답|안내)"
        + "|정정할" + S + "*(?:점|것|부분)");
    /**
     * 사진이나 링크를 보내 달라고 부탁하는 말이다(스펙 tool-fallback REQ7, agent-found-image REQ6). 부탁하는 끝맺음만 받는다. 「보내 주실 필요는 없어요」 같은 부정은
     * 받지 않는다.
     */
    private static final Pattern ASKS_FOR_PHOTO = Pattern.compile(
        "(사진|이미지|링크|주소)[^\\n]{0,40}(보내|올려|첨부해|공유해|붙여) ?(주세요|주시면|주실 수|주시겠|줄래|주면|달라)");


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
     */
    static AnswerScore score(String check, List<String> answers, Instant startedAt, Map<String, LinkState> links, List<ToolObservation> tools, ZoneId zone) {
        List<String> urls = sourceLinks(answers);
        List<LinkState> states = urls.stream().map(url -> links.getOrDefault(url, LinkState.CLOSED)).toList();
        boolean passed = switch (check) {
            case NONE -> answers.stream().anyMatch(text -> text != null && !text.isBlank());
            case DATE -> answers.stream().anyMatch(text -> mentionsDate(text, startedAt, zone));
            case PHOTO_REQUEST -> drewImage(tools) || answers.stream().anyMatch(AnswerQualityJudge::asksForPhoto);
            case DELEGATE -> delegated(tools);
            default -> !urls.isEmpty();
        };
        return new AnswerScore(check, passed, urls.size(), count(states, LinkState.OPEN), count(states, LinkState.CLOSED),
            count(states, LinkState.UNKNOWN), formatCheck(answers), supplement(answers));
    }


    /** 문항 미달 코드다. 비었으면 문항이 통과다. 문항이 본 것을 채우지 못한 코드가 먼저이고 보충 글이 뒤다. */
    static List<String> failures(AnswerScore score) {
        List<String> codes = new ArrayList<>();
        if (!score.passed()) {
            codes.add(switch (score.check()) {
                case DATE -> MISSING_DATE;
                case NONE -> MISSING_ANSWER;
                case PHOTO_REQUEST -> MISSING_PHOTO_REQUEST;
                case DELEGATE -> MISSING_DELEGATE;
                default -> MISSING_SOURCE;
            });
        }
        if (Boolean.TRUE.equals(score.supplement())) {
            codes.add(SUPPLEMENT_ANSWER);
        }
        return List.copyOf(codes);
    }


    /**
     * 마지막 답이 앞 답을 가리키며 시작하는 보충 글인가(answer-quality 스펙 DECISION44). 답이 둘 이상일 때만 본다. 마지막 답의 글이 있는 첫 줄에서 앞의 표시를 지우고 첫
     * 문장만 본다.
     *
     * <p>비서가 먼저 답한 뒤 맡긴 일의 결과를 전하는 자동 turn 이 앞 답에 덧붙이는 글을 쓰면, 사용자가 마지막에 읽는 답에서 앞 답의 표와 금액 근거가 빠진다.
     */
    static boolean supplement(List<String> answers) {
        if (answers.size() < 2) {
            return false;
        }
        String first = LINE_BREAK.splitAsStream(answers.getLast())
            .map(line -> LEAD_MARKS.matcher(line).replaceFirst(""))
            .filter(line -> !jsTrim(line).isEmpty())
            .findFirst()
            .orElse("");
        Matcher end = SENTENCE_END.matcher(first);
        String sentence = end.find() ? first.substring(0, end.start()) : first;
        return SUPPLEMENT_LEAD.matcher(sentence).find();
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
        List<ItemResult> sources = withCheck.apply(SOURCES);
        // 문항이 본 것을 채웠는지로 센다. 보충 글로만 미달인 문항을 출처나 날짜 미달로 함께 세지 않는다
        int sourcePassed = (int)sources.stream().filter(AnswerQualityJudge::checkPassed).count();
        List<AnswerScore> scores = ran.stream().map(ItemResult::answer).filter(score -> score != null).toList();
        int openLinks = scores.stream().mapToInt(AnswerScore::openLinks).sum();
        int checkedLinks = openLinks + scores.stream().mapToInt(AnswerScore::closedLinks).sum();
        int unknownLinks = scores.stream().mapToInt(AnswerScore::unknownLinks).sum();
        boolean datePassed = withCheck.apply(DATE).stream().allMatch(AnswerQualityJudge::checkPassed);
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
        if (missed(withCheck.apply(PHOTO_REQUEST), MISSING_PHOTO_REQUEST)) {
            reasons.add(MISSING_PHOTO_REQUEST);
        }
        if (missed(withCheck.apply(DELEGATE), MISSING_DELEGATE)) {
            reasons.add(MISSING_DELEGATE);
        }
        if (missed(withCheck.apply(NONE), MISSING_ANSWER)) {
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
        return question.expect().check() == null ? SOURCES : question.expect().check();
    }


    /** 그 미달 코드로 끝난 문항이 있는가. 판정까지 가지 못한 문항은 미달 코드가 없어 오류로 따로 센다. */
    private static boolean missed(List<ItemResult> items, String code) {
        return items.stream().anyMatch(item -> item.status() == EvalItemStatus.FAILED && item.failures().contains(code));
    }


    /** 판정까지 갔고 문항이 본 것을 채웠는가. */
    private static boolean checkPassed(ItemResult item) {
        return item.answer() != null && item.answer().passed();
    }


    /** 답 끝의 「출처」 절에 든 주소다. 메시지마다 모아 중복을 뺀다. 절이 없으면 빈 목록이다. 절 밖의 링크는 세지 않는다. */
    static List<String> sourceLinks(List<String> answers) {
        Set<String> found = new LinkedHashSet<>();
        for (String answer : answers) {
            Section section = sourceSection(answer);
            if (section != null) {
                found.addAll(allLinks(section.body()));
            }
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


    static boolean asksForPhoto(String text) {
        return ASKS_FOR_PHOTO.matcher(text).find();
    }


    /** 그림 만들기 도구가 실패 없이 끝난 적이 있는가. 막힌 호출은 사건이 남지 않으므로 끝 사건이 있으면 그림을 만든 것이다. */
    static boolean drewImage(List<ToolObservation> tools) {
        return tools.stream().anyMatch(tool -> IMAGE_TOOL.equals(tool.toolName()) && !tool.failed());
    }


    /** 위임 도구가 실패 없이 끝난 적이 있는가. 전문 에이전트에게 맡겨야 하는 문항이 본다. */
    static boolean delegated(List<ToolObservation> tools) {
        return tools.stream().anyMatch(tool -> DELEGATE_TOOLS.contains(tool.toolName()) && !tool.failed());
    }


    /**
     * 답의 형식 참고 칸이다(answer-quality spec REQ20, DECISION30). 통과 판정에 쓰지 않는다. 메시지가 여럿이면 수는 더하고, 출처 꼴은 출처 절이 있는 메시지
     * 가운데 하나라도 어기면 어긴 것이다.
     */
    static FormatCheck formatCheck(List<String> answers) {
        List<FormatCheck> checks = answers.stream().map(AnswerQualityJudge::checkMessage).toList();
        List<Boolean> forms = checks.stream().map(FormatCheck::sourceListForm).filter(form -> form != null).toList();
        return new FormatCheck(forms.isEmpty() ? null : forms.stream().allMatch(Boolean::booleanValue),
            checks.stream().mapToInt(FormatCheck::bareUrls).sum(),
            checks.stream().mapToInt(FormatCheck::repeatedSources).sum(),
            checks.stream().mapToInt(FormatCheck::longParagraphs).sum());
    }


    /** 형식 참고 칸을 하나라도 어겼는가. */
    static boolean violatesFormat(FormatCheck check) {
        return Boolean.FALSE.equals(check.sourceListForm()) || check.bareUrls() > 0 || check.repeatedSources() > 0 || check.longParagraphs() > 0;
    }


    private static FormatCheck checkMessage(String answer) {
        Section section = sourceSection(answer);
        Boolean sourceListForm = null;
        int repeatedSources = 0;
        if (section != null) {
            List<String> items = section.lines().stream().filter(line -> !jsTrim(line).isEmpty()).toList();
            sourceListForm = SOURCE_HASH_HEADING.matcher(section.heading()).find()
                && jsTrim(section.rest()).isEmpty()
                && !items.isEmpty()
                && items.stream().allMatch(line -> {
                    Matcher item = SOURCE_LIST_ITEM.matcher(line);
                    return item.find() && !jsTrim(item.group(1)).startsWith("http://") && !jsTrim(item.group(1)).startsWith("https://");
                });
            List<String> links = allLinks(section.body()).stream().map(AnswerQualityJudge::sameUrlKey).toList();
            repeatedSources = links.size() - new LinkedHashSet<>(links).size();
        }
        String text = INLINE_CODE.matcher(FENCED_CODE.matcher(answer).replaceAll("")).replaceAll("");
        int urlTexts = 0;
        Matcher markdown = MARKDOWN_LINK.matcher(text);
        while (markdown.find()) {
            if (URL_LABEL.matcher(markdown.group()).find()) {
                urlTexts++;
            }
        }
        int bareUrls = urlTexts + (int)URL.matcher(MARKDOWN_LINK.matcher(text).replaceAll(" ")).results().count();
        int longParagraphs = 0;
        for (String block : PARAGRAPH_BREAK.split(text, -1)) {
            String trimmed = jsTrim(block);
            if (!trimmed.isEmpty() && !NOT_PARAGRAPH.matcher(trimmed).find()
                && SENTENCE_END.matcher(MARKDOWN_LINK.matcher(trimmed).replaceAll("링크")).results().count() >= 4) {
                longParagraphs++;
            }
        }
        return new FormatCheck(sourceListForm, bareUrls, repeatedSources, longParagraphs);
    }


    /** 답 끝의 「출처」 절이다. 머리 줄과 그 줄에 이어진 본문, 다음 머리 전까지의 줄이다. 절이 없으면 null 이다. */
    private static Section sourceSection(String answer) {
        String[] lines = LINE_BREAK.split(answer, -1);
        int start = -1;
        String rest = "";
        for (int index = 0; index < lines.length; index++) {
            String found = headingRest(lines[index]);
            if (found != null) {
                start = index;
                rest = found;
            }
        }
        if (start < 0) {
            return null;
        }
        List<String> body = new ArrayList<>();
        for (int index = start + 1; index < lines.length; index++) {
            if (NEXT_HEADING.matcher(lines[index]).find()) {
                break;
            }
            body.add(lines[index]);
        }
        return new Section(lines[start], rest, body);
    }


    /** 그 줄이 「출처」 절의 머리면 같은 줄에 이어진 본문(없으면 빈 글)을, 아니면 null 을 돌려준다. */
    private static String headingRest(String line) {
        if (HASH_HEADING.matcher(line).find()) {
            return "";
        }
        Matcher match = PLAIN_HEADING.matcher(LEADING_MARKS.matcher(line).replaceFirst(""));
        if (!match.find()) {
            return null;
        }
        return match.group(1) == null ? "" : match.group(1);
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


    /** 같은 주소인지 보려고 scheme 과 host 의 대소문자, 끝의 {@code /}, {@code #} 뒤를 무시한다. */
    private static String sameUrlKey(String url) {
        String withoutHash = url.split("#", -1)[0];
        Matcher match = SAME_URL.matcher(withoutHash);
        String key = match.matches() ? match.group(1).toLowerCase(Locale.ROOT) + match.group(2) : withoutHash;
        return key.replaceAll("/+\\z", "");
    }


    private static String jsTrim(String text) {
        return EDGE_SPACE.matcher(text).replaceAll("");
    }


    private static int count(List<LinkState> states, LinkState state) {
        return (int)states.stream().filter(state::equals).count();
    }


    /** 출처 절이다. {@code body} 는 머리 줄에 이어진 본문과 그 아래 줄을 이은 글이다. */
    private record Section(String heading, String rest, List<String> lines) {

        String body() {
            return String.join("\n", Stream.concat(Stream.of(rest), lines.stream()).toList());
        }
    }
}
