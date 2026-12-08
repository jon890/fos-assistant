package com.bifos.assistant.proactive.check.application.dto;

import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;

/**
 * 비서 제안 실행이 마지막 답에서 받은 결과다.
 *
 * @param invalid 결과 블록을 읽지 못한 까닭. 읽었으면 null
 */
public record SuggestReceipt(CheckOutcome outcome, CheckInvalidReason invalid) {
}
