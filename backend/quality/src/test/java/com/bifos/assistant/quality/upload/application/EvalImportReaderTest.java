package com.bifos.assistant.quality.upload.application;

import static com.bifos.assistant.quality.upload.application.EvalImportSamples.READER;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.changed;
import static com.bifos.assistant.quality.upload.application.EvalImportSamples.item;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.type.EvalCause;
import com.bifos.assistant.quality.upload.application.dto.EvalImport;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.ObjLongConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class EvalImportReaderTest {

    /** 로컬 결과에 섞일 수 있는 꾸민 글이다. 문장, 폴더 경로, 비밀값 모양이다. */
    private static final String SENTENCE = "답에 예약한 병원 이름이 없다";
    private static final String PATH = "/home/someone/work/project";
    private static final String SECRET = "Bearer abcdefghijklmnopqrstuvwxyz";

    private static final String HASH = "0a".repeat(32);

    /** 식별자의 모양과 겹치는 key 와 메일까지 넣는다. 모두 지어낸 값이다. */
    private static final List<String> REJECTED = List.of(SENTENCE, PATH, SECRET, "sk-made-up-key-for-this-test", "ghp_madeUpKeyForThisTest0123",
        "AKIA" + "MADEUPKEY0123456", "someone@example.com");


    @Test
    @DisplayName("문항의 회차와 규칙 이름, 멈춘 차례를 읽고 묶음은 모두 통과해야 통과로 센다")
    void readsRun() {
        EvalResult result = READER.read(changed(body -> {
        })).result();

        ItemResult failed = result.items().getLast();
        assertThat(result.items()).extracting(ItemResult::question).containsExactly("a", "a");
        assertThat(failed.rule()).isEqualTo("MISSING_TOOL");
        assertThat(failed.stoppedTurn()).isEqualTo(1);
        assertThat(result.bundles()).singleElement().satisfies(bundle -> {
            assertThat(bundle.status()).isEqualTo("FAILED");
            assertThat(bundle.passed()).isEqualTo(1);
            assertThat(bundle.ran()).isEqualTo(2);
            assertThat(bundle.errors()).isZero();
        });
        assertThat(result.cleaned()).as("이 서버에 비울 것이 없다").isTrue();
    }


    @Test
    @DisplayName("이름을 모르는 규칙 미달도 비서의 답 때문으로 센다")
    void keepsCauseOfUnnamedRule() {
        ItemResult failed = READER.read(changed(body -> item(body, 1).putNull("rule"))).result().items().getLast();

        assertThat(failed.cause()).isEqualTo(EvalCause.ANSWER);
        assertThat(failed.rule()).isNull();
    }


    @Test
    @DisplayName("버전은 비워 두고 돌린 글의 해시만 문항의 순서대로 넘기며, 요청이 적은 버전은 믿지 않는다")
    void leavesDefinitionVersionEmpty() {
        EvalImport read = READER.read(changed(body -> {
            item(body, 0).put("definitionVersion", 7);
            item(body, 1).putObject("definition").put("rev", 2).put("hash", HASH);
        }));

        assertThat(read.result().items()).extracting(ItemResult::definitionVersion).containsOnlyNulls();
        assertThat(read.definitionHashes()).containsExactly(Optional.empty(), Optional.of(HASH));
    }


    @Test
    @DisplayName("모르는 칸에 넣은 질문과 답, 경로, 비밀값은 저장할 결과에 남지 않는다")
    void dropsUnknownFields() {
        byte[] body = changed(request -> {
            request.put("host", PATH).put("branch", SECRET);
            item(request, 0).put("answer", SENTENCE).put("prompt", SENTENCE).put("conversationPublicId", SECRET);
            item(request, 1).putArray("failures").add(SENTENCE);
        });

        assertThat(EvalResult.write(READER.read(body).result())).doesNotContain(SENTENCE, PATH, SECRET);
    }


    static Stream<Arguments> textFields() {
        return Stream.of(
            field("commitSha", (body, text) -> body.put("commitSha", text)),
            field("plannedModel.provider", (body, text) -> body.putNull("tier").putObject("plannedModel").put("provider", text).put("model", "m")),
            field("plannedModel.model", (body, text) -> body.putNull("tier").putObject("plannedModel").put("provider", "p").put("model", text)),
            field("bundle", (body, text) -> item(body, 0).put("bundle", text)),
            field("question", (body, text) -> item(body, 0).put("question", text)),
            field("reasonCode", (body, text) -> item(body, 0).put("reasonCode", text)),
            field("rule", (body, text) -> item(body, 1).put("rule", text)),
            field("usage.currency", (body, text) -> usage(body).put("currency", text)),
            field("usage.errorCodes", (body, text) -> usage(body).putArray("errorCodes").add(text)),
            field("usage.served.provider", (body, text) -> served(body).put("provider", text)),
            field("usage.served.model", (body, text) -> served(body).put("model", text)),
            field("usage.served.reasoningEffort", (body, text) -> served(body).put("reasoningEffort", text)),
            field("usageByModel.provider", (body, text) -> byModel(body).put("provider", text)),
            field("usageByModel.model", (body, text) -> byModel(body).put("model", text)));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("textFields")
    @DisplayName("글이 들어갈 수 있는 칸은 문장이나 폴더 경로, 알려진 접두사의 key, 메일이면 통째로 거절하고 거절하는 글에 그 값을 넣지 않는다")
    void rejectsFreeText(String name, TextField field) {
        for (String text : REJECTED) {
            assertThatThrownBy(() -> READER.read(changed(body -> field.put(body, text)))).as(name + " " + text)
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(ex.getMessage()).doesNotContain(text);
                    assertThat(ex.getCause()).isNull();
                });
        }
    }


    static Stream<Arguments> brokenBodies() {
        return Stream.of(
            broken("번호가 없다", body -> body.remove("externalKey")),
            broken("끝난 때가 시작한 때보다 이르다", body -> body.put("finishedAt", "2026-12-18T00:00:00Z")),
            broken("끝난 때가 앞날이다", body -> body.put("finishedAt", "2026-12-21T00:00:00Z")),
            broken("시작한 때가 아주 멀다", body -> body.put("startedAt", "-999999999-01-01T00:00:00Z")),
            broken("문항이 시작한 때가 아주 멀다", body -> item(body, 0).put("startedAt", "+999999999-01-01T00:00:00Z")),
            broken("모델 이름의 빗금 뒤가 key 다", body -> served(body).put("model", "vendor/sk-made-up-key-for-this-test")),
            broken("문항이 없다", body -> body.putArray("items")),
            broken("회차가 1 부터 이어지지 않는다", body -> item(body, 1).put("attempt", 3)),
            broken("같은 회차가 두 번 있다", body -> item(body, 1).put("attempt", 1)),
            broken("돌린 글의 해시가 해시의 모양이 아니다", body -> item(body, 0).putObject("definition").put("rev", 1).put("hash", SENTENCE)),
            broken("돌린 글의 해시만 있고 rev 가 없다", body -> item(body, 0).putObject("definition").put("hash", HASH)),
            broken("돌린 글의 rev 가 0 이다", body -> item(body, 0).putObject("definition").put("rev", 0).put("hash", HASH)),
            broken("도는 중인 문항이다", body -> item(body, 0).put("status", "RUNNING")),
            broken("걸린 시간이 음수다", body -> item(body, 0).put("elapsedMs", -1)),
            broken("답한 모델의 목록에 빈 값이 있다", body -> usage(body).putArray("served").addNull()),
            broken("오류 코드의 목록에 빈 값이 있다", body -> usage(body).putArray("errorCodes").addNull()),
            broken("모델마다의 양에 빈 값이 있다", body -> item(body, 0).putArray("usageByModel").addNull()),
            broken("차례에 빈 값이 있다", body -> item(body, 0).putArray("turns").addNull()),
            broken("모르는 단계다", body -> body.put("tier", "UNKNOWN")),
            broken("단계와 모델을 함께 정했다", body -> body.putObject("plannedModel").put("provider", "p").put("model", "m")));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("brokenBodies")
    @DisplayName("값이 서로 맞지 않는 결과는 400 이다")
    void rejectsBroken(String name, Consumer<ObjectNode> change) {
        assertCode(changed(change), ErrorCode.VALIDATION_FAILED);
    }


    static Stream<Arguments> limits() {
        return Stream.of(
            limit("문항의 시간", EvalImportReader.MAX_ELAPSED_MS, (body, value) -> item(body, 0).put("elapsedMs", value)),
            limit("차례의 시간", EvalImportReader.MAX_ELAPSED_MS, (body, value) -> ((ObjectNode)item(body, 0).path("turns").get(0)).put("elapsedMs", value)),
            limit("실행 수", EvalImportReader.MAX_CALLS, (body, value) -> usage(body).put("executions", value)),
            limit("도구 호출 수", EvalImportReader.MAX_CALLS, (body, value) -> usage(body).put("toolCalls", value)),
            limit("입력 토큰", EvalImportReader.MAX_TOKENS, (body, value) -> usage(body).put("inputTokens", value)),
            limit("출력 토큰", EvalImportReader.MAX_TOKENS, (body, value) -> usage(body).put("outputTokens", value)),
            limit("비용", EvalImportReader.MAX_COST_MICROS, (body, value) -> usage(body).put("costMicros", value)),
            limit("모델의 실행 수", EvalImportReader.MAX_CALLS, (body, value) -> byModel(body).put("executions", value)),
            limit("모델의 입력 토큰", EvalImportReader.MAX_TOKENS, (body, value) -> byModel(body).put("inputTokens", value)),
            limit("모델의 출력 토큰", EvalImportReader.MAX_TOKENS, (body, value) -> byModel(body).put("outputTokens", value)),
            limit("모델의 비용", EvalImportReader.MAX_COST_MICROS, (body, value) -> byModel(body).put("costMicros", value)));
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("limits")
    @DisplayName("시간과 토큰, 비용, 호출 수는 칸마다 상한까지 받고 하나라도 넘으면 400 이다")
    void limitsNumbers(String name, long max, ObjLongConsumer<ObjectNode> field) {
        assertThat(READER.read(changed(body -> field.accept(body, max))).result().items()).hasSize(2);
        assertCode(changed(body -> field.accept(body, max + 1)), ErrorCode.VALIDATION_FAILED);
    }


    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "{", "{\"items\": [null]}"})
    @DisplayName("읽지 못하는 본문은 400 이다")
    void rejectsUnreadable(String body) {
        assertCode(body.getBytes(StandardCharsets.UTF_8), ErrorCode.VALIDATION_FAILED);
    }


    @Test
    @DisplayName("key 의 접두사가 낱말 가운데 있거나 이름이 긴 문항은 거절하지 않는다")
    void acceptsOrdinaryNames() {
        String longName = "task-suggest-shared-category-without-personal-failure-notice";

        assertThat(READER.read(changed(body -> item(body, 1).put("question", longName).put("attempt", 1))).result().items().getLast().question()).isEqualTo(longName);
    }


    @Test
    @DisplayName("문항은 1000개까지 받고 하나라도 넘으면 413 이다")
    void limitsItems() {
        assertThat(READER.read(withItems(1000)).result().items()).hasSize(1000);
        assertCode(withItems(1001), ErrorCode.QUALITY_EVAL_IMPORT_TOO_LARGE);
    }


    private static byte[] withItems(int count) {
        return changed(body -> {
            ArrayNode items = body.putArray("items");
            for (int attempt = 1; attempt <= count; attempt++) {
                items.addObject().put("bundle", "demo").put("question", "a").put("attempt", attempt).put("status", "PASSED").put("elapsedMs", 1);
            }
        });
    }


    private static void assertCode(byte[] body, ErrorCode code) {
        assertThatThrownBy(() -> READER.read(body)).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }


    private static ObjectNode usage(ObjectNode body) {
        return (ObjectNode)item(body, 0).path("usage");
    }


    private static ObjectNode served(ObjectNode body) {
        return (ObjectNode)usage(body).path("served").get(0);
    }


    private static ObjectNode byModel(ObjectNode body) {
        return (ObjectNode)item(body, 0).path("usageByModel").get(0);
    }


    private static Arguments field(String name, TextField field) {
        return Arguments.of(name, field);
    }


    private static Arguments limit(String name, long max, ObjLongConsumer<ObjectNode> field) {
        return Arguments.of(name, max, field);
    }


    private static Arguments broken(String name, Consumer<ObjectNode> change) {
        return Arguments.of(name, change);
    }


    /** 본문의 한 칸에 글을 넣는다. */
    @FunctionalInterface
    interface TextField {

        void put(ObjectNode body, String text);
    }
}
