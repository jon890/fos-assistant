package com.bifos.assistant.quality.application.dto;

import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalCause;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * 평가 한 번이다. 관리자 API, 품질 화면과 코디네이터의 실행 스크립트가 읽는다. 질문과 답 본문은 담지 않는다.
 *
 * @param status {@code RUNNING}, {@code PASSED}(고른 묶음이 모두 통과), {@code FAILED}
 * @param tier 실제로 쓴 모델 단계. 기본 단계가 정해지지 않았거나 모델을 고정했으면 null
 * @param model 평가가 고정한 모델. 단계로 돌았으면 null
 * @param cleaned 모든 문항이 만든 것을 지웠는가
 * @param bundles 고른 묶음과, 끝난 뒤의 묶음 결과
 * @param items 문항 결과. 도는 동안에는 시작했거나 끝난 문항만 있다
 * @param environmentError 통과하지 못한 문항이 있고 모두 평가 비서의 Control Plane 연결이 없던 환경 오류(까닭 {@code ENVIRONMENT})다. 규칙 미달과 섞이면
 * 거짓이고, 읽는 쪽은 문항의 까닭으로 「일부 환경 오류」 를 따로 본다
 * @param source 결과가 온 곳. 올린 결과({@code LOCAL})에는 같은 문항이 회차마다 한 줄씩 있을 수 있다
 */
public record EvalView(
    UUID publicId,
    String trigger,
    String status,
    String tier,
    Instant startedAt,
    Instant finishedAt,
    Long elapsedMs,
    int itemCount,
    int modelCallCount,
    Boolean modelCallsComplete,
    boolean cleaned,
    List<BundleView> bundles,
    List<ItemView> items,
    boolean environmentError,
    EvalResult.PinnedModel model,
    EvalRunSource source) {


    /** 환경 오류로 끝난 문항의 까닭 코드다. 실행기의 {@code EvalRunner.ENVIRONMENT} 와 같다. */
    public static final String ENVIRONMENT = "ENVIRONMENT";

    public EvalView {
        bundles = List.copyOf(bundles);
        items = List.copyOf(items);
    }


    public static EvalView of(QualityRun run) {
        EvalResult result = run.evalResult();
        List<Integer> attempts = result.attempts();
        return new EvalView(
            run.publicId(),
            run.trigger().name(),
            run.status().name(),
            result.tier(),
            run.startedAt(),
            run.finishedAt(),
            run.elapsedMs(),
            run.itemCount(),
            run.modelCallCount(),
            run.modelCallsComplete(),
            result.cleaned(),
            result.bundles().stream().map(BundleView::of).toList(),
            IntStream.range(0, attempts.size()).mapToObj(index -> ItemView.of(result.items().get(index), attempts.get(index))).toList(),
            onlyEnvironmentErrors(result.items()),
            result.model(),
            run.source());
    }


    private static boolean onlyEnvironmentErrors(List<EvalResult.ItemResult> items) {
        List<EvalResult.ItemResult> failed = items.stream()
            .filter(item -> item.status() == EvalItemStatus.FAILED || item.status() == EvalItemStatus.TIMED_OUT)
            .toList();
        return !failed.isEmpty() && failed.stream().allMatch(item -> ENVIRONMENT.equals(item.reasonCode()));
    }


    /**
     * 묶음 하나의 결과다.
     *
     * @param status 끝나기 전이면 null. {@code PASSED}, {@code FAILED}, 사람 비교만 남은 답변 품질 묶음은 {@code PENDING_COMPARE}. 옛 채점기를 지우기
     * 전에 끝난 줄에는 {@code EXTERNAL} 이 남아 있다
     * @param errors 보내기·읽기 오류나 시간 초과로 끝난 문항 수
     * @param answer 답변 품질 기준의 묶음 숫자. 다른 묶음은 null
     */
    public record BundleView(String id, String status, int passed, int ran, int skipped, int errors, EvalResult.AnswerSummary answer) {

        static BundleView of(EvalResult.BundleResult bundle) {
            return new BundleView(bundle.id(), bundle.status(), bundle.passed(), bundle.ran(), bundle.skipped(), bundle.errors(), bundle.answer());
        }
    }

    /**
     * 문항 하나의 결과다.
     *
     * @param status {@code RUNNING}, {@code PASSED}, {@code FAILED}, {@code TIMED_OUT}, {@code SKIPPED}
     * @param failures 규칙 미달의 고정 코드와 대상 이름
     * @param startedAt 문항을 시작한 시각. 날짜 문항의 판정이 쓴다
     * @param conversationPublicId 남겨 둔 평가 대화. 통과해 지웠거나 보관 기간이 지나면 null
     * @param answer 답변 품질 기준으로 판정한 문항의 숫자. 다른 묶음이나 판정까지 가지 못한 문항은 null
     * @param tag 묶음 파일의 문항 분류. 옛 기록은 null
     * @param usage 문항이 쓴 실행의 합(실제로 돈 모델, 도구 호출, 토큰, 금액, 실패 코드). 옛 기록과 돌지 않은 문항은 null
     * @param turns 시작한 차례들과 하던 일. 도는 문항이면 지금 자리다. 옛 기록은 빈 목록
     * @param usageByModel 모델마다의 합. 채점 모델은 {@code judge} 가 참인 줄로 따로 있다. 옛 기록은 빈 목록
     * @param cause 통과하지 못한 까닭의 나눔. 통과했거나 건너뛰었거나 도는 중이면 null
     * @param attempt 이 평가에서 같은 문항을 돌린 회차. 1 부터다. 한 평가의 문항은 묶음, 문항, 회차로 하나가 정해진다
     * @param definitionVersion 돈 문항 글의 버전. 적기 전의 기록이거나 버전을 찾지 못한 로컬 결과면 null
     */
    public record ItemView(
        String bundle,
        String question,
        String status,
        String reasonCode,
        List<String> failures,
        long elapsedMs,
        Instant startedAt,
        UUID conversationPublicId,
        List<Long> executionIds,
        boolean keep,
        EvalResult.AnswerScore answer,
        String tag,
        EvalResult.ItemUsage usage,
        List<EvalResult.TurnTrace> turns,
        List<EvalResult.ModelUsage> usageByModel,
        EvalCause cause,
        int attempt,
        Integer definitionVersion) {

        static ItemView of(EvalResult.ItemResult item, int attempt) {
            return new ItemView(item.bundle(), item.question(), item.status().name(), item.reasonCode(), item.failures(), item.elapsedMs(),
                item.startedAt(), item.conversationPublicId(), item.executionIds(), item.keep(), item.answer(), item.tag(), item.usage(),
                item.turns(), item.usageByModel(), item.cause(), attempt, item.definitionVersion());
        }
    }
}
