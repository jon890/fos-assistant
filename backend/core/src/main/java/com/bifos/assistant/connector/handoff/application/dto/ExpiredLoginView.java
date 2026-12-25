package com.bifos.assistant.connector.handoff.application.dto;

import java.util.UUID;

/**
 * 로그인 만료로 끝난 하위 작업 줄의 로그인 카드다. 맡긴 일 카드의 단계가 다시 열기 단추를 그린다.
 *
 * @param handoffId 그 줄을 끝낸 카드의 공개 번호
 * @param siteName 카드의 사이트 이름. 모르면 null
 * @param reopen 다시 열기 상태. 다시 열 수 없는 카드면 null
 */
public record ExpiredLoginView(UUID handoffId, String siteName, LoginReopen reopen) {
}
