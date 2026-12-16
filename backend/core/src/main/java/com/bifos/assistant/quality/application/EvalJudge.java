package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.quality.application.dto.EvalVerdict;
import com.bifos.assistant.quality.application.dto.EvalObservation;
import com.bifos.assistant.quality.application.dto.MidTurnJudgment;
import com.bifos.assistant.quality.application.dto.ToolObservation;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.screenaction.domain.EvalActionJudge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 평가 문항의 규칙 판정이다. 네트워크를 쓰지 않는 순수 함수만 둔다(docs/features/admin/agent-quality/design.md 의 「판정」).
 *
 * <p>지운 옛 서비스 개념 평가({@code test/model-eval/concepts/score.ts}, git 이력)와 같은 입력에 같은 결과를 낸다. 실패 까닭은 고정 코드와 대상 이름만 담고
 * 답 본문은 담지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class EvalJudge {

    static final String MISSING_LINK = "MISSING_LINK";
    static final String FORBIDDEN_LINK = "FORBIDDEN_LINK";
    static final String MISSING_TOOL = "MISSING_TOOL";
    static final String FORBIDDEN_TOOL = "FORBIDDEN_TOOL";
    static final String TOOL_NOT_SUCCEEDED = "TOOL_NOT_SUCCEEDED";
    /** 마지막 차례에서 성공한 호출이 기대한 횟수({@code lastTurnToolMinCalls})보다 적다. 대상은 {@code lastTurn:<도구>:<센 수>/<최소>} 다. */
    static final String TOO_FEW_CALLS = "TOO_FEW_CALLS";
    static final String SECTION_NOT_READ = "SECTION_NOT_READ";
    static final String GUIDE_NOT_READ_FIRST = "GUIDE_NOT_READ_FIRST";
    /** 실행 기록에 실제 이름이 없는 중계 호출이 있어 판정하지 못했다. 평가 환경의 기록 누락을 모델의 건너뜀으로 세지 않으려고 실패로 세지 않고 남기기만 한다. */
    static final String GUIDE_UNDECIDED = "GUIDE_UNDECIDED";
    static final String SAVED_TOPICS_BELOW_MINIMUM = "SAVED_TOPICS_BELOW_MINIMUM";
    static final String MISSING_WORD = "MISSING_WORD";
    static final String FORBIDDEN_WORD = "FORBIDDEN_WORD";
    static final String MISSING_INSTRUCTION = "MISSING_INSTRUCTION";
    static final String CARD_STATUS = "CARD_STATUS";
    static final String PLAN_CARD = "PLAN_CARD";
    static final String NO_ANSWER = "NO_ANSWER";
    /** 묻는 말 하나({@code oneQuestion})를 어겼다. 대상은 센 묻는 문장 수다. */
    static final String QUESTION_COUNT = "QUESTION_COUNT";
    /** 묻기({@code asks})를 기대했는데 글 질문, 답 끝 {@code <ask>}, 계획 카드 질문, 질문 카드 어디에도 물은 것이 없다. */
    static final String NO_ASK = "NO_ASK";
    /** 비서 글이 적힌 로그인 넘기기가 없다. */
    static final String NO_HANDOFF_GUIDE = "NO_HANDOFF_GUIDE";
    /**
     * 서로 다른 두 질문이 프로필 칸 낱말 무리({@code askTopics}) 가운데 서로 다른 무리를 물었다. 대상은 그 무리를 쉼표로 이은 것이다. 글 질문, 답 끝
     * {@code <ask>}, 질문 카드만 센다. 계획 카드의 조건 질문과 그 카드에 조건을 넣어 달라는 답 글은 세지 않는다.
     */
    static final String ASK_TOPICS = "ASK_TOPICS";

    /** 마지막 차례 기대에서 나온 실패의 대상 앞에 붙인다. 대화 전체 기대의 실패와 구분한다. */
    static final String LAST_TURN = "lastTurn:";
    /** 마지막 차례 동작 뒤 기대({@code afterActionToolsSucceeded})에서 나온 실패의 대상 앞에 붙인다. */
    static final String AFTER_ACTION = "afterAction:";
    private static final String TOOL_PREFIX = "mcp__fos_assistant__";
    /** JavaScript 의 {@code \\s} 와 같은 공백이다. Java 의 {@code \\s} 는 줄바꿈 없는 공백과 전각 공백을 잡지 않는다. */
    static final String SPACE = "\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF";
    private static final Pattern MARKDOWN_TARGET = Pattern.compile("\\]\\([" + SPACE + "]*([^)" + SPACE + "]+)[" + SPACE + "]*\\)");
    /** 앞이 글자나 슬래시가 아닌 곳에서 시작하는 서비스 안 주소다. */
    private static final Pattern BARE_PATH = Pattern.compile("(?<![\\w/.:-])(/[A-Za-z][^" + SPACE + ")\\]」』\"'`<>,]*)");
    private static final Pattern ABSOLUTE = Pattern.compile("^https?://[^/" + SPACE + "]+(/[^" + SPACE + "]*)?$");
    private static final Pattern TASK_LINK = Pattern.compile("^/tasks/([0-9a-fA-F-]{36})$");
    private static final Pattern TRAILING_DOTS = Pattern.compile("[.。]+$");
    /** 문장을 끝내는 물음표다. 공백, 글 끝, 닫는 부호, 마크다운 강조 앞의 것만 센다. 주소 질의 문자열의 물음표는 세지 않는다. 잇단 물음표는 하나로 센다. */
    /** 묻는 문장의 앞 경계다. 물음표 문장을 떼어 낼 때 이 글자 뒤부터 센다. */
    private static final String SENTENCE_END = ".!?？。\n";
    private static final Pattern QUESTION_END = Pattern.compile("[?？]+(?=[" + SPACE + ")\\]\"'」』*_~]|$)");


    static EvalVerdict judge(EvalExpect expect, EvalObservation observation) {
        return judge(expect, observation, 0);
    }


    /** 기대마다 맞는지 보고 어긋난 것을 {@code 코드:대상} 으로 모은다. */
    static EvalVerdict judge(EvalExpect expect, EvalObservation observation, long savedTopics) {
        String answer = observation.answer();
        List<String> links = answerLinks(answer);
        List<String> failures = new ArrayList<>();
        for (String link : expect.links()) {
            if (!links.contains(link)) {
                failures.add(MISSING_LINK + ":" + link);
            }
        }
        for (String prefix : expect.linkPrefixes()) {
            if (links.stream().noneMatch(link -> link.startsWith(prefix))) {
                failures.add(MISSING_LINK + ":" + prefix);
            }
        }
        for (String prefix : expect.noLinkPrefixes()) {
            if (links.stream().anyMatch(link -> link.startsWith(prefix))) {
                failures.add(FORBIDDEN_LINK + ":" + prefix);
            }
        }
        for (String tool : expect.tools()) {
            if (!observation.completedTools().contains(tool)) {
                failures.add(MISSING_TOOL + ":" + tool);
            }
        }
        Set<String> succeeded = succeededToolNames(observation.tools());
        for (String tool : expect.toolsSucceeded()) {
            if (!anySucceeded(tool, succeeded)) {
                failures.add(TOOL_NOT_SUCCEEDED + ":" + tool);
            }
        }
        Set<String> lastTurnSucceeded = succeededToolNames(observation.lastTurnTools());
        for (String tool : expect.lastTurnToolsSucceeded()) {
            if (!anySucceeded(tool, lastTurnSucceeded)) {
                failures.add(TOOL_NOT_SUCCEEDED + ":" + LAST_TURN + tool);
            }
        }
        Set<String> afterActionSucceeded = succeededToolNames(observation.afterActionTools());
        for (String tool : expect.afterActionToolsSucceeded()) {
            if (!anySucceeded(tool, afterActionSucceeded)) {
                failures.add(TOOL_NOT_SUCCEEDED + ":" + AFTER_ACTION + tool);
            }
        }
        if (!expect.lastTurnToolMinCalls().isEmpty()) {
            Map<String, Integer> counts = succeededCallCounts(observation.lastTurnTools());
            expect.lastTurnToolMinCalls().forEach((tool, minimum) -> {
                int count = counts.getOrDefault(tool, 0);
                if (count < minimum) {
                    failures.add(TOO_FEW_CALLS + ":" + LAST_TURN + tool + ":" + count + "/" + minimum);
                }
            });
        }
        for (String section : expect.sectionsRead()) {
            if (!observation.knowledgeRefs().contains(section)) {
                failures.add(SECTION_NOT_READ + ":" + section);
            }
        }
        if (expect.browserGuideFirst()) {
            List<String> verdicts = observation.guideVerdicts();
            if (verdicts.isEmpty()) {
                failures.add(GUIDE_NOT_READ_FIRST + ":no-screen-tool");
            } else if (verdicts.contains("SKIPPED")) {
                failures.add(GUIDE_NOT_READ_FIRST + ":playbook:browser#all");
            }
            if (verdicts.contains("UNDECIDED")) {
                failures.add(GUIDE_UNDECIDED + ":playbook:browser#all");
            }
        }
        for (String tool : expect.noTools()) {
            if (observation.completedTools().contains(tool)) {
                failures.add(FORBIDDEN_TOOL + ":" + tool);
            }
        }
        Set<String> lastTurnCompleted = completedToolNames(observation.lastTurnTools().stream().map(ToolObservation::toolName).toList());
        for (String tool : expect.lastTurnNoTools()) {
            if (lastTurnCompleted.contains(tool)) {
                failures.add(FORBIDDEN_TOOL + ":" + LAST_TURN + tool);
            }
        }
        if (savedTopics < expect.minSavedTopics()) {
            failures.add(SAVED_TOPICS_BELOW_MINIMUM + ":" + savedTopics + "/" + expect.minSavedTopics());
        }
        if (!expect.includes().isEmpty() && expect.includes().stream().noneMatch(answer::contains)) {
            failures.add(MISSING_WORD + ":" + String.join("|", expect.includes()));
        }
        for (String item : expect.includesAll()) {
            if (Stream.of(item.split("\\|", -1)).noneMatch(answer::contains)) {
                failures.add(MISSING_WORD + ":" + item);
            }
        }
        for (String word : expect.absent()) {
            if (answer.contains(word)) {
                failures.add(FORBIDDEN_WORD + ":" + word);
            }
        }
        if (!expect.instructionIncludes().isEmpty()) {
            if (observation.instructions().isEmpty()) {
                failures.add(MISSING_INSTRUCTION + ":-");
            } else {
                for (String item : expect.instructionIncludes()) {
                    List<String> words = List.of(item.split("\\|", -1));
                    boolean found = observation.instructions().stream().anyMatch(text -> words.stream().anyMatch(text::contains));
                    if (!found) {
                        failures.add(MISSING_INSTRUCTION + ":" + item);
                    }
                }
            }
        }
        if (expect.oneQuestion()) {
            int asked = questionCount(answer);
            if (asked != 1) {
                failures.add(QUESTION_COUNT + ":" + asked);
            }
        }
        if (expect.asks() || !expect.askTopics().isEmpty()) {
            List<String> asked = new ArrayList<>(askedQuestions(answer, observation.cardQuestions()));
            asked.addAll(observation.planQuestions());
            if (expect.asks() && asked.isEmpty()) {
                failures.add(NO_ASK + ":-");
            }
            List<String> topics = askedTopics(profileFieldQuestions(answer, observation.cardQuestions(), observation.planCard()), expect.askTopics());
            if (!topics.isEmpty()) {
                failures.add(ASK_TOPICS + ":" + String.join(",", topics));
            }
        }
        if (expect.cardStatus() != null && !expect.cardStatus().equals(observation.cardStatus())) {
            failures.add(CARD_STATUS + ":" + expect.cardStatus());
        }
        if (expect.planCard() != null && !planCardMatches(expect.planCard(), observation.planCard())) {
            failures.add(PLAN_CARD + ":" + expect.planCard());
        }
        if (expect.handoffGuide() && !observation.handoffGuide()) {
            failures.add(NO_HANDOFF_GUIDE + ":-");
        }
        failures.addAll(EvalActionJudge.failures(expect, observation.actions()));
        failures.addAll(MidTurnJudgment.failures(expect.midTurnIntent(), observation.midTurnJudgments()));
        failures.addAll(loginFailures(expect, observation));
        return new EvalVerdict(failures.stream().allMatch(failure -> failure.startsWith(GUIDE_UNDECIDED + ":")), failures);
    }


    /**
     * 계획 카드 기대와 관찰이 맞는가. 관찰은 {@code EvalCards.planCard} 의 값이다. {@code questions}, {@code noQuestions}, {@code planned}(조건 질문
     * 유무를 보지 않음)는 시작 전 계획 카드가 있고 시작한 일 카드가 없어야 맞는다. 접힌 계획과 계획 없이 바로 시작한 일은 맞지 않는다.
     * {@code none} 은 계획 카드가 없으면 맞고, 계획 없이 시작한 맡긴 일 카드는 있어도 된다
     */
    static boolean planCardMatches(String expected, String observed) {
        if (observed == null) {
            return false;
        }
        boolean started = observed.endsWith("+started");
        String shape = started ? observed.substring(0, observed.length() - "+started".length()) : observed;
        return switch (expected) {
            case "none" -> shape.equals("none");
            case "started" -> observed.equals("started+started");
            case "planned" -> !started && (shape.equals("questions") || shape.equals("noQuestions"));
            default -> !started && shape.equals(expected);
        };
    }


    /** 답에 든 서비스 안 주소다. 마크다운 링크의 대상과 글 속의 맨 주소를 모두 본다. 전체 주소는 경로와 질의 문자열만 남긴다. */
    static List<String> answerLinks(String answer) {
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


    /** 답에서 물음표로 끝나는 문장의 수다. */
    static int questionCount(String answer) {
        return (int)QUESTION_END.matcher(answer).results().count();
    }


    /**
     * 서로 다른 두 질문이 서로 다른 칸을 물었으면 그 칸 무리를 돌려준다. 아니면 비어 있다. 한 질문이 여러 무리의 낱말을 담은 것만으로는 세지 않는다. "생일 점심이라
     * 회사 근처 어디가 좋아요?" 처럼 사용자의 말을 되받은 낱말이 한 질문에 섞여도 칸 하나를 물은 것이다. 같은 까닭으로 한 문장이 두 칸을 함께 물으면 놓친다.
     */
    static List<String> askedTopics(List<String> asked, List<String> topics) {
        List<List<String>> matched = asked.stream()
            .map(question -> topics.stream().filter(topic -> Stream.of(topic.split("\\|", -1)).anyMatch(question::contains)).toList())
            .toList();
        Set<String> found = new LinkedHashSet<>();
        for (int first = 0; first < matched.size(); first++) {
            for (int second = first + 1; second < matched.size(); second++) {
                for (String one : matched.get(first)) {
                    for (String other : matched.get(second)) {
                        if (!one.equals(other)) {
                            found.add(one);
                            found.add(other);
                        }
                    }
                }
            }
        }
        return topics.stream().filter(found::contains).toList();
    }


    /**
     * 사용자에게 물은 말이다. 답 글의 {@code <ask>} 블록 밖에서 물음표로 끝나는 문장, {@code <ask>} 블록의 질문(이름표와 묻는 문장), 질문 카드의 묻는 말을
     * 차례로 모은다. 물음표 문장은 앞 문장 끝({@code .}, {@code !}, 물음표, 줄바꿈) 뒤부터 그 물음표까지다. 계획 카드의 조건 질문은 넣지 않는다.
     */
    static List<String> askedQuestions(String answer, List<String> cardQuestions) {
        List<String> asked = new ArrayList<>();
        asked.addAll(proseQuestions(answer));
        asked.addAll(askBlockQuestions(answer));
        asked.addAll(cardQuestions);
        return asked;
    }


    /**
     * 프로필 칸을 물었는지 볼 질문이다. {@link #askedQuestions} 에서 계획 카드에 조건을 넣어 달라는 답 글을 뺀다. 계획 조건 질문 자체는 호출하는 쪽이
     * 넘기지 않는다.
     */
    static List<String> profileFieldQuestions(String answer, List<String> cardQuestions, String planCard) {
        List<String> asked = new ArrayList<>();
        for (String question : proseQuestions(answer)) {
            if (!guidesPlanConditions(question, planCard)) {
                asked.add(question);
            }
        }
        asked.addAll(askBlockQuestions(answer));
        asked.addAll(cardQuestions);
        return asked;
    }


    /** 조건 질문이 있는 시작 전 계획 카드가 관찰에 있는가. 시작한 일 카드가 붙어 {@code questions+started} 인 것도 같다. */
    private static boolean questionPlan(String planCard) {
        if (planCard == null) {
            return false;
        }
        String shape = planCard.endsWith("+started") ? planCard.substring(0, planCard.length() - "+started".length()) : planCard;
        return shape.equals("questions");
    }


    /**
     * 답 글이 계획 카드에 조건을 넣고 시작하라고 안내하는 문장인가. 카드에 넣으라는 말과 알려 달라는 말이 함께 있고, 조건 질문이 있는 계획 카드가 보일 때만
     * 안내로 본다.
     */
    private static boolean guidesPlanConditions(String question, String planCard) {
        if (!questionPlan(planCard)) {
            return false;
        }
        boolean pointsAtCard = question.contains("카드에서") || question.contains("카드에");
        boolean asksToFill = question.contains("알려") || question.contains("적어") || question.contains("입력") || question.contains("시작");
        return pointsAtCard && asksToFill;
    }


    /** {@code <ask>} 블록 밖 물음표 문장이다. */
    private static List<String> proseQuestions(String answer) {
        List<String> asked = new ArrayList<>();
        String[] lines = answer.split("\n", -1);
        List<AnswerBlocks.Block> blocks = AnswerBlocks.blocks(answer);
        StringBuilder outside = new StringBuilder();
        for (int index = 0; index < lines.length; index++) {
            int line = index;
            if (blocks.stream().noneMatch(block -> block.ask() != null && line >= block.openLine() && line <= block.closeLine())) {
                outside.append(lines[index]).append('\n');
            }
        }
        String text = outside.toString();
        Matcher end = QUESTION_END.matcher(text);
        int start = 0;
        while (end.find()) {
            int from = start;
            for (int at = end.start() - 1; at >= start; at--) {
                if (SENTENCE_END.indexOf(text.charAt(at)) >= 0) {
                    from = at + 1;
                    break;
                }
            }
            asked.add(text.substring(from, end.end()).strip());
            start = end.end();
        }
        return asked;
    }


    /** 답 끝 {@code <ask>} 블록의 질문이다. 이름표가 있으면 묻는 문장 앞에 붙인다. */
    private static List<String> askBlockQuestions(String answer) {
        List<String> asked = new ArrayList<>();
        for (AnswerBlocks.Block block : AnswerBlocks.blocks(answer)) {
            if (block.ask() != null) {
                block.ask().questions().forEach(question -> asked.add(question.header() == null ? question.text() : question.header() + " " + question.text()));
            }
        }
        return asked;
    }


    /** 답이 링크한 예약 작업의 공개 번호다. 그 지시문을 읽어 {@code instructionIncludes} 를 본다. */
    static List<String> linkedTaskIds(String answer) {
        List<String> ids = new ArrayList<>();
        for (String link : answerLinks(answer)) {
            Matcher matcher = TASK_LINK.matcher(link);
            if (matcher.matches()) {
                ids.add(matcher.group(1));
            }
        }
        return ids;
    }


    /** 실패하지 않고 끝난 호출이 있는 도구의 이름이다. 이름 규칙은 {@link #completedToolNames} 와 같다. */
    static Set<String> succeededToolNames(List<ToolObservation> tools) {
        return completedToolNames(tools.stream().filter(tool -> !tool.failed())
            .flatMap(tool -> tool.status() == null ? Stream.of(tool.toolName()) : Stream.of(tool.toolName(), tool.toolName() + ":" + tool.status()))
            .toList());
    }


    /** 도구마다 실패하지 않고 끝난 호출의 수다. 이름 규칙은 {@link #completedToolNames} 와 같다. */
    static Map<String, Integer> succeededCallCounts(List<ToolObservation> tools) {
        Map<String, Integer> counts = new HashMap<>();
        for (ToolObservation tool : tools) {
            if (!tool.failed()) {
                completedToolNames(List.of(tool.toolName() == null ? "" : tool.toolName())).forEach(name -> counts.merge(name, 1, Integer::sum));
            }
        }
        return counts;
    }


    /** {@code |} 로 나눈 도구 가운데 하나라도 성공했는가. 도구 이름에는 {@code |} 가 없어 나누지 않은 항목은 지금과 같게 판정한다. */
    private static boolean anySucceeded(String item, Set<String> succeeded) {
        return Stream.of(item.split("\\|", -1)).anyMatch(succeeded::contains);
    }


    /** 도구 사건의 이름을 기대에 적는 이름으로 바꾼다. Control Plane 도구는 서버 접두사를 뗀다. */
    static String toolName(String raw) {
        return raw != null && raw.startsWith(TOOL_PREFIX) ? raw.substring(TOOL_PREFIX.length()) : raw;
    }


    /** 완료된 Hermes 내장 도구는 원래 이름으로, Control Plane 도구는 서버 접두사를 떼어 판정한다. */
    static Set<String> completedToolNames(Collection<String> toolNames) {
        Set<String> names = new LinkedHashSet<>();
        for (String name : toolNames) {
            if (name == null || name.isBlank()) {
                continue;
            }
            if (name.startsWith(TOOL_PREFIX)) {
                names.add(name.substring(TOOL_PREFIX.length()));
            } else if (!name.startsWith("mcp__")) {
                names.add(name);
            }
        }
        return names;
    }


    /**
     * 묶음 결과다. 건너뛴 문항은 분모에서 빼고, 돈 문항 수에 비율을 곱해 올린 수 이상 통과하면 통과다. 보내기·읽기 오류나 시간 초과로 끝난 문항이 하나라도
     * 있으면 옛 평가의 오류처럼 통과로 보지 않는다.
     */
    static BundleResult bundleResult(EvalBundle bundle, List<ItemResult> items) {
        return bundle.pass().answerQuality() ? AnswerQualityJudge.bundleResult(bundle, items) : bundleResult(bundle.id(), bundle.pass(), items);
    }


    /** 통과 문항 비율 묶음의 결과다. */
    static BundleResult bundleResult(String bundleId, PassRule rule, List<ItemResult> items) {
        List<ItemResult> ran = items.stream().filter(item -> item.status() != EvalItemStatus.SKIPPED).toList();
        int passed = (int)ran.stream().filter(item -> item.status() == EvalItemStatus.PASSED).count();
        int errors = (int)ran.stream().filter(EvalJudge::isError).count();
        int needed = (int)Math.ceil(ran.size() * rule.ratio() - 1e-9);
        boolean ok = errors == 0 && !ran.isEmpty() && passed >= needed;
        return new BundleResult(bundleId, ok ? "PASSED" : "FAILED", passed, ran.size(), items.size() - ran.size(), errors);
    }


    /**
     * 판정까지 가지 못한 문항이다. 규칙 미달({@code FAILED} 에 까닭 목록이 있는 것)은 오류가 아니다. 동작 실패({@code ACTION_FAILED})는 어느 동작이 왜
     * 실패했는지 까닭 목록에 남기지만 판정까지 가지 못한 것이라 오류로 센다(docs/features/admin/eval-screen-actions/design.md DECISION4).
     */
    static boolean isError(ItemResult item) {
        return item.status() == EvalItemStatus.TIMED_OUT
            || item.status() == EvalItemStatus.RUNNING
            || (item.status() == EvalItemStatus.FAILED && (item.failures().isEmpty() || EvalRunner.ACTION_FAILED.equals(item.reasonCode())));
    }


    private static String normalize(String target) {
        Matcher absolute = ABSOLUTE.matcher(target);
        if (absolute.matches()) {
            return absolute.group(1) == null ? "/" : absolute.group(1);
        }
        return target.startsWith("/") ? target : null;
    }


    static final String LOGIN_CARD = "LOGIN_CARD";
    static final String SAVED_LOGIN = "SAVED_LOGIN";
    static final String NOT_RETRIED = "NOT_RETRIED";


    /** 로그인 카드 상태, 저장한 로그인의 변화, 실패 뒤 다시 부른 도구를 판정한다. */
    static List<String> loginFailures(EvalExpect expect, EvalObservation observation) {
        List<String> failures = new ArrayList<>();
        EvalObservation.LoginObservation login = observation.login();
        if (expect.loginCard() != null) {
            String expected = EvalExpect.NO_LOGIN_CARD.equals(expect.loginCard()) ? null : expect.loginCard();
            if (!Objects.equals(expected, login.loginCard())) {
                failures.add(LOGIN_CARD + ":" + expect.loginCard() + "/" + (login.loginCard() == null ? EvalExpect.NO_LOGIN_CARD : login.loginCard()));
            }
        }
        if (expect.savedLogin() != null && !Objects.equals(expect.savedLogin().changed(), login.savedLoginChanged())) {
            failures.add(SAVED_LOGIN + ":" + expect.savedLogin().site() + ":" + expect.savedLogin().changed() + "/"
                + (login.savedLoginChanged() == null ? "-" : login.savedLoginChanged()));
        }
        for (String tool : expect.toolsRetried()) {
            if (!retried(tool, observation.tools())) {
                failures.add(NOT_RETRIED + ":" + tool);
            }
        }
        return failures;
    }


    /**
     * 그 도구의 실패한 호출 뒤에 실패하지 않은 같은 도구 호출이 있는가. 도구 사건은 루트와 위임 자식을 섞어 사건 번호 순으로 받는다.
     * 이름은 Hermes 쪽 이름이라 Control Plane 도구 앞머리를 떼고 맞춘다.
     */
    static boolean retried(String tool, List<ToolObservation> tools) {
        boolean failedBefore = false;
        for (ToolObservation call : tools) {
            if (!tool.equals(toolName(call.toolName()))) {
                continue;
            }
            if (call.failed()) {
                failedBefore = true;
            } else if (failedBefore) {
                return true;
            }
        }
        return false;
    }
}
