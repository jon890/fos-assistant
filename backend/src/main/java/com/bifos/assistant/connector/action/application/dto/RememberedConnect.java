package com.bifos.assistant.connector.action.application.dto;

/**
 * 사이트 연결이 연 탭에 남긴 연결이다.
 *
 * @param site 연결할 사이트의 등록 도메인
 * @param then 연결과 함께 부탁한 일이 있는가
 */
public record RememberedConnect(String site, boolean then) {
}
