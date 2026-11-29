package com.bifos.assistant.acp.infra;

/**
 * prompt 를 보낼 ACP 세션이다.
 *
 * @param id 런타임이 정한 세션 번호
 * @param lost 이어 가려던 세션을 불러오지 못해 새로 만든 세션인가
 */
record AcpSession(String id, boolean lost) {
}
