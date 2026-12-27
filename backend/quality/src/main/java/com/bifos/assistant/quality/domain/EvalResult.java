package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.type.EvalCause;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.domain.type.EvalTurnStep;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 평가 한 번({@code kind} {@code EVAL})의 결과다. 질문과 답 본문은 담지 않는다. 저장할 때 문항은 {@code eval_item} 의 줄이 되고 나머지는
 * {@code eval_run.result_json} 에 남는다(docs/features/admin/admin-eval-service/design.md 의 「평가 DB」).
 *
 * @param tier 실제로 쓴 모델 단계. 고르지 않았으면 평가 사용자에게 걸리는 기본 단계를 풀어 적는다
 * @param bundles 고른 묶음과, 끝난 뒤의 묶음 결과
 * @param items 문항 결과. 문항을 시작할 때 대화 번호와 함께 먼저 더한다
 * @param cleaned 모든 문항이 만든 것을 지웠으면 참
 * @param isolatedAt 정리가 끝나기 전에 실행 슬롯을 놓은 시각. 관리자 응답에는 넣지 않는다
 * @param model 평가가 고정한 모델. 단계로 돈 평가면 null 이다. 이 칸이 생기기 전의 기록도 null 이다
 * @param cleanupAbandoned 다시 시도할 수 없는 삭제만 남아 정리를 중단했으면 참. 이 칸이 생기기 전의 기록은 거짓이다
 */
