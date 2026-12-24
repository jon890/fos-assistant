package com.bifos.assistant.notification.application.dto;

/**
 * 사용자가 조용한 시간을 저장했다는 응용 사건이다. 알림을 미뤄 둔 쪽이 커밋 뒤에 받아, 바꾼 설정으로 지금 조용하지 않으면 미룬 것을 바로 낸다.
 *
 * @param userId 설정을 바꾼 사용자
 */
public record QuietHoursChanged(Long userId) {
}
