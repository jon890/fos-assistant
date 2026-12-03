package com.bifos.assistant.connector.oauth.application.dto;

/**
 * 확인한 토큰 통로 표식이다(docs/features/platform/user-secret-store/design.md 의 「PR2 단추 연결」).
 *
 * @param nonce 대기 표식이 가리키는 흐름. 대기 표식이 아니면 null
 */
public record ConnectorOAuthMark(long connectionId, String nonce, Kind kind) {

    /** 표식의 종류다. */
    public enum Kind {
        /** {@code k}. 값 받기 응답에 넣고, 그 연결의 값 받기 뒤 잠깐만 토큰을 준다 */
        CURRENT,
        /** {@code d}. 실행 밖 호출 본문에 넣는 요청마다의 표식이고 만료가 있다 */
        CALL,
        /** {@code p}. 확인 전 흐름의 대기 칸을 준다 */
        PENDING
    }
}
