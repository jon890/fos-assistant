package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import java.time.LocalDate;

/**
 * 판정할 대화에 남아 있는 열린 할 일이나 제안 하나다. 끝낸 것은 들지 않는다.
 *
 * @param dueOn 서비스 시간대의 기한 날짜. 기한이 없으면 null
 */
public record FollowUpLeft(String title, FollowUpStatus status, LocalDate dueOn) {
}
