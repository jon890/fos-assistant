package com.bifos.assistant.proactive.check.application.dto;

import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;

/**
 * 한 종류가 모델의 마지막 답을 받아 정한 결과다.
 *
 * @param answer 대화에 남길 글
 * @param invalidReason 결과 블록을 읽지 못한 까닭. {@code outcome} 이 {@code INVALID_RESULT} 일 때만 있다
 * @param report 살펴보기 줄에 적을 보고. 보고를 남기지 않으면 null
 * @param material 기본 대화에 남길 결과 메시지의 재료. 블록을 읽지 못했거나 결과 메시지를 남기지 않는 종류면 null
 * @param event 결과 메시지가 출처로 쓸 새 사건 항목. 사건 실행이 아니면 null
 */
public record CheckKindAnswer(CheckAnswer answer, CheckOutcome outcome, CheckInvalidReason invalidReason, CheckReport report,
    CheckResultMaterial material, EventBatch event) {


    /** 답과 결과만 있고 보고와 결과 메시지는 남기지 않는다. */
    public static CheckKindAnswer of(CheckAnswer answer, CheckOutcome outcome) {
        return new CheckKindAnswer(answer, outcome, null, null, null, null);
    }


    /** 대화에 아무것도 남기지 않고 결과만 적는다. */
    public static CheckKindAnswer quiet(CheckOutcome outcome, CheckInvalidReason invalidReason) {
        return new CheckKindAnswer(new CheckAnswer("", false, true), outcome, invalidReason, null, null, null);
    }
}
