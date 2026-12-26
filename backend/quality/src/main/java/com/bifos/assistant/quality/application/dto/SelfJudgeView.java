package com.bifos.assistant.quality.application.dto;

import java.util.List;

/**
 * 관리자 본인 대화를 평가 기대로 판정한 결과다. 대화 본문과 개인 정보는 넣지 않고 판정 코드만 낸다.
 *
 * @param passed 모든 기대를 채웠는가
 * @param failures 채우지 못한 기대의 판정 코드. 묶음 평가의 문항 실패 코드와 같은 모양이다
 */
public record SelfJudgeView(boolean passed, List<String> failures) {
    public SelfJudgeView {
        failures = failures == null ? List.of() : List.copyOf(failures);
    }
}
