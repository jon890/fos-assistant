package com.bifos.assistant.finishedwork.application.dto;

import com.bifos.assistant.shared.contract.chat.FinishedWorkView;
import java.util.Map;

/**
 * 한 범위의 완료한 일과, 끝남인 맡긴 일마다 결과를 전한 답이다. 조회 도구가 읽는다.
 *
 * @param view 화면 응답과 같은 모양의 완료한 일
 * @param answers 맡긴 일 줄의 열쇠마다 결과를 전한 답. 범위 안에 끝났고 답이 있는 줄만 든다
 */
public record FinishedRange(FinishedWorkView view, Map<String, ResultAnswer> answers) {

    public FinishedRange {
        answers = Map.copyOf(answers);
    }
}
