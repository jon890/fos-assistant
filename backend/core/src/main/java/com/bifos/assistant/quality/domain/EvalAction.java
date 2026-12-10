package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.EvalActionType;

/**
 * 차례 앞뒤의 화면 단추 동작 하나다. 칸은 종류마다 다르고 묶음을 읽을 때 검사한다(docs/features/admin/eval-screen-actions/design.md 의 「차례 동작」).
 *
 * @param when 차례를 보내기 전({@code before})인지 뒤({@code after})인지. 없으면 뒤다
 * @param press {@code follow-up-confirm} 의 단추. {@code done} 은 「끝냄」, {@code keep} 은 「끝내지 않기」 다
 * @param pick {@code ask-answer} 가 고를 선택지. {@code recommended}, {@code notRecommended}, 1부터 센 번호 가운데 하나다
 * @param text {@code ask-answer} 가 직접 쓸 답. {@code pick} 과 함께 적지 않는다
 */
public record EvalAction(EvalActionType type, ActionTiming when, String press, String pick, String text) {


    public static final String DONE = "done";
    public static final String KEEP = "keep";
    public static final String RECOMMENDED = "recommended";
    public static final String NOT_RECOMMENDED = "notRecommended";

    public EvalAction {
        when = when == null ? ActionTiming.AFTER : when;
    }
}
