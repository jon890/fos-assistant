package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.expect.application.ExpectItems;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.ExpectProblem;
import com.bifos.assistant.quality.expect.domain.SlotNames;
import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.memory.userprofile.domain.OnboardingSteps;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileRejectedException;
import com.bifos.assistant.memory.userprofile.domain.UserProfileValues;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.expect.domain.SyntheticWrite;
import com.bifos.assistant.quality.question.domain.DefinitionBody;
import com.bifos.assistant.quality.question.domain.DefinitionSecrets;
import com.bifos.assistant.quality.question.domain.InvalidDefinitionException;
import com.bifos.assistant.quality.question.domain.StoredBody;
import com.bifos.assistant.quality.question.domain.type.DefinitionKind;
import com.bifos.assistant.quality.question.infra.repository.EvalDefinitionStore;
import com.bifos.assistant.quality.synthetic.application.SyntheticOrders;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalProfileSetup;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalRequires;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.application.EvalActionChecks;
import java.time.Year;
import java.util.Comparator;
import java.util.HashMap;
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
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 평가 DB 의 묶음과 문항을 읽고 검사한다. 칸의 뜻은 docs/features/admin/agent-quality/design.md 의 「묶음 파일」 이 갖는다.
 *
 * <p>배포한 파일의 글도 같은 검사를 지나야 평가 DB 에 들어간다. 그래도 앞 이미지로 되돌리면 이 서버가 모르는 칸이 든 글이 DB 에 있을 수 있다. 그 문항만 건너뛰고 나머지는
 * 돈다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalBundles {

    /** 문항 조건의 선언 이름과, 그 선언을 가진 연결이 있을 때 실행기가 채우는 자리다. 자리가 비면 조건을 채우지 못한 것이다. */
    public static final Map<String, String> REQUIRES = Map.of("scheduled_tasks", "declaredTaskInstruction");

    /** 문항이 요구할 수 있는 기능 설정과, 평가 사용자에게 켜져 있으면 {@code "true"} 가 드는 자리 값이다. */
    public static final Map<String, String> SETTINGS = Map.of("chat.mid-turn", "midTurnEnabled");

    /** 평가 DB 의 칸이 100자까지 담는다. */
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,99}");
    /** 폴더 없는 첨부 이름이다. */
    private static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*(\\.[A-Za-z0-9]+)+");
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .build();

    private final EvalDefinitionStore store;
    private final EvalActionChecks checks;
    private final ExpectItems items;


    /** 이 서버의 평가가 돌 수 있는 묶음이다. 쉬는 것과 로컬 전용은 빼고, 돌 문항이 없는 묶음도 뺀다. 묶음 id 순이고 문항마다 지금 버전이 든다. */
    public List<EvalBundle> all() {
        return bundles(store.findRunnable());
    }


    public Optional<EvalBundle> find(String id) {
        // MySQL 은 대소문자를 가리지 않고 찾는다
        return bundles(store.findRunnable(id)).stream().filter(bundle -> bundle.id().equals(id)).findFirst();
    }


    /** 묶음 id 마다의 제목이다. 돌 문항이 없거나 쉬는 묶음도 든다. */
    public Map<String, String> titles() {
        return store.findBundles().stream().collect(Collectors.toMap(StoredBody::bundle, bundle -> bundle.body().node().path("title").asString(bundle.bundle())));
    }


    private List<EvalBundle> bundles(List<StoredBody> stored) {
        Map<String, EvalBundle> headers = new LinkedHashMap<>();
        Map<String, Map<String, EvalQuestion>> questions = new HashMap<>();
        for (StoredBody each : stored) {
            try {
                if (each.kind() == DefinitionKind.BUNDLE) {
                    headers.put(each.bundle(), readBundle(each.bundle(), each.body()));
                } else if (headers.containsKey(each.bundle())) {
                    Map<String, EvalQuestion> byId = questions.computeIfAbsent(each.bundle(), id -> new LinkedHashMap<>());
                    List<EvalQuestion> read = readQuestion(headers.get(each.bundle()), each.body(), each.version());
                    if (read.stream().anyMatch(question -> byId.containsKey(question.id()))) {
                        throw invalid(each.bundle() + ".json", "id", "duplicate question id after expanding " + each.question());
                    }
                    read.forEach(question -> byId.put(question.id(), question));
                }
            } catch (IllegalStateException ex) {
                log.warn("이 서버가 읽지 못하는 평가 문항을 건너뛴다 bundle={} question={} reason={}", each.bundle(), each.question(), ex.getMessage());
            }
        }
        return headers.values().stream()
            .map(header -> header.withQuestions(List.copyOf(questions.getOrDefault(header.id(), Map.of()).values())))
            .filter(bundle -> !bundle.questions().isEmpty())
            .toList();
    }


    /**
     * 묶음의 글을 읽고 검사한다. 문항은 비어 있다.
     *
     * @throws IllegalStateException 모르는 칸이나 틀린 값이 있으면
     */
    public EvalBundle readBundle(String key, DefinitionBody body) {
        String name = key + ".json";
        ObjectNode node = node(name, body);
        if (node.has("questions")) {
            // 문항은 저마다의 글이다
            throw invalid(name, "questions", "unknown field questions");
        }
        EvalBundle bundle = read(name, node, EvalBundle.class);
        validate(name, key, bundle);
        return bundle;
    }


    /**
     * 문항의 글을 읽고 검사한다. {@code {store}} 를 적은 글은 판매처마다 문항 하나가 된다.
     *
     * @param version 이 글의 버전. 아직 저장하지 않았으면 null
     * @throws IllegalStateException 모르는 칸이나 틀린 값이 있으면
     */
    public List<EvalQuestion> readQuestion(EvalBundle bundle, DefinitionBody body, Integer version) {
        String name = bundle.id() + ".json";
        ObjectNode node = node(name, body);
        if (node.has("definitionVersion")) {
            // 서버가 채우는 값이다
            throw invalid(name, "definitionVersion", "unknown field definitionVersion");
        }
        return expandStores(node).stream().map(each -> {
            EvalQuestion question = read(name, each, EvalQuestion.class);
            validate(name, bundle.pass(), body.flag("local"), question);
            return question.withDefinitionVersion(version);
        }).toList();
    }


    /**
     * 한 묶음에 함께 둘 문항의 글을 읽고 검사한다. 배포 때의 반영과 저장이 함께 쓴다.
     *
     * @param duplicates 함께 둘 글을 모두 견준 {@link #duplicateIds}
     * @throws IllegalStateException 모르는 칸이나 틀린 값이 있거나, 쉬지 않는 글의 id 가 겹치면
     */
    public void checkQuestion(EvalBundle bundle, DefinitionBody body, Set<String> duplicates) {
        List<EvalQuestion> read = readQuestion(bundle, body, null);
        if (!body.flag("resting") && read.stream().anyMatch(question -> duplicates.contains(question.id()))) {
            throw invalid(bundle.id() + ".json", "id", "duplicate question id after expanding " + body.node().path("id").asString(""));
        }
    }


    /** {@code {store}} 를 펼친 뒤에 둘 이상의 글이 함께 쓰는 문항 id 다. 쉬는 글은 돌지 않으므로 세지 않는다. */
    public static Set<String> duplicateIds(List<DefinitionBody> bodies) {
        Set<String> seen = new HashSet<>();
        return bodies.stream().filter(body -> !body.node().path("resting").asBoolean(false))
            .flatMap(EvalBundles::questionIds).filter(id -> !seen.add(id))
            .collect(Collectors.toSet());
    }


    /** 이 글로 도는 문항의 id 다. {@code {store}} 를 적은 글은 판매처마다 하나씩이다. */
    public static Stream<String> questionIds(DefinitionBody question) {
        return expandStores(question.node()).stream().map(node -> node.path("id").asString(""));
    }


    /** 비밀값이 없는지와 고르는 데만 쓰는 칸을 검사하고, 그 칸을 뺀다. */
    private static ObjectNode node(String name, DefinitionBody body) {
        ObjectNode node = body.node();
        // 다른 까닭은 적힌 값을 그대로 담을 수 있어 맨 먼저 본다
        DefinitionSecrets.find(body).ifPresent(field -> {
            throw invalid(name, field, "a value looks like a password, token, card, account or identity number");
        });
        for (String flag : List.of("local", "resting")) {
            try {
                body.flag(flag);
            } catch (IllegalStateException ex) {
                throw invalid(name, flag, node.path("id").asString("") + " " + ex.getMessage());
            }
            node.remove(flag);
        }
        return node;
    }


    private static <T> T read(String name, JsonNode node, Class<T> type) {
        try {
            return JSON.treeToValue(node, type);
        } catch (JacksonException ex) {
            throw new InvalidDefinitionException(name, field(ex.getPath()), reason(ex), ex);
        }
    }


    private static String field(List<JacksonException.Reference> path) {
        StringBuilder field = new StringBuilder();
        for (JacksonException.Reference part : path) {
            if (part.getPropertyName() == null) {
                field.append('[').append(part.getIndex()).append(']');
            } else {
                field.append(field.isEmpty() ? "" : ".").append(part.getPropertyName());
            }
        }
        return field.toString();
    }


    private static String reason(JacksonException ex) {
        return ex instanceof UnrecognizedPropertyException unknown ? "unknown field " + unknown.getPropertyName() : ex.getOriginalMessage();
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
        UUID execution = UUID.randomUUID();
        Map<String, String> workspaceNames = workspaceNames(question, execution);
        Pattern workspaceFiles = workspaceNames.isEmpty() ? null : Pattern.compile(String.join("|", workspaceNames.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed()).map(Pattern::quote).toList()));
        UnaryOperator<String> text = value -> {
            if (value == null) {
                return null;
            }
            Matcher matcher = SlotNames.SLOT.matcher(value);
            StringBuilder out = new StringBuilder();
            while (matcher.find()) {
                String slot = matcher.group(1);
                String filled = SlotNames.EXECUTION_ID.equals(slot) ? execution.toString() : values.get(slot);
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
        List<EvalTurn> turns = question.turns().stream()
            .map(turn -> new EvalTurn(text.apply(turn.text()), turn.attachment(), turn.card(), turn.newConversation(), turn.replyTo(),
                turn.delegatedAsk(), turn.scheduled(), turn.afterAnswer(), turn.plan(),
                turn.actions().stream().map(action -> action.type() == EvalActionType.WORKSPACE_IMPORT
                    ? action.withName(workspaceNames.get(action.name())) : action).toList(),
                turn.whileRunning(), turn.answerIfAsked()))
            .toList();
        EvalExpect filled = question.expect().fill(text);
        if (missing[0]) {
            return Optional.empty();
        }
        return Optional.of(new EvalQuestion(
            question.id(), question.tag(), turns, filled, question.keepConversation(), question.requires(), question.primaryName(), question.setup(),
            question.definitionVersion()));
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


    /** 문항을 같은 평가 사용자가 다시 돌려도 작업 폴더 파일 이름이 겹치지 않게 한다. 가져오기가 읽는 확장자는 유지한다. */
    private static Map<String, String> workspaceNames(EvalQuestion question, UUID execution) {
        List<String> names = question.turns().stream().flatMap(turn -> turn.actions().stream())
            .filter(action -> action.type() == EvalActionType.WORKSPACE_IMPORT).map(EvalAction::name).distinct().toList();
        Map<String, String> scoped = new LinkedHashMap<>();
        for (String name : names) {
            scoped.put(name, "eval-" + execution + "-" + (scoped.size() + 1) + name.substring(name.lastIndexOf('.')));
        }
        return scoped;
    }


    /** 선언이나 설정 가운데 하나 이상을 적었고, 적은 것은 모두 아는 이름이다. */
    private static boolean knownRequires(EvalRequires requires) {
        boolean declaration = requires.declaration() == null || REQUIRES.containsKey(requires.declaration());
        boolean setting = requires.setting() == null || SETTINGS.containsKey(requires.setting());
        return (requires.declaration() != null || requires.setting() != null) && declaration && setting;
    }


    private static List<JsonNode> expandStores(JsonNode question) {
        if (!"{store}".equals(question.path("setup").path("syntheticStore").asString(""))) {
            return List.of(question);
        }
        return SyntheticOrders.fixtures().stream().map(fixture -> fillStore(question, fixture)).toList();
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


    private static void validate(String name, String expectedId, EvalBundle bundle) {
        if (bundle.id() == null || !bundle.id().equals(expectedId)) {
            throw invalid(name, "id", "id must equal the file name " + expectedId);
        }
        if (!ID.matcher(bundle.id()).matches()) {
            throw invalid(name, "id", "id must be lowercase letters, digits and hyphens");
        }
        if (bundle.title() == null || bundle.title().isBlank()) {
            throw invalid(name, "title", "title is empty");
        }
        if (bundle.timeoutMinutes() <= 0) {
            throw invalid(name, "timeoutMinutes", "timeoutMinutes must be positive");
        }
        if (bundle.timeoutMinutes() > EvalBundle.MAX_TIMEOUT_MINUTES) {
            throw invalid(name, "timeoutMinutes", "timeoutMinutes must be at most " + EvalBundle.MAX_TIMEOUT_MINUTES);
        }
        if (!PassRule.RATIO.equals(bundle.pass().type()) && !bundle.pass().answerQuality()) {
            throw invalid(name, "pass.type", "unsupported pass type " + bundle.pass().type());
        }
        if (bundle.pass().ratio() <= 0 || bundle.pass().ratio() > 1) {
            throw invalid(name, "pass.ratio", "pass ratio must be in (0, 1]");
        }
    }


    private void validate(String name, PassRule pass, boolean local, EvalQuestion question) {
        if (question.id() == null || !ID.matcher(question.id()).matches()) {
            throw invalid(name, "id", "question id must be lowercase letters, digits and hyphens: " + question.id());
        }
        if (question.tag() == null || question.tag().isBlank()) {
            throw invalid(name, "tag", "question " + question.id() + " has no tag");
        }
        if (question.requires() != null && !knownRequires(question.requires())) {
            throw invalid(name, "requires", "question " + question.id() + " requires an unknown declaration or setting");
        }
        if (question.primaryName() != null && !validPrimaryName(question.primaryName())) {
            throw invalid(name, "primaryName", "question " + question.id() + " has a primaryName outside the agent name rule");
        }
        validateSynthetic(name, question);
        if (question.setup().userProfile() != null) {
            profileSetup(name, question.id(), question.setup().userProfile());
        }
        if (question.turns().isEmpty()) {
            throw invalid(name, "turns", "question " + question.id() + " has no turns");
        }
        for (int index = 0; index < question.turns().size(); index++) {
            EvalTurn turn = question.turns().get(index);
            String field = "turns[" + index + "]";
            if (turn.text() == null || turn.text().isBlank()) {
                throw invalid(name, field + ".text", "question " + question.id() + " has an empty turn");
            }
            if (turn.scheduled() && (turn.replyTo() != null || turn.attachment() != null)) {
                throw invalid(name, field + ".scheduled", "question " + question.id() + " cannot attach or reply in a scheduled turn");
            }
            if (turn.replyTo() != null && !repliesInSameConversation(question.turns(), turn.replyTo(), index)) {
                // 같은 대화의 앞 차례 답만 가리킨다. 사이에 새 대화로 넘긴 차례가 있으면 그 답은 다른 대화에 있다.
                throw invalid(name, field + ".replyTo", "question " + question.id() + " replies to a turn that is not before it");
            }
            String slot = SlotNames.problem(turn.text());
            if (slot != null) {
                throw invalid(name, field + ".text", "question " + question.id() + " " + slot);
            }
            if (turn.attachment() != null && !FILE_NAME.matcher(turn.attachment()).matches()) {
                // 폴더를 적으면 묶음의 첨부가 아닌 서버 파일을 가리킬 수 있다
                throw invalid(name, field + ".attachment", "question " + question.id() + " attaches something other than a file name");
            }
            if (turn.attachment() != null && !new ClassPathResource("quality/" + turn.attachment()).exists()) {
                throw invalid(name, field + ".attachment", "question " + question.id() + " attaches a missing resource " + turn.attachment());
            }
            for (int at = 0; at < turn.actions().size(); at++) {
                checks.action(name, field + ".actions[" + at + "]", question, turn, turn.actions().get(at));
            }
            if (turn.answerIfAsked() && (index == 0 || turn.newConversation() || turn.attachment() != null || turn.replyTo() != null
                || turn.scheduled() || turn.card() != null || turn.delegatedAsk() != null || !turn.actions().isEmpty() || turn.whileRunning()
                || turn.afterAnswer() || question.setup().syntheticStore() != null || question.turns().get(index - 1).afterAnswer()
                || question.turns().get(index - 1).delegatedAsk() != null || question.turns().get(index - 1).answersPerson())) {
                throw invalid(name, field + ".answerIfAsked", "question " + question.id() + " needs a plain follow-up for answerIfAsked");
            }
            if (turn.whileRunning()) {
                whileRunning(name, question.id(), question.turns(), index);
            }
            if (turn.delegatedAsk() != null) {
                var ask = turn.delegatedAsk();
                if (ask.noMemory() && ask.answer() == null) {
                    throw invalid(name, field + ".delegatedAsk", "question " + question.id() + " checks memory without answering the delegated question");
                }
            }
        }
        ExpectProblem problem = items.problem(question, pass);
        if (problem != null && local) {
            // 로컬 전용 문항은 시나리오가 정한 통과 기준으로 돈다. 그 기준이 묶음과 다를 수 있다
            problem = items.problem(question, new PassRule(PassRule.RATIO, null));
        }
        if (problem != null) {
            throw invalid(name, problem.key() == null ? "expect" : "expect." + problem.key(), "question " + question.id() + " " + problem.reason());
        }
        checks.setup(name, question);
    }


    /** 합성 사이트를 준비한 문항이 짝이 맞는 기대를 적었고 다른 동작이 없는지 본다. 판매처에서 제출하는 문항은 그 사이트의 요령도 적어야 한다. 기대의 값은 기대 항목이 검사한다. */
    private static void validateSynthetic(String name, EvalQuestion question) {
        String store = question.setup().syntheticStore();
        if (store == null) {
            return;
        }
        boolean write = SyntheticWrite.STORE.equals(store);
        String site = SyntheticOrders.siteOf(store);
        if (site == null && !write || !question.expect().has(write ? ExpectKeys.SYNTHETIC_WRITE : ExpectKeys.SYNTHETIC_ORDER)
            || !question.setup().taskKnowledge().isEmpty()
            || !question.setup().memories().isEmpty()
            || !question.setup().followUps().isEmpty()
            || question.turns().stream().anyMatch(turn -> turn.card() != null || !turn.actions().isEmpty() || turn.scheduled() || turn.newConversation())) {
            throw invalid(name, "setup.syntheticStore", "question " + question.id() + " has invalid syntheticStore or its expectation");
        }
        if (write) {
            return;
        }
        String prefix = "playbook:" + site + "#browser-";
        List<String> sections = question.expect().get(ExpectKeys.SECTIONS_READ);
        var order = question.expect().get(ExpectKeys.SYNTHETIC_ORDER);
        if (sections.isEmpty() && order != null && order.mayOmitKnowledge()) {
            return;
        }
        if (sections.stream().noneMatch(key -> key.startsWith(prefix))
            || sections.stream().anyMatch(key -> !key.startsWith(prefix) && !"playbook:browser#all".equals(key))) {
            throw invalid(name, "expect.sectionsRead", "question " + question.id() + " has mismatched synthetic sectionsRead");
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
            throw invalid(name, "turns[" + index + "].whileRunning", "question " + questionId + " sends a whileRunning turn first or with something other than text");
        }
        EvalTurn previous = turns.get(index - 1);
        if (previous.scheduled() || previous.whileRunning() || previous.card() != null || previous.delegatedAsk() != null || !previous.actions().isEmpty()) {
            throw invalid(name, "turns[" + index + "].whileRunning", "question " + questionId + " sends a whileRunning turn after a turn that is not a plain send");
        }
    }


    /** 준비의 단계와 칸 키는 프로필 칸 키이고, 칸 값은 화면 API 와 같은 검사를 지난다. 틀린 준비는 문항이 돌 때가 아니라 문항을 반영하고 읽을 때 막는다. */
    private static void profileSetup(String name, String questionId, EvalProfileSetup setup) {
        for (String key : setup.skipped()) {
            if (!OnboardingSteps.STEPS.contains(key)) {
                throw invalid(name, "setup.userProfile.skipped", "question " + questionId + " skips an unknown profile step " + key);
            }
        }
        for (String key : setup.asked()) {
            if (!OnboardingSteps.STEPS.contains(key)) {
                throw invalid(name, "setup.userProfile.asked", "question " + questionId + " marks an unknown profile field as asked " + key);
            }
        }
        int year = Year.now().getValue();
        for (var value : setup.values().byField().entrySet()) {
            UserProfileField field = value.getKey();
            try {
                UserProfileValues.check(field, value.getValue(), year);
            } catch (UserProfileRejectedException ex) {
                throw invalid(name, "setup.userProfile.values", "question " + questionId + " sets a profile value that fails the check " + field.key());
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


    private static InvalidDefinitionException invalid(String name, String field, String reason) {
        return new InvalidDefinitionException(name, field, reason);
    }


    /** {@code replyTo} 가 {@code index} 앞의 차례이고, 그 뒤부터 {@code index} 까지 새 대화로 넘긴 차례가 없다. */
    private static boolean repliesInSameConversation(List<EvalTurn> turns, int replyTo, int index) {
        return replyTo >= 0 && replyTo < index
            && turns.subList(replyTo + 1, index + 1).stream().noneMatch(EvalTurn::newConversation);
    }
}
