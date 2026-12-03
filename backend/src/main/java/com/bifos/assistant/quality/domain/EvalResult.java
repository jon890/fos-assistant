package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 평가 한 번({@code kind} {@code EVAL})의 {@code quality_run.result_json} 이다(docs/features/admin/agent-quality/design.md 의 「저장:
 * {@code quality_run} 의 {@code EVAL}」). 질문과 답 본문은 담지 않는다.
 *
 * @param tier 실제로 쓴 모델 단계. 고르지 않았으면 평가 사용자에게 걸리는 기본 단계를 풀어 적는다
 * @param bundles 고른 묶음과, 끝난 뒤의 묶음 결과
 * @param items 문항 결과. 문항을 시작할 때 대화 번호와 함께 먼저 더한다
 * @param cleaned 모든 문항이 만든 것을 지웠으면 참. 거짓인 끝난 줄은 다음 시작과 하루 정리가 다시 비운다
 * @param isolatedAt 정리 기한이 지나 실행 슬롯을 놓은 시각. 남은 것은 문항 대화로 묶여 다시 비우기가 계속 찾는다. 관리자 응답에는 넣지 않는다
 */
public record EvalResult(String tier, List<BundleResult> bundles, List<ItemResult> items, boolean cleaned, Instant isolatedAt) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    public EvalResult {
        bundles = bundles == null ? List.of() : List.copyOf(bundles);
        items = items == null ? List.of() : List.copyOf(items);
    }


    /** 시작할 때의 빈 결과다. 묶음은 고른 id 만 적힌다. */
    public static EvalResult started(String tier, List<String> bundleIds) {
        return new EvalResult(tier, bundleIds.stream().map(BundleResult::pending).toList(), List.of(), false, null);
    }


    public EvalResult withItem(ItemResult item) {
        List<ItemResult> next = new ArrayList<>(items);
        next.removeIf(existing -> existing.sameQuestion(item));
        next.add(Objects.requireNonNull(item, "item"));
        return new EvalResult(tier, bundles, next, cleaned, isolatedAt);
    }


    public EvalResult withItems(UnaryOperator<ItemResult> change) {
        return new EvalResult(tier, bundles, items.stream().map(change).toList(), cleaned, isolatedAt);
    }


    public EvalResult withBundles(List<BundleResult> results) {
        return new EvalResult(tier, results, items, cleaned, isolatedAt);
    }


    public EvalResult markCleaned() {
        return new EvalResult(tier, bundles, items, true, isolatedAt);
    }


    /** 정리 기한이 지나 슬롯을 놓았다고 적는다. 처음 적은 시각을 남긴다. */
    public EvalResult markIsolated(Instant at) {
        return new EvalResult(tier, bundles, items, cleaned, isolatedAt != null ? isolatedAt : Objects.requireNonNull(at, "at"));
    }


    static String write(EvalResult result) {
        try {
            return JSON.writeValueAsString(result);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot write eval result", ex);
        }
    }


    static EvalResult read(String json) {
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
     * @param sourceListForm 출처 절이 없으면 null, 있으면 그 절이 {@code #} 제목 아래 {@code - [이름](주소)} 목록인지
     * @param bareUrls 코드 밖의 맨 주소와 링크 글자가 주소인 링크 수
     * @param repeatedSources 출처 절에서 같은 주소가 되풀이된 수
     * @param longParagraphs 네 문장 이상인 문단 수
     */
    public record FormatCheck(Boolean sourceListForm, int bareUrls, int repeatedSources, int longParagraphs) {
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
        AnswerScore answer) {

        public ItemResult {
            failures = failures == null ? List.of() : List.copyOf(failures);
            executionIds = executionIds == null ? List.of() : List.copyOf(executionIds);
            setupConversationIds = setupConversationIds == null ? List.of() : List.copyOf(setupConversationIds);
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


        /** 돌다 멈춘 문항을 실패로 닫은 모양이다. 대화 번호는 남겨 비우기가 다시 찾게 한다. */
        public ItemResult closedAs(String reason) {
            return new ItemResult(bundle, question, EvalItemStatus.FAILED, reason, List.of(), elapsedMs, startedAt, conversationId,
                conversationPublicId, executionIds, keep, setupConversationIds, null);
        }


        boolean sameQuestion(ItemResult other) {
            return bundle.equals(other.bundle) && question.equals(other.question);
        }


        /** 대화를 지운 뒤 남길 모양이다. 내부 번호는 남긴다. 비우기가 끝나지 않았으면 그 번호로 대화가 만든 것을 다시 찾는다. */
        public ItemResult withoutLinks() {
            return new ItemResult(bundle, question, status, reasonCode, failures, elapsedMs, startedAt, conversationId, null, List.of(), keep,
                setupConversationIds, answer);
        }
    }
}
