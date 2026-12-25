package com.bifos.assistant.feedback.domain;

import com.bifos.assistant.feedback.domain.type.MaintenanceMode;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

/**
 * 정비 사건의 근거({@code decision_feedback_event.detail})다. 제목과 본문은 담지 않는다.
 *
 * <p>보관 사건은 규칙 버전과 모드와 그때의 신호 값({@code evidence})을 담는다. 옛 확인 사건은 확인한 후보 사건의 번호({@code candidateId})를
 * 담는다. 신호 값의 이름은 규칙이 정하므로 규칙이 바뀌어도 스키마는 그대로다(ADR-20261015 / memory-maintenance).
 *
 * @param ruleVersion 보관한 규칙의 버전. 옛 확인 사건은 null
 * @param mode 모드. 옛 확인 사건은 null
 * @param evidence 그때의 신호 값. 규칙 버전마다 칸이 달라 저장한 JSON 그대로 둔다. 지금 규칙의 칸은 규칙이 타입으로 갖는다. 옛 확인 사건은 null
 * @param candidateId 옛 확인 사건이 확인한 후보 사건의 번호. 그 밖은 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MaintenanceDetail(Integer ruleVersion, MaintenanceMode mode, JsonNode evidence, Long candidateId) {

    public static MaintenanceDetail applied(int ruleVersion, JsonNode evidence) {
        return new MaintenanceDetail(ruleVersion, MaintenanceMode.APPLY, evidence, null);
    }
}