public record EvalResult(String tier, List<BundleResult> bundles, List<ItemResult> items, boolean cleaned, Instant isolatedAt, PinnedModel model,
    Boolean cleanupAbandoned) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    public EvalResult {
        bundles = bundles == null ? List.of() : List.copyOf(bundles);
        items = items == null ? List.of() : List.copyOf(items);
        cleanupAbandoned = Boolean.TRUE.equals(cleanupAbandoned);
    }


    public EvalResult(String tier, List<BundleResult> bundles, List<ItemResult> items, boolean cleaned, Instant isolatedAt) {
        this(tier, bundles, items, cleaned, isolatedAt, null);
    }


    public EvalResult(String tier, List<BundleResult> bundles, List<ItemResult> items, boolean cleaned, Instant isolatedAt, PinnedModel model) {
        this(tier, bundles, items, cleaned, isolatedAt, model, false);
    }


    /** 시작할 때의 빈 결과다. 묶음은 고른 id 만 적힌다. */
    public static EvalResult started(String tier, List<String> bundleIds) {
        return started(tier, null, bundleIds);
    }


    /** 모델을 고정한 평가가 시작할 때의 빈 결과다. 고정하지 않았으면 {@code model} 이 null 이다. */
    public static EvalResult started(String tier, PinnedModel model, List<String> bundleIds) {
        return new EvalResult(tier, bundleIds.stream().map(BundleResult::pending).toList(), List.of(), false, null, model, false);
    }


    /**
     * 같은 문항의 앞 줄을 이 줄로 바꾼다. 앞 줄의 {@code made} 는 이어 붙인다. 만든 것의 기록은 문항 줄을 다시 적어도 지워지면 안 된다. 지워지면 비우기가 그것을
     * 찾지 못한다. 차례를 적지 않은 줄이면 앞 줄의 {@code turns} 도 이어 둔다. 새 대화를 열며 줄을 다시 적어도 지난 차례가 남는다.
     */
    public EvalResult withItem(ItemResult item) {
        Objects.requireNonNull(item, "item");
        List<ItemResult> earlier = items.stream().filter(existing -> existing.sameQuestion(item)).toList();
        List<MadeThing> made = earlier.stream().flatMap(existing -> existing.made().stream()).toList();
        List<TurnTrace> turns = earlier.stream().flatMap(existing -> existing.turns().stream()).toList();
        List<ItemResult> next = new ArrayList<>(items);
        next.removeIf(existing -> existing.sameQuestion(item));
        next.add((item.turns().isEmpty() ? item.withTurns(turns) : item).afterMade(made));
        return new EvalResult(tier, bundles, next, cleaned, isolatedAt, model, cleanupAbandoned);
    }


    public EvalResult withItems(UnaryOperator<ItemResult> change) {
        return new EvalResult(tier, bundles, items.stream().map(change).toList(), cleaned, isolatedAt, model, cleanupAbandoned);
    }


    /** {@link #items} 의 자리마다 그 줄이 같은 문항의 몇 번째 회차인지다. 1 부터다. 이 서버가 돌린 평가는 문항마다 한 줄이라 모두 1 이다. */
    public List<Integer> attempts() {
        Map<List<String>, Integer> seen = new HashMap<>();
        return items.stream().map(item -> seen.merge(List.of(item.bundle(), item.question()), 1, Integer::sum)).toList();
    }


    /** 문항을 통째로 바꾼다. 문항을 따로 두는 저장소만 쓴다. */
    public EvalResult replaceItems(List<ItemResult> stored) {
        return new EvalResult(tier, bundles, stored, cleaned, isolatedAt, model, cleanupAbandoned);
    }


    public EvalResult withBundles(List<BundleResult> results) {
        return new EvalResult(tier, results, items, cleaned, isolatedAt, model, cleanupAbandoned);
    }


    public EvalResult markCleaned() {
        return new EvalResult(tier, bundles, items, true, isolatedAt, model, false);
    }


    /** 정리 기한이 지나 슬롯을 놓았다고 적는다. 처음 적은 시각을 남긴다. */
    public EvalResult markIsolated(Instant at) {
        return new EvalResult(tier, bundles, items, cleaned, isolatedAt != null ? isolatedAt : Objects.requireNonNull(at, "at"), model,
            cleanupAbandoned);
    }


    public EvalResult abandonCleanup(Instant at) {
        return new EvalResult(tier, bundles, items, false, isolatedAt != null ? isolatedAt : Objects.requireNonNull(at, "at"), model, true);
    }


    public boolean needsCleanup() {
        return !cleaned && !cleanupAbandoned;
    }


    public static String write(EvalResult result) {
        try {
            return JSON.writeValueAsString(result);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot write eval result", ex);
        }
    }


    public static EvalResult read(String json) {
        if (json == null || json.isBlank()) {
            return new EvalResult(null, List.of(), List.of(), false, null);
        }
        try {
            return JSON.readValue(json, EvalResult.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot read eval result", ex);
        }
    }


    /**
     * 평가가 고정한 모델이다. 문항 대화의 모든 실행이 이 값으로 돈다.
     *
     * @param reasoningEffort 고르지 않았으면 null 이고 그 모델의 기본 강도다
     */
    public record PinnedModel(String provider, String model, String reasoningEffort) {

        /** 이 모델이 아닌 provider 나 모델이 답한 실행이 있는가. */
        public boolean differsFrom(List<ServedModel> served) {
            return served.stream().anyMatch(other -> !Objects.equals(other.provider(), provider) || !Objects.equals(other.model(), model));
        }
    }

    /**
     * 실제로 돈 모델 하나다. 실행 줄에 적힌 값(Hermes 가 알려 준 실제 provider 와 모델)이다.
     */
    public record ServedModel(String provider, String model, String reasoningEffort) {
    }

    /**
     * 평가 문항 첫 차례의 응답 시간이다(응답 시간 추이 스펙 REQ11, DECISION32). 밀리초이고 관측하지 못한 지표는 null 이다.
     *
     * @param completedMs 성공했고 맡긴 결과가 모두 전해졌을 때만 있다
     */
    public record ItemTiming(Long firstDisplayMs, Long firstAnswerMs, Long completedMs) {
    }

    /**
     * 문항 하나가 쓴 실행의 합이다. 문항의 모든 대화(앞 대화 포함)의 루트와 자손 실행을 센다. 비교표의 시간 밖 숫자가 여기서 온다.
     *
     * @param executions 실행 줄 수(모델 호출 수)
     * @param toolCalls 끝난 도구 사건 수. Control Plane 도구와 Hermes 내장 도구를 모두 센다
     * @param inputTokens 입력 토큰 합. 적힌 값이 없으면 0 으로 센다
     * @param outputTokens 출력 토큰 합
     * @param costMicros 실제 청구액이 있으면 그 값, 없으면 환산액의 합. 하나도 적히지 않았으면 null
     * @param currency 금액의 통화. 금액이 없으면 null
     * @param served 실제로 돈 모델. 처음 나온 순서이고 겹치지 않는다
     * @param errorCodes 실패한 실행의 오류 코드. 무료 한도나 제공업체 장애를 품질 실패와 나눌 때 쓴다
     */
    public record ItemUsage(
        int executions,
        int toolCalls,
        long inputTokens,
        long outputTokens,
        Long costMicros,
        String currency,
        List<ServedModel> served,
        List<String> errorCodes) {

        public ItemUsage {
            served = served == null ? List.of() : List.copyOf(served);
            errorCodes = errorCodes == null ? List.of() : List.copyOf(errorCodes);
        }
    }

    /**
     * 문항이 쓴 실행 가운데 한 모델의 합이다.
     *
     * @param provider 실행 줄에 적힌 실제 provider. 모델을 정하기 전에 실패한 실행이면 null
     * @param costMicros 실제 청구액이 있으면 그 값, 없으면 환산액의 합. 하나도 적히지 않았거나 확정되지 않은 실행이 있으면 null
     * @param judge 답의 뜻을 채점한 모델이면 참. {@link ItemUsage} 에는 넣지 않은 실행이다
     */
    public record ModelUsage(String provider, String model, int executions, long inputTokens, long outputTokens, Long costMicros, boolean judge) {
    }

    /**
     * 문항의 차례 하나다. 질문과 답의 글은 담지 않는다.
     *
     * @param index 차례의 번호. 1 부터다
     * @param elapsedMs 차례에 걸린 시간. 판정한 시간은 넣지 않는다. 도는 중이거나 서버가 다시 떠 언제 멈췄는지 모르면 null
     * @param step 마지막으로 하던 일. 멈춘 차례에서는 멈춘 자리다
     */
    public record TurnTrace(int index, Instant startedAt, Long elapsedMs, EvalTurnState state, EvalTurnStep step) {

        /** 끝을 보지 못한 차례를 멈춘 것으로 닫은 모양이다. 언제 멈췄는지 모르므로 시간은 비운다. */
        TurnTrace closed() {
            return state == EvalTurnState.RUNNING ? new TurnTrace(index, startedAt, null, EvalTurnState.STOPPED, step) : this;
        }
    }

    /**
     * 묶음 하나의 결과다.
     *
     * @param passed 통과 문항 수. 끝나기 전이면 0
     * @param ran 돈 문항 수(건너뜀 제외)
     * @param skipped 자리 값이 없어 건너뛴 문항 수
     * @param errors 보내기나 읽기, 시간 초과로 끝난 문항 수. 분모에 들고 통과로 세지 않는다
     * @param status 끝나기 전이면 null, 끝나면 {@code PASSED} 나 {@code FAILED}. 답변 품질 기준이 규칙 기준을 넘으면 사람 비교가 남아
     * {@code PENDING_COMPARE} 다. 옛 TypeScript 채점기를 지우기 전에 끝난 줄에는 밖에서 채점한 묶음의 {@code EXTERNAL} 이 남아 있다
     * @param answer 답변 품질 기준의 묶음 숫자. 다른 묶음은 null
     */
    public record BundleResult(String id, String status, int passed, int ran, int skipped, int errors, AnswerSummary answer) {

        public BundleResult(String id, String status, int passed, int ran, int skipped, int errors) {
            this(id, status, passed, ran, skipped, errors, null);
        }


        static BundleResult pending(String id) {
            return new BundleResult(id, null, 0, 0, 0, 0);
        }
    }

    /**
     * 답변 품질 묶음의 규칙 숫자다. 기준은 docs/features/chat/answer-quality/spec.md 의 DECISION10 이 갖는다.
     *
     * @param sourcePassed 출처가 붙은 출처 문항 수
     * @param sourceTotal 돈 출처 문항 수
     * @param openLinks 열린 출처 링크 수
     * @param checkedLinks 열렸는지 확인한 링크 수(열림과 닫힘). 확인 못 한 링크는 뺀다
     * @param unknownLinks 확인 못 한 링크 수
     * @param datePassed 날짜 문항이 모두 그날 날짜로 답했는가
     * @param formatViolations 형식 참고 칸을 하나라도 어긴 문항 수. 통과 판정에 쓰지 않는다
     * @param formatChecked 형식을 본 문항 수
     * @param sourceLinks 출처 링크의 합. 참고 값이다
     * @param reasons 기준 미달 코드. 비면 규칙 기준을 넘었다
     */
    public record AnswerSummary(
        int sourcePassed,
        int sourceTotal,
        int openLinks,
        int checkedLinks,
        int unknownLinks,
        boolean datePassed,
        int formatViolations,
        int formatChecked,
        int sourceLinks,
        List<String> reasons) {

        public AnswerSummary {
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
        }
    }

    /**
     * 답변 품질 문항 하나의 판정 숫자다. 답 본문과 주소는 담지 않는다.
     *
     * @param check 문항이 본 것
     * @param passed 문항이 본 것({@code check})을 채웠는가. 문항의 통과는 보충 글 판정까지 더한 {@code AnswerQualityJudge.failures} 가 정한다
     * @param format 형식 참고 칸. 통과 판정에 쓰지 않는다
     * @param supplement 마지막 답이 앞 답을 가리키며 시작하는 보충 글이다(answer-quality 스펙 DECISION44). 이 칸을 더하기 전의 기록은 null 이다
     */
    public record AnswerScore(
        String check, boolean passed, int sourceLinks, int openLinks, int closedLinks, int unknownLinks, FormatCheck format, Boolean supplement) {
    }

    /**
     * 답의 형식 참고 칸이다. 세는 기준은 answer-quality spec DECISION30 이 갖는다.
     *
     * @param bareUrls 코드 밖의 맨 주소와 링크 글자가 주소인 링크 수
     */
    public record FormatCheck(int bareUrls) {
    }

    /**
     * 문항 하나의 결과다.
     *
     * @param conversationId 문항 대화의 내부 번호. 끊겨도 비울 대상을 찾게 시작할 때 적는다
     * @param conversationPublicId 남겨 둔 대화의 공개 식별자. 통과해 지웠거나 보관 기간이 지나면 null
     * @param executionIds 문항의 루트 실행 번호들. 대화를 지우면 빈 목록
     * @param keep 통과해도 대화를 보관 기간만큼 남기는 문항
     * @param failures 통과하지 못한 까닭의 고정 코드와 대상 이름. 답 본문은 담지 않는다
     * @param setupConversationIds 판정할 대화 앞에 문항이 쓴 대화의 내부 번호. 새 대화로 보내는 차례가 있는 문항만 갖는다. 비우기가 이 대화도 비운다
     * @param answer 답변 품질 기준으로 판정한 문항의 숫자. 판정까지 가지 못했거나 다른 묶음이면 null
     * @param tag 묶음 파일의 문항 분류. 비교표가 작업 유형으로 묶는다. 이 칸이 생기기 전의 기록은 null 이다
     * @param usage 문항이 쓴 실행의 합. 문항을 마칠 때 적는다. 돌지 않았거나 이 칸이 생기기 전의 기록은 null 이다
     * @param timing 문항 첫 차례의 첫 표시, 첫 글자, 완료 시간. 실행 전에 거절됐거나 이 칸이 생기기 전의 기록은 null 이다
     * @param made 문항의 동작이나 준비가 대화 밖에 만들거나 바꾼 것. 만들 때마다 바로 적어 끊겨도 다시 비우기가 찾게 한다. 대화 번호로 찾을 수 있는 것은 적지
     * 않는다(docs/features/admin/eval-screen-actions/design.md 의 「저장: eval_item.detail」)
     * @param turns 시작한 차례들. 차례를 시작하지 못했거나 이 칸이 생기기 전의 기록은 빈 목록이다
     * @param usageByModel 문항이 쓴 실행을 모델마다 나눈 합. 문항을 마칠 때 적는다. 이 칸이 생기기 전의 기록은 빈 목록이다
     * @param definitionVersion 돈 문항 글의 버전. 이 칸이 생기기 전의 기록은 null 이다
     */
    public record ItemResult(
        String bundle,
        String question,
        EvalItemStatus status,
        String reasonCode,
        List<String> failures,
        long elapsedMs,
        Instant startedAt,
        Long conversationId,
        UUID conversationPublicId,
        List<Long> executionIds,
        boolean keep,
        List<Long> setupConversationIds,
        AnswerScore answer,
        String tag,
        ItemUsage usage,
        ItemTiming timing,
        List<MadeThing> made,
        List<TurnTrace> turns,
        List<ModelUsage> usageByModel,
        Integer definitionVersion) {


        private static final String RULES = "RULES";
        private static final Pattern NAMED_RULE = Pattern.compile("([A-Z][A-Z0-9_]*)(?::.*)?", Pattern.DOTALL);

        public ItemResult {
            failures = failures == null ? List.of() : List.copyOf(failures);
            executionIds = executionIds == null ? List.of() : List.copyOf(executionIds);
            setupConversationIds = setupConversationIds == null ? List.of() : List.copyOf(setupConversationIds);
            made = made == null ? List.of() : List.copyOf(made);
            turns = turns == null ? List.of() : List.copyOf(turns);
            usageByModel = usageByModel == null ? List.of() : List.copyOf(usageByModel);
        }


        /** 문항이 대화 밖에 만든 것이 없는 결과다. */
        public ItemResult(String bundle, String question, EvalItemStatus status, String reasonCode, List<String> failures, long elapsedMs,
            Instant startedAt, Long conversationId, UUID conversationPublicId, List<Long> executionIds, boolean keep,
            List<Long> setupConversationIds, AnswerScore answer, String tag, ItemUsage usage, ItemTiming timing) {
            this(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId, executionIds, keep,
                setupConversationIds, answer, tag, usage, timing, null, null, null, null);
        }


        public ItemResult(String bundle, String question, EvalItemStatus status, String reasonCode, List<String> failures, long elapsedMs,
            Instant startedAt, Long conversationId, UUID conversationPublicId, List<Long> executionIds, boolean keep,
            List<Long> setupConversationIds, AnswerScore answer, String tag, ItemUsage usage) {
            this(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId, executionIds, keep,
                setupConversationIds, answer, tag, usage, null);
        }


        public ItemResult(String bundle, String question, EvalItemStatus status, String reasonCode, List<String> failures, long elapsedMs,
            Instant startedAt, Long conversationId, UUID conversationPublicId, List<Long> executionIds, boolean keep,
            List<Long> setupConversationIds, AnswerScore answer) {
            this(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId, executionIds, keep,
                setupConversationIds, answer, null, null);
        }


        /** 대화 하나로 도는 문항의 결과다. */
        public ItemResult(String bundle, String question, EvalItemStatus status, String reasonCode, List<String> failures, long elapsedMs,
            Instant startedAt, Long conversationId, UUID conversationPublicId, List<Long> executionIds, boolean keep) {
            this(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId, executionIds, keep,
                List.of(), null);
        }


        /** 판정할 대화 앞에 다른 대화를 쓴 문항의 결과다. 판정 숫자는 없다. */
        public ItemResult(String bundle, String question, EvalItemStatus status, String reasonCode, List<String> failures, long elapsedMs,
            Instant startedAt, Long conversationId, UUID conversationPublicId, List<Long> executionIds, boolean keep,
            List<Long> setupConversationIds) {
            this(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId, executionIds, keep,
                setupConversationIds, null);
        }


        /** 비울 대화의 내부 번호다. 앞 대화를 먼저, 판정한 대화를 끝에 둔다. */
        public List<Long> conversationIds() {
            List<Long> ids = new ArrayList<>(setupConversationIds);
            if (conversationId != null) {
                ids.add(conversationId);
            }
            return ids;
        }


        /** 통과하지 못한 까닭의 나눔이다. 통과했거나 건너뛰었거나 도는 중이면 null 이다. */
        public EvalCause cause() {
            boolean notPassed = status == EvalItemStatus.FAILED || status == EvalItemStatus.TIMED_OUT;
            return notPassed ? EvalCause.of(reasonCode, !failures.isEmpty()) : null;
        }


        /** 처음 어긴 규칙의 이름이다. 규칙 미달이 아니거나 처음 까닭이 {@code 이름} 이나 {@code 이름:대상} 꼴이 아니라 문장이면 null 이다. */
        public String rule() {
            if (!RULES.equals(reasonCode) || failures.isEmpty()) {
                return null;
            }
            Matcher named = NAMED_RULE.matcher(failures.getFirst());
            return named.matches() ? named.group(1) : null;
        }


        /** 멈춘 차례의 번호다. 멈춘 차례가 없거나 차례를 적기 전의 기록이면 null 이다. */
        public Integer stoppedTurn() {
            return turnIn(EvalTurnState.STOPPED);
        }


        /** 지금 도는 차례의 번호다. 도는 차례가 없으면 null 이다. */
        public Integer runningTurn() {
            return turnIn(EvalTurnState.RUNNING);
        }


        private Integer turnIn(EvalTurnState state) {
            return turns.stream().filter(turn -> turn.state() == state).map(TurnTrace::index).findFirst().orElse(null);
        }


        /** 돌다 멈춘 문항을 실패로 닫은 모양이다. 대화 번호는 남겨 비우기가 다시 찾게 하고, 도는 차례는 하던 일을 남긴 채 멈춘 것으로 닫는다. */
        public ItemResult closedAs(String reason) {
            return new ItemResult(bundle, question, EvalItemStatus.FAILED, reason, List.of(), elapsedMs, startedAt, conversationId,
                conversationPublicId, executionIds, keep, setupConversationIds, null, tag, usage, timing, made,
                turns.stream().map(TurnTrace::closed).toList(), usageByModel, definitionVersion);
        }


        /** 문항 첫 차례의 시간을 붙인 모양이다. */
        public ItemResult withTiming(ItemTiming value) {
            return new ItemResult(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId,
                executionIds, keep, setupConversationIds, answer, tag, usage, value, made, turns, usageByModel, definitionVersion);
        }


        /** 차례의 기록을 바꾼 모양이다. */
        public ItemResult withTurns(List<TurnTrace> value) {
            return new ItemResult(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId,
                executionIds, keep, setupConversationIds, answer, tag, usage, timing, made, value, usageByModel, definitionVersion);
        }


        /** 모델마다의 합을 붙인 모양이다. */
        public ItemResult withUsageByModel(List<ModelUsage> value) {
            return new ItemResult(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId,
                executionIds, keep, setupConversationIds, answer, tag, usage, timing, made, turns, value, definitionVersion);
        }


        /** 돈 문항 글의 버전을 붙인 모양이다. */
        public ItemResult withDefinitionVersion(Integer value) {
            return new ItemResult(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId,
                executionIds, keep, setupConversationIds, answer, tag, usage, timing, made, turns, usageByModel, value);
        }


        public boolean sameQuestion(ItemResult other) {
            return bundle.equals(other.bundle) && question.equals(other.question);
        }


        /** 대화를 지운 뒤 남길 모양이다. 내부 번호와 응답 시간은 남긴다. 비우기가 끝나지 않았으면 그 번호로 대화가 만든 것을 다시 찾는다. */
        public ItemResult withoutLinks() {
            return new ItemResult(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, null, List.of(), keep,
                setupConversationIds, answer, tag, usage, timing, made, turns, usageByModel, definitionVersion);
        }


        /** 만든 것 하나를 더한 모양이다. */
        public ItemResult withMade(MadeThing thing) {
            List<MadeThing> next = new ArrayList<>(made);
            if (!next.contains(thing)) {
                next.add(thing);
            }
            return new ItemResult(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId,
                executionIds, keep, setupConversationIds, answer, tag, usage, timing, next, turns, usageByModel, definitionVersion);
        }


        /** 앞 줄이 적은 {@code made} 를 앞에 두고 이 줄의 것을 잇는다. 같은 것은 한 번만 둔다. */
        ItemResult afterMade(List<MadeThing> earlier) {
            if (earlier.isEmpty()) {
                return this;
            }
            List<MadeThing> merged = new ArrayList<>(earlier);
            made.stream().filter(thing -> !merged.contains(thing)).forEach(merged::add);
            return new ItemResult(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, conversationPublicId,
                executionIds, keep, setupConversationIds, answer, tag, usage, timing, merged, turns, usageByModel, definitionVersion);
        }
    }

    /**
     * 문항이 대화 밖에 만들거나 바꾼 것 하나다. 비우기가 종류마다 되돌린다(docs/features/admin/eval-screen-actions/design.md 의 「비우기」).
     *
     * @param kind 종류. 비우기가 아는 종류만 적는다
     * @param id 종류 안에서 그것을 찾는 값
     */
    public record MadeThing(String kind, String id) {
    }
}
