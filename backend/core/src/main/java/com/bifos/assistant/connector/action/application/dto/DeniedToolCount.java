package com.bifos.assistant.connector.action.application.dto;

import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;

/**
 * 같은 까닭으로 거절한 같은 도구의 호출 수다.
 *
 * @param tool 원래 도구 이름. 확인하지 못한 호출은 Hermes 등록 이름
 */
public record DeniedToolCount(ActionDenyReason reason, String connectorId, String tool, long count) {
}
