package com.bifos.assistant.connector.action.infra;

import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;

/**
 * 같은 까닭으로 거절한 같은 도구의 줄을 센 조회 결과 한 줄이다.
 *
 * @param tool 원래 도구 이름. 확인하지 못한 줄은 Hermes 등록 이름
 */
public record ToolDenialRow(ActionDenyReason reason, String connectorId, String tool, long count) {
}
