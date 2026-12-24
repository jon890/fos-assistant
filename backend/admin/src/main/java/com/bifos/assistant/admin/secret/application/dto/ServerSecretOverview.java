package com.bifos.assistant.admin.secret.application.dto;

import com.bifos.assistant.notification.application.dto.VapidStatus;

/**
 * 「서버 비밀값」 화면이 읽는 상태다. 원문은 담지 않는다.
 *
 * @param storeAvailable KEK 가 있어 저장할 수 있는가
 * @param vapid 웹 푸시 VAPID 키의 상태
 */
public record ServerSecretOverview(boolean storeAvailable, VapidStatus vapid) {
}
