package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.question.application.service.DeployedBundles;
import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 로컬 스택의 Control Plane 이 뜰 때 읽는 묶음을 모두 읽어 본다. 운영은 로컬 전용 문항을 빼고 읽으므로, 그 문항의 틀린 기대값은 로컬 스택을 띄울 때에야 드러난다.
 */
class LocalBundlesTest {

    private static final JsonMapper JSON = new JsonMapper();


    @Test
    @DisplayName("로컬 전용 문항은 시나리오의 기대값과 통과 기준으로 읽고, 나머지는 원본 묶음 그대로 읽는다. 쉬는 문항은 시나리오에 없다")
    void loadsEveryLocalQuestion(@TempDir Path folder) throws IOException {
        var resolver = new PathMatchingResourcePatternResolver();
        List<ObjectNode> sources = new ArrayList<>();
        for (Resource file : resolver.getResources("classpath:quality/bundles/*.json")) {
            try (InputStream input = file.getInputStream()) {
                sources.add((ObjectNode)JSON.readTree(input));
            }
        }
        List<String> expected = new ArrayList<>();
        List<String> localOnly = new ArrayList<>();
        List<String> resting = new ArrayList<>();
        for (ObjectNode source : sources) {
            for (JsonNode question : source.path("questions")) {
                String id = question.path("id").asString();
                // 쉬는 문항은 묶음을 읽을 때 빠진다
                if (question.path("resting").asBoolean(false)) {
                    resting.add(id);
                } else {
                    (question.path("local").asBoolean(false) ? localOnly : expected).add(id);
                }
            }
        }
        List<String> selected = new ArrayList<>();
        for (ObjectNode source : sources) {
            Files.writeString(folder.resolve(source.path("id").asString() + ".json"), source.toString());
            for (var scenario : source.path("localScenarios").properties()) {
                writeScenario(folder, sources, source, scenario.getKey(), scenario.getValue(), selected);
            }
        }

        List<EvalBundle> bundles = DeployedBundles.load(folder.toUri().toString()).all();

        assertThat(selected).as("시나리오에 없는 로컬 전용 문항은 아무도 읽어 보지 않는다").containsAll(localOnly);
        assertThat(selected).as("쉬는 문항은 시나리오에서도 뺀다").doesNotContainAnyElementsOf(resting);
        assertThat(localOnly).contains("no-verbatim-copy", "judge-met-behind");
        assertThat(bundles).hasSizeGreaterThan(sources.size());
        assertThat(bundles.stream().flatMap(bundle -> bundle.questions().stream()).map(EvalQuestion::id).toList()).containsAll(
            expected.stream().filter(id -> !id.contains("{")).toList());
    }


    /** 로컬 실행기({@code quality-bundles.ts})처럼 고른 문항에 시나리오의 기대값과 통과 기준을 얹어 묶는다. */
    private static void writeScenario(Path folder, List<ObjectNode> sources, ObjectNode owner, String name, JsonNode scenario, List<String> selected) throws IOException {
        if (!scenario.has("questions")) {
            return;
        }
        ObjectNode bundle = JSON.createObjectNode();
        String id = "local-" + name;
        bundle.put("id", id).put("title", scenario.path("title").asString());
        for (String key : List.of("timeoutMinutes", "pass")) {
            JsonNode value = scenario.has(key) ? scenario.path(key) : owner.path(key);
            if (!value.isMissingNode()) {
                bundle.set(key, value);
            }
        }
        var questions = bundle.putArray("questions");
        for (JsonNode ref : scenario.path("questions")) {
            selected.add(ref.isString() ? ref.asString() : ref.path("question").asString());
            questions.add(select(sources, owner, ref));
        }
        Files.writeString(folder.resolve(id + ".json"), bundle.toString());
    }


    private static ObjectNode select(List<ObjectNode> sources, ObjectNode owner, JsonNode ref) {
        String questionId = ref.isString() ? ref.asString() : ref.path("question").asString();
        String bundleId = ref.path("bundle").asString(owner.path("id").asString());
        ObjectNode question = (ObjectNode)sources.stream().filter(source -> source.path("id").asString().equals(bundleId))
            .flatMap(source -> source.path("questions").valueStream())
            .filter(item -> item.path("id").asString().equals(questionId))
            .findFirst().orElseThrow().deepCopy();
        question.remove("local");
        for (String key : List.of("id", "tag")) {
            if (ref.has(key)) {
                question.set(key, ref.path(key));
            }
        }
        if (ref.path("omitActions").asBoolean(false)) {
            question.path("turns").forEach(turn -> ((ObjectNode)turn).remove("actions"));
        }
        if (ref.path("expect").isObject()) {
            question.withObject("expect").setAll((ObjectNode)ref.path("expect"));
        }
        return question;
    }
}
