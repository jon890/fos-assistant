package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.domain.EvalBundle;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 돈 문항들로 묶음 결과를 낸다(docs/features/admin/agent-quality/design.md 의 「판정」). 문항 하나의 판정은 기대 항목마다의 모듈({@code quality.expect})이 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class EvalJudge {

    /** 마지막 차례에 답 글이 없다. 하지 않은 것만 보는 규칙은 답이 없어도 모두 채워지므로 규칙을 보지 않고 판정까지 가지 못한 문항으로 둔다. */
    static final String NO_ANSWER = "NO_ANSWER";


    /**
     * 묶음 결과다. 건너뛴 문항은 분모에서 빼고, 돈 문항 수에 비율을 곱해 올린 수 이상 통과하면 통과다. 보내기·읽기 오류나 시간 초과로 끝난 문항이 하나라도
     * 있으면 옛 평가의 오류처럼 통과로 보지 않는다.
     */
    static BundleResult bundleResult(EvalBundle bundle, List<ItemResult> items) {
        return bundle.pass().answerQuality() ? AnswerQualityJudge.bundleResult(bundle, items) : bundleResult(bundle.id(), bundle.pass(), items);
    }


    /** 통과 문항 비율 묶음의 결과다. */
    static BundleResult bundleResult(String bundleId, PassRule rule, List<ItemResult> items) {
        List<ItemResult> ran = items.stream().filter(item -> item.status() != EvalItemStatus.SKIPPED).toList();
        int passed = (int)ran.stream().filter(item -> item.status() == EvalItemStatus.PASSED).count();
        int errors = (int)ran.stream().filter(EvalJudge::isError).count();
        int needed = (int)Math.ceil(ran.size() * rule.ratio() - 1e-9);
        boolean ok = errors == 0 && !ran.isEmpty() && passed >= needed;
        return new BundleResult(bundleId, ok ? "PASSED" : "FAILED", passed, ran.size(), items.size() - ran.size(), errors);
    }


    /**
     * 판정까지 가지 못한 문항이다. 규칙 미달({@code FAILED} 에 까닭 목록이 있는 것)은 오류가 아니다. 동작 실패({@code ACTION_FAILED})는 어느 동작이 왜
     * 실패했는지 까닭 목록에 남기지만 판정까지 가지 못한 것이라 오류로 센다(docs/features/admin/eval-screen-actions/design.md DECISION4).
     */
    static boolean isError(ItemResult item) {
        return item.status() == EvalItemStatus.TIMED_OUT
            || item.status() == EvalItemStatus.RUNNING
            || (item.status() == EvalItemStatus.FAILED && (item.failures().isEmpty() || EvalRunner.ACTION_FAILED.equals(item.reasonCode())));
    }
}
