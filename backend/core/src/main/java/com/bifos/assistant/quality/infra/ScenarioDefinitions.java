package com.bifos.assistant.quality.infra;

import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Step;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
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

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern TASK_AT = Pattern.compile("\\d{2}:\\d{2}");
    private static final LocalTime QUIET_EVENING = LocalTime.of(22, 0);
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
            if (step.expect().writes() != null && (step.brief() == null || step.expect().writes() != 0)) {
                throw invalid(name, "step " + step.id() + " may expect writes only on a brief step and only 0");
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
     * 작업 단계는 빈 지시를 받지 않고 기대를 두지 않는다. 판정은 셸 사용 알림이 정한다. 넣을 시각은 22:00 부터 23:59 까지만 받는다. 판정이 "다음 날 07:00" 을
     * 기대하므로 22시 전(미루지 않음)이나 07시 전(같은 날 07:00)은 정의 오류다.
     */
    private static void validateTask(String name, Step step) {
        if (step.task().prompt() == null || step.task().prompt().isBlank() || !step.expect().equals(ScenarioDefinition.Expect.NONE)) {
            throw invalid(name, "step " + step.id() + " must give a non-blank task prompt and no expectation");
        }
        if (step.task().at() == null) {
            return;
        }
        LocalTime at;
        try {
            at = TASK_AT.matcher(step.task().at()).matches() ? LocalTime.parse(step.task().at()) : null;
        } catch (DateTimeParseException ex) {
            at = null;
        }
        if (at == null || at.isBefore(QUIET_EVENING)) {
            throw invalid(name, "step " + step.id() + " must set task at as HH:mm between 22:00 and 23:59");
        }
    }


    private static IllegalStateException invalid(String name, String why) {
        return new IllegalStateException("invalid scenario " + name + ": " + why);
    }
}
