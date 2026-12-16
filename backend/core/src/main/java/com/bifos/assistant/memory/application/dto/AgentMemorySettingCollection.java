package com.bifos.assistant.memory.application.dto;

/**
 * 관리자 화면의 collection 한 줄이다.
 *
 * @param listed 그룹의 collection 목록에 있는지다. 거짓이면 받는 줄만 남은 collection 이고 {@code displayName} 이 key 다
 * @param granted 에이전트가 이 collection 을 받는지다
 * @param fixed 관리자가 떼지 못하고 저장이 무시하는 collection 인지다. 개인 지식과 기본 비서가 받는 신원 밖 영역이다
 * @param entryCount 셈 대상의 실릴 수 있는 항목 수다
 */
public record AgentMemorySettingCollection(
    String key,
    String displayName,
    boolean listed,
    boolean granted,
    boolean fixed,
    long entryCount) {
}
