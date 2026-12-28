package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import java.time.LocalDate;

/**
 * 문항 뒤 마지막 대화에 남아 있어야 하는 열린 할 일이나 제안 하나다.
 *
 * @param title 제목에 있어야 하는 말. {@code |} 로 나눈 말 가운데 하나가 있으면 된다
 * @param status 아직 누르지 않은 제안({@code PROPOSED})인지 챙기는 할 일({@code OPEN})인지. 없으면 보지 않는다
 * @param dueOn 적혀 있어야 하는 기한 날짜. 없으면 보지 않는다
 */
public record FollowUpLeftExpect(String title, FollowUpStatus status, LocalDate dueOn) {
}
