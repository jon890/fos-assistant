package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 돈 문항들로 묶음 결과를 내는 규칙이다. 문항 하나의 판정은 항목별 테스트({@code quality.expect})가 본다. */
class EvalJudgeTest {

    @Test
    @DisplayName("묶음은 돈 문항의 85% 이상(올림)이면 통과이고 건너뛴 문항은 분모에서 빠진다")
    void bundleRatio() {
        PassRule rule = new PassRule(PassRule.RATIO, 0.85);

        assertThat(EvalJudge.bundleResult("b", rule, ran(12, 14)).status()).isEqualTo("PASSED");
        assertThat(EvalJudge.bundleResult("b", rule, ran(11, 14)).status()).isEqualTo("FAILED");
        List<ItemResult> withSkipped = new ArrayList<>(ran(11, 12));
        withSkipped.add(item(EvalItemStatus.SKIPPED, List.of()));
        assertThat(EvalJudge.bundleResult("b", rule, withSkipped)).isEqualTo(new BundleResult("b", "PASSED", 11, 12, 1, 0));
        assertThat(EvalJudge.bundleResult("b", rule, List.of()).status()).isEqualTo("FAILED");
    }


    @Test
    @DisplayName("동작 실패(ACTION_FAILED)는 까닭 문구가 있어도 판정까지 가지 못한 오류로 세어 비율을 넘어도 묶음이 통과하지 않는다")
    void actionFailureIsAnError() {
        List<ItemResult> items = new ArrayList<>(ran(10, 10));
        items.add(new ItemResult("b", "q-action", EvalItemStatus.FAILED, EvalRunner.ACTION_FAILED, List.of("1번째 차례 뒤 동작 approval-close: 닫을 실행하지 못한 승인이 없어요"),
            0, null, null, null, List.of(), false));

        BundleResult result = EvalJudge.bundleResult("b", new PassRule(PassRule.RATIO, 0.85), items);

        assertThat(EvalJudge.isError(items.getLast())).isTrue();
        assertThat(EvalJudge.isError(item(EvalItemStatus.FAILED, List.of("MISSING_TOOL:x")))).isFalse();
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.errors()).isEqualTo(1);
    }


    @Test
    @DisplayName("보내기나 읽기 오류, 시간 초과로 끝난 문항이 하나라도 있으면 비율을 넘어도 통과가 아니다")
    void errorsFailTheBundle() {
        List<ItemResult> items = new ArrayList<>(ran(10, 10));
        items.add(item(EvalItemStatus.TIMED_OUT, List.of()));

        BundleResult result = EvalJudge.bundleResult("b", new PassRule(PassRule.RATIO, 0.85), items);

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.errors()).isEqualTo(1);
    }


    private static List<ItemResult> ran(int passed, int total) {
        List<ItemResult> items = new ArrayList<>();
        for (int index = 0; index < total; index++) {
            items.add(index < passed ? item(EvalItemStatus.PASSED, List.of()) : item(EvalItemStatus.FAILED, List.of("MISSING_TOOL:x")));
        }
        return items;
    }


    private static ItemResult item(EvalItemStatus status, List<String> failures) {
        return new ItemResult("b", "q" + System.nanoTime(), status, null, failures, 0, null, null, null, List.of(), false);
    }
}
