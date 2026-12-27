package com.bifos.assistant.chat.artifact.application.dto;

/**
 * 「내 파일」 에서 고를 수 있는 에이전트다(스펙 workspace REQ29).
 *
 * @param key 목록 조건으로 돌려받는 값
 * @param name 에이전트의 지금 이름. 지운 에이전트면 null 이다
 */
public record ArtifactVaultAgent(String key, String name) {
}
