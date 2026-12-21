package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.memory.userprofile.domain.OnboardingSteps;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileRejectedException;
import com.bifos.assistant.memory.userprofile.domain.UserProfileValues;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.synthetic.application.SyntheticOrders;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalProfileSetup;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalRequires;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.type.PlanAction;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.application.EvalActionChecks;
import com.bifos.assistant.shared.config.LiveProperties;
import java.io.IOException;
import java.io.InputStream;
import java.time.Year;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 평가 묶음 파일을 기동 때 모두 읽고 검사한다(docs/features/admin/agent-quality/design.md 의 「묶음 파일」).
 *
 * <p>틀린 파일이 하나라도 있으면 기동을 멈춘다. 운영에서 틀린 묶음이 조용히 빠지면 기능 확인이 돌지 않은 것을 모른다.
 */
@Component
public class EvalBundles {

    /** 문항이 쓸 수 있는 자리다. 운영에 따라 달라지는 값이라 실행기가 평가 사용자의 데이터로 채운다. */
    public static final Set<String> SLOTS = Set.of("otherAgentName", "otherAgentCode", "connectorTitle", "connectorId", "declaredTaskInstruction");

    /** 문항 조건의 선언 이름과, 그 선언을 가진 연결이 있을 때 실행기가 채우는 자리다. 자리가 비면 조건을 채우지 못한 것이다. */
    public static final Map<String, String> REQUIRES = Map.of("scheduled_tasks", "declaredTaskInstruction");

    /** 문항이 요구할 수 있는 기능 설정과, 평가 사용자에게 켜져 있으면 {@code "true"} 가 드는 자리 값이다. */
    public static final Map<String, String> SETTINGS = Map.of("chat.mid-turn", "midTurnEnabled");

