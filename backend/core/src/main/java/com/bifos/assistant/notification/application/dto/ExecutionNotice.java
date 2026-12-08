package com.bifos.assistant.notification.application.dto;

import com.bifos.assistant.notification.domain.type.NotificationKind;
import java.time.Instant;

/**
 * 한 루트 실행의 실행 기록을 가리키는 알림 한 줄이다. 시나리오 판정이 셸 사용 알림의 수와 보낼 시각을 본다.
 *
 * @param title 사람이 읽는 제목
 * @param deliverAfter 미룬 알림의 보낼 시각. 이미 보였으면 null
 */
public record ExecutionNotice(NotificationKind kind, String title, Instant deliverAfter, Long targetExecutionId) {
}
