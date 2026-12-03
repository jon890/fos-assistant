package com.bifos.assistant.hermes.application.dto;

/**
 * 대시보드 plugin 이 profile 에 개인 구독 토큰을 쓴 답이다({@code PUT /api/model-provider-credentials}).
 *
 * @param changed 무엇이든 새로 썼는가. 이미 같은 값과 번호였으면 거짓이다
 * @param refused 쓰지 않고 거절했는가. 참이면 아무것도 쓰지 않았다
 * @param reason 거절한 까닭. {@code PROVIDER_READS_TOKEN} 이나 {@code IMAGE_NOT_NATIVE}. 거절이 아니면 null
 */
public record ModelProviderCredentialWrite(boolean changed, boolean refused, String reason) {
}
