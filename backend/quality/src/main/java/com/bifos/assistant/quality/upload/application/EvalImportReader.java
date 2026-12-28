package com.bifos.assistant.quality.upload.application;

import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.ModelUsage;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.overview.domain.EndedItem.QuestionKey;
import com.bifos.assistant.quality.upload.application.dto.EvalImport;
import com.bifos.assistant.quality.upload.application.dto.EvalImportRequest;
import com.bifos.assistant.quality.upload.application.dto.EvalImportRequest.Definition;
import com.bifos.assistant.quality.upload.application.dto.EvalImportRequest.Item;
import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 올라온 본문을 읽고 확인해 저장할 결과로 바꾼다.
 *
 * <p>글이 들어갈 수 있는 칸은 모두 식별자나 코드의 모양만 받는다. 문장이나 폴더 경로, 알려진 접두사의 key, 메일 주소가 든 결과는 통째로 거절한다. 로컬은 실제 사이트와 계정으로도 돌아 문장에
 * 개인 사실이 섞일 수 있다. 모르는 칸은 읽지 않으므로 저장되지 않는다. 거절하는 글에는 칸의 이름만 적고 받은 값을 넣지 않는다.
 */
@Component
@RequiredArgsConstructor
public class EvalImportReader {

    public static final int MAX_BYTES = 2 * 1024 * 1024;
    static final int MAX_ITEMS = 1000;
    private static final int MAX_PARTS = 100;

    /** 문항이나 차례 하나에 걸린 시간의 상한이다. 하루다. */
    static final long MAX_ELAPSED_MS = Duration.ofDays(1).toMillis();
    /** 한 칸의 토큰 상한이다. 잘못 적힌 값 하나가 합계를 망치거나 합이 넘치지 않게 한다. */
    static final long MAX_TOKENS = 1_000_000_000L;
    /** 한 칸의 금액 상한이다. 통화의 10만 단위다. */
    static final long MAX_COST_MICROS = 100_000_000_000L;
    /** 문항 하나의 실행이나 도구 호출 수의 상한이다. */
    static final int MAX_CALLS = 100_000;

