package com.bifos.assistant.feedback.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

/**
 * 정비 사건의 근거({@code decision_feedback_event.detail})다. 제목과 본문은 담지 않는다.
 *
 * <p>보관 사건은 규칙 버전과 모드와 그때의 신호 값({@code evidence})을 담는다. 옛 확인 사건은 확인한 후보 사건의 번호({@code candidateId})를
 * 담는다. 신호 값의 이름은 규칙이 정하므로 규칙이 바뀌어도 스키마는 그대로다(ADR-20261015 / memory-maintenance).
 *
 * @param ruleVersion 보관한 규칙의 버전. 옛 확인 사건은 null
 * @param mode 모드. 바로 보관은 {@code APPLY}, 옛 후보는 {@code PROPOSE}. 옛 확인 사건은 null
 * @param evidence 그때의 신호 값. 옛 확인 사건은 null
 * @param candidateId 옛 확인 사건이 확인한 후보 사건의 번호. 그 밖은 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MaintenanceDetail(Integer ruleVersion, String mode, Map<String, Object> evidence, Long candidateId) {


    /** 바로 보관 모드의 값이다. 규칙에 걸린 문서를 보관하고 근거를 남긴다. */
    public static final String MODE_APPLY = "APPLY";

    public static MaintenanceDetail applied(int ruleVersion, Map<String, Object> evidence) {
        return new MaintenanceDetail(ruleVersion, MODE_APPLY, evidence, null);
    }
}
