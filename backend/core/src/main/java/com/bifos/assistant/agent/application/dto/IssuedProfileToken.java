package com.bifos.assistant.agent.application.dto;

/**
 * profile 에 묶어 새로 발급한 MCP 토큰이다.
 *
 * @param tokenId 되돌릴 때 그 토큰만 가리키는 번호
 * @param rawToken 토큰 원문. 이때 한 번만 나오고 로그에 남기지 않는다
 */
public record IssuedProfileToken(Long tokenId, String rawToken) {

    /** 토큰 원문이 로그나 예외 글에 섞이지 않게 뺀다. */
    @Override
    public String toString() {
        return "IssuedProfileToken[tokenId=" + tokenId + "]";
    }
}
