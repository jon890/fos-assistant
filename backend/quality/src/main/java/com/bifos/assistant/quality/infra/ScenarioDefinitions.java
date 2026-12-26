package com.bifos.assistant.quality.infra;

import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioDefinition.PastAsk;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Step;
import com.bifos.assistant.quality.domain.ScenarioDefinition.TaskFire;
import com.bifos.assistant.quality.expect.domain.SucceededToolItem;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 시나리오 정의 파일을 기동 때 모두 읽고 검사한다(docs/features/admin/scenario-checks/flow.md 의 "정의 파일").
 *
 * <p>틀린 파일이 하나라도 있으면 기동을 멈춘다. 틀린 정의가 조용히 빠지면 흐름을 확인하지 않은 것을 모른다.
 */
@Component
public class ScenarioDefinitions {

    static final String LOCATION = "classpath*:quality/scenarios/";

    /** 지난 부탁은 비서 제안이 보는 30일 안에 둔다. */
    private static final int PAST_ASK_MAX_DAYS = 29;
    private static final Pattern TIME = Pattern.compile("([01][0-9]|2[0-3]):[0-5][0-9]");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .build();

    private final Map<String, ScenarioDefinition> definitions;


    public ScenarioDefinitions(ResourceLoader loader) {
        this.definitions = load(new PathMatchingResourcePatternResolver(loader), LOCATION);
    }


    /** id 순이다. */
    public List<ScenarioDefinition> all() {
        return List.copyOf(definitions.values());
    }


    public Optional<ScenarioDefinition> find(String id) {
        return Optional.ofNullable(definitions.get(id));
    }


    private static Map<String, ScenarioDefinition> load(ResourcePatternResolver resolver, String location) {
        Resource[] files;
        try {
            files = resolver.getResources(location + "*.json");
        } catch (IOException ex) {
            throw new IllegalStateException("cannot list scenarios at " + location, ex);
        }
        Map<String, ScenarioDefinition> byId = new TreeMap<>();
        for (Resource file : files) {
            ScenarioDefinition definition = read(file);
            if (byId.put(definition.id(), definition) != null) {
                throw invalid(definition.id() + ".json", "duplicate scenario id");
            }
        }
        if (byId.isEmpty()) {
            throw new IllegalStateException("no scenarios at " + location);
        }
        return byId;
    }


    private static ScenarioDefinition read(Resource file) {
        String name = file.getFilename() == null ? "?" : file.getFilename();
        ScenarioDefinition definition;
        try (InputStream in = file.getInputStream()) {
            definition = JSON.readValue(in, ScenarioDefinition.class);
        } catch (IOException | JacksonException ex) {
            throw new IllegalStateException("cannot read scenario " + name + ": " + ex.getMessage(), ex);
        }
        validate(name, definition);
        return definition;
    }


    static void validate(String name, ScenarioDefinition definition) {
        String expectedId = name.endsWith(".json") ? name.substring(0, name.length() - ".json".length()) : name;
        if (definition.id() == null || !definition.id().equals(expectedId) || !ID.matcher(definition.id()).matches()) {
            throw invalid(name, "id must equal the file name and use lowercase letters, digits and hyphens");
        }
        if (definition.title() == null || definition.title().isBlank() || definition.version() <= 0) {
            throw invalid(name, "title is empty or version is not positive");
        }
        if (!ScenarioDefinition.CHAT.equals(definition.environment()) || definition.stepTimeoutMinutes() <= 0) {
            throw invalid(name, "environment must be chat and stepTimeoutMinutes positive");
        }
        if (definition.steps().isEmpty()) {
            throw invalid(name, "steps are empty");
        }
        Set<String> ids = new HashSet<>();
        for (Step step : definition.steps()) {
            if (step.id() == null || !ID.matcher(step.id()).matches() || !ids.add(step.id())) {
                throw invalid(name, "step id is missing, malformed or duplicated: " + step.id());
            }
            int actions = (step.send() == null ? 0 : 1) + (step.press() == null ? 0 : 1) + (step.brief() == null ? 0 : 1)
                + (step.task() == null ? 0 : 1);
            if (actions != 1 || (step.send() != null && step.send().isBlank())) {
                throw invalid(name, "step " + step.id() + " must have exactly one of send, press, brief and task");
            }
            if (step.task() != null) {
                validateTask(name, step);
            }
            boolean scheduled = step.task() != null && step.task().suggest() == null;
            if (step.expect().writes() != null && (step.brief() == null && !scheduled || step.expect().writes() != 0)) {
                throw invalid(name, "step " + step.id() + " may expect writes only on a brief or scheduled task step and only 0");
            }
            if (step.expect().newFollowUps() != null && (!scheduled || step.expect().newFollowUps() < 0)) {
                throw invalid(name, "step " + step.id() + " may expect newFollowUps only on a scheduled task step and not below 0");
            }
            if (!step.expect().toolsSucceeded().isEmpty() && (!scheduled || SucceededToolItem.anywhere().problem(step.expect().toolsSucceeded()) != null)) {
                throw invalid(name, "step " + step.id() + " may expect toolsSucceeded only on a scheduled task step and without empty names");
            }
            if (step.brief() != null && (step.brief().news().isEmpty() || step.brief().news().stream().anyMatch(line -> line == null || line.isBlank())
                || step.expect().card() != null || step.expect().cardStatus() != null)) {
                throw invalid(name, "step " + step.id() + " must brief non-blank news and expect only a meaning");
            }
            if (step.press() != null && !ScenarioDefinition.CARD_BUTTONS.getOrDefault(step.press().card(), List.of()).contains(step.press().value())) {
                throw invalid(name, "step " + step.id() + " presses an unknown card or button");
            }
            if (step.expect().card() != null && !ScenarioDefinition.CARD_BUTTONS.containsKey(step.expect().card())) {
                throw invalid(name, "step " + step.id() + " expects an unknown card");
            }
        }
    }


    /**
     * 작업 단계는 빈 지시를 받지 않고 카드를 기대하지 않는다. 기대가 없으면 셸 알림이 없는지로 판정한다. 비서 제안은 지시와 스킬 대신 지난 부탁을 받고 뜻을 꼭 기대한다.
     */
    private static void validateTask(String name, Step step) {
        TaskFire task = step.task();
        if (step.expect().card() != null || step.expect().cardStatus() != null) {
            throw invalid(name, "step " + step.id() + " is a task step and must not expect a card");
        }
        if (task.suggest() == null) {
            if (blank(task.prompt()) || task.skill() != null && (blank(task.skill()) || step.expect().equals(ScenarioDefinition.Expect.NONE))) {
                throw invalid(name, "step " + step.id() + " must give a non-blank task prompt, and a delegated skill needs an expectation");
            }
            return;
        }
        if (task.prompt() != null || task.skill() != null || blank(step.expect().meaning())) {
            throw invalid(name, "step " + step.id() + " suggests, so it takes no prompt or skill and must expect a meaning");
        }
        for (PastAsk ask : task.suggest().asks()) {
            if (ask.daysAgo() < 1 || ask.daysAgo() > PAST_ASK_MAX_DAYS || blank(ask.text()) || ask.at() == null || !TIME.matcher(ask.at()).matches()) {
                throw invalid(name, "step " + step.id() + " has a past ask without text, HH:mm or daysAgo from 1 to " + PAST_ASK_MAX_DAYS);
            }
        }
    }


    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }


    private static IllegalStateException invalid(String name, String why) {
        return new IllegalStateException("invalid scenario " + name + ": " + why);
    }
}
