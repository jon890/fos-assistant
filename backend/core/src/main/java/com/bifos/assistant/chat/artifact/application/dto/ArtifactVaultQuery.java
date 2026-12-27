package com.bifos.assistant.chat.artifact.application.dto;

import java.time.Instant;

/**
 * 「내 파일」 목록 한 쪽의 조건이다(스펙 workspace REQ10~REQ13, REQ19).
 *
 * @param kind 종류. null 이면 전체다
 * @param text 찾을 낱말. 다듬은 값이고 없으면 null 이다
 * @param conversationId 이 대화에서 나온 파일만 본다. 주인 확인은 부르는 쪽이 한다. null 이면 전체다
 * @param before 이 번호보다 작은 보관본부터 준다. null 이면 처음부터다
 * @param limit 한 쪽의 줄 수
 * @param since 이 시각 뒤(포함)에 넣은 것만 본다. null 이면 처음부터다
 * @param until 이 시각 앞(제외)에 넣은 것만 본다. null 이면 끝까지다
 * @param agent 이 에이전트가 만든 파일만 본다. {@link ArtifactVaultAgent#key} 의 값이다. null 이면 만든 에이전트를 모르는 파일까지 전체다
 */
public record ArtifactVaultQuery(
    VaultListKind kind, String text, Long conversationId, Long before, int limit, Instant since, Instant until, String agent) {

    /** 넣은 시각으로 거르지 않는 목록 조건이다. 「내 파일」 화면이 쓴다. */
    public ArtifactVaultQuery(VaultListKind kind, String text, Long conversationId, String agent, Long before, int limit) {
        this(kind, text, conversationId, before, limit, null, null, agent);
    }


    /** 만든 에이전트로 거르지 않는 조건이다. 에이전트의 찾기 도구가 쓴다. */
    public ArtifactVaultQuery(
        VaultListKind kind, String text, Long conversationId, Long before, int limit, Instant since, Instant until) {
        this(kind, text, conversationId, before, limit, since, until, null);
    }
}
