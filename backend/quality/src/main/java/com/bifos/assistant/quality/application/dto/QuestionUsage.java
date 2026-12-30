package com.bifos.assistant.quality.application.dto;

import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.ModelUsage;
import java.util.List;

/**
 * 문항 하나가 쓴 실행의 합과 모델마다의 합이다. 같은 실행 줄을 한 번 읽어 함께 센다.
 *
 * @param answersConfirmed 화면 판단 등을 제외한 답변 실행에서 모델을 모두 확인했는가
 * @param judgesConfirmed 의미 채점 실행에서 모델을 모두 확인했는가
 * @param usage 채점 모델을 뺀 합. 실행이 끝나지 않아 세지 못했으면 null
 * @param byModel 모델마다의 합. 채점 모델은 {@code judge} 가 참인 줄로 따로 있다
 */
public record QuestionUsage(ItemUsage usage, List<ModelUsage> byModel, boolean answersConfirmed, boolean judgesConfirmed) {


    public static final QuestionUsage UNKNOWN = new QuestionUsage(null, List.of(), false, false);

    public QuestionUsage {
        byModel = List.copyOf(byModel);
    }
}
