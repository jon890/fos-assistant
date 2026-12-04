package com.bifos.assistant.worklog.application.dto;

import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.time.Instant;
import java.util.UUID;

/**
 * 결과가 찬 작업 기록 한 줄이다. 원문 칸은 담지 않는다. 완료한 일이 읽는다(ADR-20261203 / work-log 의 보는 곳 개정).
 *
 * @param executionId 그 동작을 한 실행. 실행 밖의 동작이면 null
 * @param conversationPublicId 그 실행의 대화. 없으면 null
 * @param target 대상 서비스나 사이트
 * @param summary 사람 말 한 줄
 * @param sourceKey 같은 동작을 두 번 쓰지 않게 하는 키. 승인 카드 줄인지 앞붙임으로 가린다
 */
public record SettledWorkLog(
    UUID publicId, Long executionId, UUID conversationPublicId, WorkLogKind kind, String target, String summary, String sourceKey,
    WorkLogResult result, Instant resultAt) {
}