    /** 개발자 컴퓨터의 시계가 이만큼 앞서는 것까지 받는다. */
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);

    /** 이보다 앞선 시각은 잘못 적힌 것이다. 평가가 생기기 전이고, 아주 먼 시각은 DB 가 담지 못한다. */
    private static final Instant EARLIEST = Instant.parse("2026-01-01T00:00:00Z");

    /** 이름이 남지 않은 규칙 미달이다. 규칙 이름의 모양이 아니라 화면에는 이름 없는 규칙으로 보인다. */
    static final String UNNAMED_RULE = "이름 없는 규칙";

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,99}");
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    private static final Pattern RULE = Pattern.compile("[A-Z][A-Z0-9_]{0,99}");
    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{40}");
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern PROVIDER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    /** 제공자가 이름 앞에 붙는 모델이 있어 빗금 하나까지 받는다. */
    private static final Pattern MODEL = Pattern.compile("(?=.{1,200}$)[A-Za-z0-9][A-Za-z0-9._:@-]*(?:/[A-Za-z0-9][A-Za-z0-9._:@-]*)?");
    private static final Pattern EFFORT = Pattern.compile("[a-z]{1,16}");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Clock clock;


    /**
     * @throws ApiException 문항이 너무 많으면 {@code QUALITY_EVAL_IMPORT_TOO_LARGE}, 읽지 못하거나 모양이 틀리면 {@code VALIDATION_FAILED}
     */
    public EvalImport read(byte[] body) {
        EvalImportRequest request = parse(body);
        require(request.externalKey() != null, "externalKey");
        require(possible(request.startedAt()) && possible(request.finishedAt()) && !request.finishedAt().isBefore(request.startedAt()),
            "startedAt and finishedAt");
        // 해시에는 우연히 전화번호 모양이 들 수 있어 모양만 본다
        require(request.commitSha() == null || COMMIT.matcher(request.commitSha()).matches(), "commitSha");
        planned(request);
        require(request.items() != null && !request.items().isEmpty(), "items");
        if (request.items().size() > MAX_ITEMS) {
            throw new ApiException(ErrorCode.QUALITY_EVAL_IMPORT_TOO_LARGE, "too many eval items");
        }
        Map<QuestionKey, Integer> attempts = new HashMap<>();
        List<ItemResult> items = request.items().stream().map(item -> item(item, attempts)).toList();
        List<BundleResult> bundles = items.stream().map(ItemResult::bundle).distinct().map(bundle -> bundle(bundle, items)).toList();
        // 만든 것이 이 서버에 없으므로 비울 것이 없는 결과로 적는다
        EvalResult result = new EvalResult(request.tier() == null ? null : request.tier().name(), bundles, items, true, null, request.plannedModel());
        List<Optional<String>> hashes = request.items().stream().map(item -> Optional.ofNullable(item.definition()).map(Definition::hash)).toList();
        return new EvalImport(request.externalKey(), micros(request.startedAt()), micros(request.finishedAt()), request.commitSha(), result, hashes);
    }


    private static EvalImportRequest parse(byte[] body) {
        EvalImportRequest request;
        try {
            request = JSON.readValue(body, EvalImportRequest.class);
        } catch (JacksonException ex) {
            // 원인에는 받은 값의 조각이 들 수 있어 잇지 않는다
            throw invalid("body");
        }
        require(request != null, "body");
        return request;
    }


    private static void planned(EvalImportRequest request) {
        PinnedModel model = request.plannedModel();
        if (model == null) {
            return;
        }
        require(request.tier() == null, "tier with plannedModel");
        required(PROVIDER, model.provider(), "plannedModel.provider");
        required(MODEL, model.model(), "plannedModel.model");
        optional(EFFORT, model.reasoningEffort(), "plannedModel.reasoningEffort");
    }


    private ItemResult item(Item item, Map<QuestionKey, Integer> attempts) {
        require(item != null, "items");
        required(ID, item.bundle(), "bundle");
        required(ID, item.question(), "question");
        int attempt = attempts.merge(new QuestionKey(item.bundle(), item.question()), 1, Integer::sum);
        require(Objects.equals(item.attempt(), attempt), "attempt");
        definition(item.definition());
        require(item.status() != null && item.status() != EvalItemStatus.RUNNING, "status");
        optional(CODE, item.reasonCode(), "reasonCode");
        optional(RULE, item.rule(), "rule");
        require(item.elapsedMs() != null && within(item.elapsedMs(), MAX_ELAPSED_MS), "elapsedMs");
        require(item.startedAt() == null || possible(item.startedAt()), "items.startedAt");
        usage(item.usage());
        List<ModelUsage> usageByModel = item.usageByModel() == null ? List.of() : item.usageByModel();
        require(usageByModel.size() <= MAX_PARTS, "usageByModel");
        usageByModel.forEach(EvalImportReader::modelUsage);
        List<TurnTrace> turns = item.turns() == null ? List.of() : item.turns();
        require(turns.size() <= MAX_PARTS, "turns");
        turns.forEach(this::turn);
        // 버전은 저장할 때 해시로 찾아 채운다. 찾지 못했다고 지금 버전으로 채우면 돌지 않은 글의 결과가 된다
        return new ItemResult(item.bundle(), item.question(), item.status(), item.reasonCode(), failures(item), item.elapsedMs(), item.startedAt(),
            null, null, null, false, null, null, null, item.usage(), null, null, turns, usageByModel, null);
    }


    private static void definition(Definition definition) {
        // 해시에는 우연히 전화번호 모양이 들 수 있어 모양만 본다
        require(definition == null || (definition.rev() != null && definition.rev() >= 1 && definition.hash() != null
            && HASH.matcher(definition.hash()).matches()), "definition");
    }


    /** 규칙 미달은 이름만 남긴다. 이름을 모르는 규칙 미달도 비서의 답 때문이라는 것은 남긴다. */
    private static List<String> failures(Item item) {
        if (item.rule() != null) {
            return List.of(item.rule());
        }
        return "RULES".equals(item.reasonCode()) ? List.of(UNNAMED_RULE) : List.of();
    }


    private static void usage(ItemUsage usage) {
        if (usage == null) {
            return;
        }
        require(within(usage.executions(), MAX_CALLS) && within(usage.toolCalls(), MAX_CALLS), "usage");
        require(within(usage.inputTokens(), MAX_TOKENS) && within(usage.outputTokens(), MAX_TOKENS), "usage tokens");
        require(usage.costMicros() == null || (within(usage.costMicros(), MAX_COST_MICROS) && usage.currency() != null), "usage.costMicros");
        optional(CURRENCY, usage.currency(), "usage.currency");
        require(usage.served().size() <= MAX_PARTS && usage.errorCodes().size() <= MAX_PARTS, "usage");
        for (ServedModel served : usage.served()) {
            optional(PROVIDER, served.provider(), "usage.served.provider");
            optional(MODEL, served.model(), "usage.served.model");
            optional(EFFORT, served.reasoningEffort(), "usage.served.reasoningEffort");
        }
        usage.errorCodes().forEach(code -> required(CODE, code, "usage.errorCodes"));
    }


    private static void modelUsage(ModelUsage usage) {
        require(usage != null && within(usage.executions(), MAX_CALLS) && within(usage.inputTokens(), MAX_TOKENS)
            && within(usage.outputTokens(), MAX_TOKENS) && (usage.costMicros() == null || within(usage.costMicros(), MAX_COST_MICROS)), "usageByModel");
        optional(PROVIDER, usage.provider(), "usageByModel.provider");
        optional(MODEL, usage.model(), "usageByModel.model");
    }


    private void turn(TurnTrace turn) {
        require(turn != null && turn.index() >= 1 && possible(turn.startedAt()) && turn.step() != null && turn.state() != null
            && turn.state() != EvalTurnState.RUNNING && (turn.elapsedMs() == null || within(turn.elapsedMs(), MAX_ELAPSED_MS)), "turns");
    }


    /** 묶음마다의 합이다. 로컬은 묶음의 일부만, 문항을 여러 번 돌릴 수 있어 묶음 파일의 통과 비율을 쓰지 않고 모두 통과해야 통과로 본다. */
    private static BundleResult bundle(String id, List<ItemResult> items) {
        List<ItemResult> own = items.stream().filter(item -> item.bundle().equals(id)).toList();
        List<ItemResult> ran = own.stream().filter(item -> item.status() != EvalItemStatus.SKIPPED).toList();
        int passed = (int)ran.stream().filter(item -> item.status() == EvalItemStatus.PASSED).count();
        int errors = (int)ran.stream().filter(item -> item.status() != EvalItemStatus.PASSED && item.failures().isEmpty()).count();
        return new BundleResult(id, !ran.isEmpty() && passed == ran.size() ? "PASSED" : "FAILED", passed, ran.size(), own.size() - ran.size(), errors);
    }


    /** 평가 DB 의 시각은 마이크로초까지다. 다시 올라온 결과를 저장된 값과 견줄 수 있게 먼저 맞춘다. */
    private static Instant micros(Instant at) {
        return at.truncatedTo(ChronoUnit.MICROS);
    }


    private static boolean within(long value, long max) {
        return value >= 0 && value <= max;
    }


    private boolean possible(Instant at) {
        return at != null && !at.isBefore(EARLIEST) && !at.isAfter(clock.instant().plus(CLOCK_SKEW));
    }


    private static void required(Pattern shape, String value, String field) {
        require(value != null && shape.matcher(value).matches() && !sensitive(value), field);
    }


    /** 식별자의 모양이어도 key 나 메일 주소일 수 있다. 모델 이름은 빗금 뒤도 따로 본다. */
    private static boolean sensitive(String value) {
        return PersonalDataPatterns.found(value) || Stream.of(value.split("/")).anyMatch(ToolDetailRedactor::startsWithKnownKey);
    }


    private static void optional(Pattern shape, String value, String field) {
        if (value != null) {
            required(shape, value, field);
        }
    }


    private static void require(boolean valid, String field) {
        if (!valid) {
            throw invalid(field);
        }
    }


    private static ApiException invalid(String field) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "invalid eval import: " + field);
    }
}