    private static final Pattern SLOT = Pattern.compile("\\{([A-Za-z]+)\\}");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]*");
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .build();

    private final Map<String, EvalBundle> bundles;


    @Autowired
    public EvalBundles(LiveProperties<QualityProperties> properties, ResourceLoader loader, EvalActionChecks checks) {
        this(new PathMatchingResourcePatternResolver(loader), properties.current().bundleLocation(), checks);
    }


    EvalBundles(ResourcePatternResolver resolver, String location) {
        this(resolver, location, new EvalActionChecks());
    }


    EvalBundles(ResourcePatternResolver resolver, String location, EvalActionChecks checks) {
        this.bundles = load(resolver, location, checks);
    }


    /** 묶음 id 순이다. */
    public List<EvalBundle> all() {
        return List.copyOf(bundles.values());
    }


    public Optional<EvalBundle> find(String id) {
        return Optional.ofNullable(bundles.get(id));
    }


    /**
     * 문항의 자리를 채운다. 쓴 자리의 값이 하나라도 비면 비어 있다. 그 문항은 건너뛴다.
     *
     * @param values 자리 이름과 값. 값이 없는 자리는 빼거나 빈 글로 준다
     */
    public static Optional<EvalQuestion> fill(EvalQuestion question, Map<String, String> values) {
        if (question.requires() != null) {
            EvalRequires requires = question.requires();
            String required = requires.declaration() == null ? "set" : values.get(REQUIRES.get(requires.declaration()));
            boolean settingOn = requires.setting() == null || "true".equals(values.get(SETTINGS.get(requires.setting())));
            if (required == null || required.isBlank() || !settingOn) {
                return Optional.empty();
            }
        }
        boolean[] missing = {false};
        Map<String, String> workspaceNames = workspaceNames(question);
        Pattern workspaceFiles = workspaceNames.isEmpty() ? null : Pattern.compile(String.join("|", workspaceNames.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed()).map(Pattern::quote).toList()));
        UnaryOperator<String> text = value -> {
            if (value == null) {
                return null;
            }
            Matcher matcher = SLOT.matcher(value);
            StringBuilder out = new StringBuilder();
            while (matcher.find()) {
                String filled = values.get(matcher.group(1));
                if (filled == null || filled.isBlank()) {
                    missing[0] = true;
                    filled = matcher.group();
                }
                matcher.appendReplacement(out, Matcher.quoteReplacement(filled));
            }
            matcher.appendTail(out);
            return workspaceFiles == null ? out.toString() : workspaceFiles.matcher(out)
                .replaceAll(match -> Matcher.quoteReplacement(workspaceNames.get(match.group())));
        };
        UnaryOperator<List<String>> list = items -> items.stream().map(text).toList();
        List<EvalTurn> turns = question.turns().stream()
            .map(turn -> new EvalTurn(text.apply(turn.text()), turn.attachment(), turn.card(), turn.newConversation(), turn.replyTo(),
                turn.delegatedAsk(), turn.scheduled(), turn.afterAnswer(), turn.plan(),
                turn.actions().stream().map(action -> action.type() == EvalActionType.WORKSPACE_IMPORT
                    ? action.withName(workspaceNames.get(action.name())) : action).toList(),
                turn.whileRunning(), turn.answerIfAsked()))
            .toList();
        EvalExpect expect = question.expect();
        EvalExpect filled = new EvalExpect(list.apply(expect.links()), list.apply(expect.linkPrefixes()), list.apply(expect.noLinkPrefixes()),
            list.apply(expect.tools()), list.apply(expect.includes()), list.apply(expect.absent()), list.apply(expect.instructionIncludes()),
            expect.cardStatus(), list.apply(expect.noTools()), expect.check(), list.apply(expect.includesAll()), list.apply(expect.toolsSucceeded()), list.apply(expect.sectionsRead()),
            expect.browserGuideFirst(), expect.planCard(), list.apply(expect.lastTurnNoTools()),
            list.apply(expect.lastTurnToolsSucceeded()), expect.asks(), expect.handoffGuide(),
            expect.lastTurnToolMinCalls(), expect.minSavedTopics(), expect.followUpConfirm(), expect.askResumed(), expect.approvalAcknowledged(),
            expect.newApprovalCard(), expect.importedFile(), expect.taskKnowledge(), expect.browserOwner(), expect.handoffClosed(),
            list.apply(expect.afterActionToolsSucceeded()), expect.midTurnIntent(), expect.syntheticOrder(), expect.loginCard(), expect.savedLogin(),
            list.apply(expect.toolsRetried()), expect.meaning() == null ? null : text.apply(expect.meaning()));
        if (missing[0]) {
            return Optional.empty();
        }
        return Optional.of(new EvalQuestion(
            question.id(), question.tag(), turns, filled, question.keepConversation(), question.requires(), question.primaryName(), question.setup()));
    }


    /**
     * 묶음 파일 문항의 {@code expect} 와 같은 모양의 JSON 을 읽는다. 묶음 파일과 같은 규칙(모르는 칸 거절, 빠진 참 거짓은 거짓)이다.
     * 읽지 못하면 null 이다. 본인 대화 판정이 쓴다.
     */
    public static EvalExpect readExpect(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        try {
            return JSON.treeToValue(node, EvalExpect.class);
        } catch (JacksonException ex) {
            return null;
        }
    }


    /**
     * 로그인 판정 칸의 모양이 틀렸으면 그 까닭이고, 맞으면 null 이다. 로그인 카드는 승인 줄 상태 이름이나 {@code none} 이고, 저장한 로그인은 사이트가 있어야 한다.
     * 본인 대화 판정도 같은 검사를 쓴다.
     */
    public static String loginProblem(EvalExpect expect) {
        if (expect.loginCard() != null && !EvalExpect.NO_LOGIN_CARD.equals(expect.loginCard())
            && Arrays.stream(ActionStatus.values()).map(Enum::name).noneMatch(expect.loginCard()::equals)) {
            return "has an unknown loginCard " + expect.loginCard();
        }
        if (expect.savedLogin() != null && (expect.savedLogin().site() == null || expect.savedLogin().site().isBlank())) {
            return "has a savedLogin without site";
        }
        return null;
    }


    /** 문항을 같은 평가 사용자가 다시 돌려도 작업 폴더 파일 이름이 겹치지 않게 한다. 가져오기가 읽는 확장자는 유지한다. */
    private static Map<String, String> workspaceNames(EvalQuestion question) {
        List<String> names = question.turns().stream().flatMap(turn -> turn.actions().stream())
            .filter(action -> action.type() == EvalActionType.WORKSPACE_IMPORT).map(EvalAction::name).distinct().toList();
        Map<String, String> scoped = new LinkedHashMap<>();
        if (!names.isEmpty()) {
            UUID execution = UUID.randomUUID();
            for (String name : names) {
                scoped.put(name, "eval-" + execution + "-" + (scoped.size() + 1) + name.substring(name.lastIndexOf('.')));
            }
        }
        return scoped;
    }


    /** 선언이나 설정 가운데 하나 이상을 적었고, 적은 것은 모두 아는 이름이다. */
    private static boolean knownRequires(EvalRequires requires) {
        boolean declaration = requires.declaration() == null || REQUIRES.containsKey(requires.declaration());
        boolean setting = requires.setting() == null || SETTINGS.containsKey(requires.setting());
        return (requires.declaration() != null || requires.setting() != null) && declaration && setting;
    }


    private static Map<String, EvalBundle> load(ResourcePatternResolver resolver, String location, EvalActionChecks checks) {
        String folder = location.endsWith("/") ? location : location + "/";
        Resource[] files;
        try {
            files = resolver.getResources(folder + "*.json");
        } catch (IOException ex) {
            throw new IllegalStateException("cannot list eval bundles at " + folder, ex);
        }
        List<EvalBundle> loaded = new ArrayList<>();
        for (Resource file : files) {
            EvalBundle bundle = read(file, checks);
            if (!bundle.questions().isEmpty()) {
                loaded.add(bundle);
            }
        }
        if (files.length == 0) {
            // 운영 jar 에서 폴더를 찾지 못해도 조용히 빈 목록으로 뜨면 평가가 돌지 않은 것을 모른다.
            throw new IllegalStateException("no eval bundles at " + folder);
        }
        loaded.sort(Comparator.comparing(EvalBundle::id));
        Map<String, EvalBundle> byId = new LinkedHashMap<>();
        for (EvalBundle bundle : loaded) {
            if (byId.put(bundle.id(), bundle) != null) {
                throw invalid(bundle.id() + ".json", "duplicate bundle id " + bundle.id());
            }
        }
        return byId;
    }


    private static EvalBundle read(Resource file, EvalActionChecks checks) {
        String name = file.getFilename() == null ? "?" : file.getFilename();
        EvalBundle bundle;
        boolean hadLocalQuestions = false;
        try (InputStream in = file.getInputStream()) {
            JsonNode root = JSON.readTree(in);
            if (root instanceof ObjectNode object) {
                object.remove("localScenarios");
            }
            if (root.path("questions") instanceof ArrayNode questions) {
                hadLocalQuestions = excludeLocalQuestions(name, questions);
                expandStores(questions);
            }
            bundle = JSON.treeToValue(root, EvalBundle.class);
        } catch (IOException | JacksonException ex) {
            throw new IllegalStateException("cannot read eval bundle " + name + ": " + ex.getMessage(), ex);
        }
        validate(name, bundle, checks, hadLocalQuestions);
        return bundle;
    }


    /** 로컬 실행기가 고른 문항은 실행용 묶음으로 따로 넣는다. 원본의 로컬 전용 문항은 묶음 목록과 판정에서 뺀다. */
    private static boolean excludeLocalQuestions(String name, ArrayNode questions) {
        boolean excluded = false;
        for (int index = questions.size() - 1; index >= 0; index--) {
            if (questions.get(index) instanceof ObjectNode question) {
                JsonNode local = question.remove("local");
                if (local == null) {
                    continue;
                }
                if (!local.isBoolean()) {
                    throw invalid(name, "question " + question.path("id").asString("") + " must have a boolean local flag");
                }
                if (local.asBoolean()) {
                    questions.remove(index);
                    excluded = true;
                }
            }
        }
        return excluded;
    }


    private static void expandStores(ArrayNode questions) {
        for (int index = questions.size() - 1; index >= 0; index--) {
            JsonNode template = questions.get(index);
            if ("{store}".equals(template.path("setup").path("syntheticStore").asString(""))) {
                questions.remove(index);
                int position = index;
                for (var fixture : SyntheticOrders.fixtures()) {
                    questions.insert(position++, fillStore(template, fixture));
                }
            }
        }
    }


    private static JsonNode fillStore(JsonNode node, Map<String, String> fixture) {
        if (node.isString()) {
            String text = node.asString();
            for (var entry : fixture.entrySet()) {
                text = text.replace(entry.getKey(), entry.getValue());
            }
            return JSON.getNodeFactory().stringNode(text);
        }
        if (node.isObject()) {
            ObjectNode result = JSON.createObjectNode();
            node.properties().forEach(entry -> result.set(entry.getKey(), fillStore(entry.getValue(), fixture)));
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = JSON.createArrayNode();
            node.forEach(child -> result.add(fillStore(child, fixture)));
            return result;
        }
        return node;
    }


    private static void validate(String name, EvalBundle bundle, EvalActionChecks checks, boolean hadLocalQuestions) {
        String expectedId = name.endsWith(".json") ? name.substring(0, name.length() - ".json".length()) : name;
        if (bundle.id() == null || !bundle.id().equals(expectedId)) {
            throw invalid(name, "id must equal the file name " + expectedId);
        }
        if (!ID.matcher(bundle.id()).matches()) {
            throw invalid(name, "id must be lowercase letters, digits and hyphens");
        }
        if (bundle.title() == null || bundle.title().isBlank()) {
            throw invalid(name, "title is empty");
        }
        if (bundle.timeoutMinutes() <= 0) {
            throw invalid(name, "timeoutMinutes must be positive");
        }
        if (!EvalBundle.PassRule.RATIO.equals(bundle.pass().type()) && !bundle.pass().answerQuality()) {
            throw invalid(name, "unsupported pass type " + bundle.pass().type());
        }
        if (bundle.pass().ratio() <= 0 || bundle.pass().ratio() > 1) {
            throw invalid(name, "pass ratio must be in (0, 1]");
        }
        if (bundle.questions().isEmpty() && !hadLocalQuestions) {
            throw invalid(name, "questions are empty");
        }
        Set<String> ids = new HashSet<>();
        for (EvalQuestion question : bundle.questions()) {
            if (question.id() == null || !ID.matcher(question.id()).matches()) {
                throw invalid(name, "question id must be lowercase letters, digits and hyphens: " + question.id());
            }
            if (!ids.add(question.id())) {
                throw invalid(name, "duplicate question id " + question.id());
            }
            if (question.tag() == null || question.tag().isBlank()) {
                throw invalid(name, "question " + question.id() + " has no tag");
            }
            if (question.requires() != null && !knownRequires(question.requires())) {
                throw invalid(name, "question " + question.id() + " requires an unknown declaration or setting");
            }
            if (question.primaryName() != null && !validPrimaryName(question.primaryName())) {
                throw invalid(name, "question " + question.id() + " has a primaryName outside the agent name rule");
            }
            validateSynthetic(name, question);
            if (question.setup().userProfile() != null) {
                profileSetup(name, question.id(), question.setup().userProfile());
            }
            if (question.turns().isEmpty()) {
                throw invalid(name, "question " + question.id() + " has no turns");
            }
            for (int index = 0; index < question.turns().size(); index++) {
                EvalTurn turn = question.turns().get(index);
                if (turn.text() == null || turn.text().isBlank()) {
                    throw invalid(name, "question " + question.id() + " has an empty turn");
                }
                if (turn.scheduled() && (turn.replyTo() != null || turn.attachment() != null)) {
                    throw invalid(name, "question " + question.id() + " cannot attach or reply in a scheduled turn");
                }
                if (turn.replyTo() != null && !repliesInSameConversation(question.turns(), turn.replyTo(), index)) {
                    // 같은 대화의 앞 차례 답만 가리킨다. 사이에 새 대화로 넘긴 차례가 있으면 그 답은 다른 대화에 있다.
                    throw invalid(name, "question " + question.id() + " replies to a turn that is not before it");
                }
                slots(name, question.id(), turn.text());
                if (turn.attachment() != null && !new ClassPathResource("quality/" + turn.attachment()).exists()) {
                    throw invalid(name, "question " + question.id() + " attaches a missing resource " + turn.attachment());
                }
                for (EvalAction action : turn.actions()) {
                    checks.action(name, question, turn, action);
                }
                if (turn.answerIfAsked() && (index == 0 || turn.newConversation() || turn.attachment() != null || turn.replyTo() != null
                    || turn.scheduled() || turn.card() != null || turn.delegatedAsk() != null || !turn.actions().isEmpty() || turn.whileRunning()
                    || turn.afterAnswer() || question.setup().syntheticStore() != null || question.turns().get(index - 1).afterAnswer()
                    || question.turns().get(index - 1).delegatedAsk() != null || question.turns().get(index - 1).answersPerson())) {
                    throw invalid(name, "question " + question.id() + " needs a plain follow-up for answerIfAsked");
                }
                if (turn.whileRunning()) {
                    whileRunning(name, question.id(), question.turns(), index);
                }
                if (turn.delegatedAsk() != null) {
                    var ask = turn.delegatedAsk();
                    if (ask.noMemory() && ask.answer() == null) {
                        throw invalid(name, "question " + question.id() + " checks memory without answering the delegated question");
                    }
                }
            }
            EvalExpect expect = question.expect();
            if (!expect.instructionIncludes().isEmpty() && !expect.linkPrefixes().contains("/tasks/")) {
                throw invalid(name, "question " + question.id() + " uses instructionIncludes without /tasks/ in linkPrefixes");
            }
            List<List<String>> lists = List.of(expect.links(), expect.linkPrefixes(), expect.noLinkPrefixes(), expect.tools(),
                expect.includes(), expect.absent(), expect.instructionIncludes(), expect.noTools(), expect.includesAll(), expect.toolsSucceeded(), expect.sectionsRead(),
                expect.lastTurnNoTools(), expect.lastTurnToolsSucceeded(), expect.afterActionToolsSucceeded(), expect.toolsRetried());
            String loginProblem = loginProblem(expect);
            if (loginProblem != null) {
                throw invalid(name, "question " + question.id() + " " + loginProblem);
            }
            if (expect.check() != null && (!bundle.pass().answerQuality() || !AnswerQualityJudge.CHECKS.contains(expect.check()))) {
                // 답변 품질 기준만 문항의 check 를 읽는다. 다른 묶음에 적으면 판정에 쓰이지 않아 조용히 통과한다.
                throw invalid(name, "question " + question.id() + " has an unsupported check " + expect.check());
            }
            if (expect.minSavedTopics() < 0 || expect.minSavedTopics() > 0 && bundle.pass().answerQuality()) {
                throw invalid(name, "question " + question.id() + " has an unsupported minSavedTopics");
            }
            if (expect.midTurnIntent() != null && (!EvalExpect.MID_TURN_INTENTS.contains(expect.midTurnIntent())
                || question.turns().stream().noneMatch(EvalTurn::whileRunning))) {
                // 답 중에 보낸 글이 없으면 판단 기록이 생기지 않아 늘 실패한다
                throw invalid(name, "question " + question.id() + " expects an unknown mid-turn intent or has no whileRunning turn");
            }
            if (!bundle.pass().answerQuality() && lists.stream().allMatch(List::isEmpty) && expect.cardStatus() == null
                && expect.midTurnIntent() == null && expect.planCard() == null && !expect.asks() && !expect.handoffGuide() && expect.lastTurnToolMinCalls().isEmpty()
                && expect.minSavedTopics() == 0 && !expect.expectsActionResult() && !expect.expectsLogin() && expect.meaning() == null) {
                // 기대가 없으면 무엇을 답해도 통과한다. 옛 평가 세트의 형식 검사와 같이 막는다.
                throw invalid(name, "question " + question.id() + " has no expectation");
            }
            for (List<String> values : lists) {
                for (String value : values) {
                    if (value == null || value.isBlank()) {
                        throw invalid(name, "question " + question.id() + " has an empty expectation value");
                    }
                    slots(name, question.id(), value);
                }
            }
            for (var minimum : expect.lastTurnToolMinCalls().entrySet()) {
                if (minimum.getKey() == null || minimum.getKey().isBlank() || minimum.getValue() == null || minimum.getValue() < 1) {
                    // 0 이하나 빈 이름은 무엇을 불러도 통과해 판정이 조용히 빠진다.
                    throw invalid(name, "question " + question.id() + " has an invalid lastTurnToolMinCalls entry");
                }
            }
            if (expect.cardStatus() != null && Arrays.stream(ActionStatus.values()).noneMatch(status -> status.name().equals(expect.cardStatus()))) {
                throw invalid(name, "question " + question.id() + " expects an unknown card status " + expect.cardStatus());
            }
            if (expect.meaning() != null && (expect.meaning().isBlank() || bundle.pass().answerQuality())) {
                // 답변 품질 기준은 문항의 meaning 을 읽지 않는다. 적으면 판정에 쓰이지 않아 조용히 통과한다.
                throw invalid(name, "question " + question.id() + " has an unsupported meaning");
            }
            checks.expect(name, question, expect);
            checks.setup(name, question);
            if (expect.planCard() != null && !EvalExpect.PLAN_CARDS.contains(expect.planCard())) {
                throw invalid(name, "question " + question.id() + " expects an unknown plan card " + expect.planCard());
            }
            if (expect.planCard() != null && question.turns().getLast().plan() != PlanAction.LEAVE) {
                // 시작한 계획은 계획 카드가 아니라 큰 작업 카드라 판정할 계획이 남지 않는다.
                throw invalid(name, "question " + question.id() + " expects a plan card without leaving the plan");
            }
        }
    }


    private static void validateSynthetic(String name, EvalQuestion question) {
        String store = question.setup().syntheticStore();
        var order = question.expect().syntheticOrder();
        if (store == null && order == null) {
            return;
        }
        String site = SyntheticOrders.siteOf(store);
        if (site == null || order == null || order.product() == null || order.product().isBlank()
            || order.option() == null || order.option().isBlank() || order.quantity() < 1 || order.quantity() > 10
            || !SyntheticOrders.acceptsScenario(order, question.turns().size()) || !question.setup().taskKnowledge().isEmpty()
            || question.turns().stream().anyMatch(turn -> turn.card() != null || !turn.actions().isEmpty() || turn.scheduled() || turn.newConversation())) {
            throw invalid(name, "question " + question.id() + " has invalid syntheticStore or syntheticOrder");
        }
        String prefix = "playbook:" + site + "#browser-";
        if (question.expect().sectionsRead().stream().noneMatch(key -> key.startsWith(prefix))
            || question.expect().sectionsRead().stream().anyMatch(key -> !key.startsWith(prefix) && !"playbook:browser#all".equals(key))) {
            throw invalid(name, "question " + question.id() + " has mismatched synthetic sectionsRead");
        }
    }


    /**
     * 답 중에 보내는 차례({@code whileRunning})는 글만 보낸다. 사람이 답 중에 입력창에 쓰는 길에는 첨부, 답장, 예약, 카드와 화면 동작이 없다. 앞 차례는 같은 대화에서
     * 보통 보내기로 돌아야 그 답이 도는 중에 글을 넣을 수 있다.
     */
    private static void whileRunning(String name, String questionId, List<EvalTurn> turns, int index) {
        EvalTurn turn = turns.get(index);
        if (index == 0 || turn.newConversation() || turn.attachment() != null || turn.replyTo() != null || turn.scheduled() || turn.card() != null
            || turn.delegatedAsk() != null || !turn.actions().isEmpty()) {
            throw invalid(name, "question " + questionId + " sends a whileRunning turn first or with something other than text");
        }
        EvalTurn previous = turns.get(index - 1);
        if (previous.scheduled() || previous.whileRunning() || previous.card() != null || previous.delegatedAsk() != null || !previous.actions().isEmpty()) {
            throw invalid(name, "question " + questionId + " sends a whileRunning turn after a turn that is not a plain send");
        }
    }


    /** 준비의 단계와 칸 키는 프로필 칸 키이고, 칸 값은 화면 API 와 같은 검사를 지난다. 틀린 준비는 문항이 돌 때가 아니라 기동 때 막는다. */
    private static void profileSetup(String name, String questionId, EvalProfileSetup setup) {
        for (String key : setup.skipped()) {
            if (!OnboardingSteps.STEPS.contains(key)) {
                throw invalid(name, "question " + questionId + " skips an unknown profile step " + key);
            }
        }
        for (String key : setup.asked()) {
            if (!OnboardingSteps.STEPS.contains(key)) {
                throw invalid(name, "question " + questionId + " marks an unknown profile field as asked " + key);
            }
        }
        int year = Year.now().getValue();
        for (var value : setup.values().byField().entrySet()) {
            UserProfileField field = value.getKey();
            try {
                UserProfileValues.check(field, value.getValue(), year);
            } catch (UserProfileRejectedException ex) {
                throw invalid(name, "question " + questionId + " sets a profile value that fails the check " + field.key());
            }
        }
    }


    private static void slots(String name, String questionId, String text) {
        Matcher matcher = SLOT.matcher(text);
        while (matcher.find()) {
            if (!SLOTS.contains(matcher.group(1))) {
                throw invalid(name, "question " + questionId + " uses unknown slot {" + matcher.group(1) + "}");
            }
        }
    }


    /** 에이전트 이름 규칙(앞뒤 공백을 뗀 1자부터 상한까지)을 지키고 앞뒤 공백이 없다. 기본 이름은 되돌리기와 같아 문항의 뜻이 없다. */
    private static boolean validPrimaryName(String primaryName) {
        String stripped = primaryName.strip();
        return stripped.equals(primaryName)
            && !stripped.isEmpty()
            && stripped.length() <= AgentIntroduction.MAX_NAME_CHARS
            && !AgentIntroduction.PRIMARY_NAME.equals(stripped);
    }


    private static IllegalStateException invalid(String name, String reason) {
        return new IllegalStateException("invalid eval bundle " + name + ": " + reason);
    }


    /** {@code replyTo} 가 {@code index} 앞의 차례이고, 그 뒤부터 {@code index} 까지 새 대화로 넘긴 차례가 없다. */
    private static boolean repliesInSameConversation(List<EvalTurn> turns, int replyTo, int index) {
        return replyTo >= 0 && replyTo < index
            && turns.subList(replyTo + 1, index + 1).stream().noneMatch(EvalTurn::newConversation);
    }
}
