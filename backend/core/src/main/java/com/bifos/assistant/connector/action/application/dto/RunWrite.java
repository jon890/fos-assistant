package com.bifos.assistant.connector.action.application.dto;

import com.bifos.assistant.connector.action.domain.type.RunWriteUndo;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.time.Instant;
import java.util.List;

/**
 * 실행 하나가 플러그인으로 한 쓰기 하나다.
 *
 * @param service 플러그인 이름
 * @param title 선언한 도구 제목. 선언을 읽지 못하면 도구 이름 대신 정해진 글이다
 * @param items 대상 이름. 원문을 지웠거나 선언을 읽지 못하면 비어 있다
 * @param result 결과. 받지 못한 결과는 {@code UNKNOWN} 이다
 */
public record RunWrite(String service, String title, List<String> items, WorkLogResult result, RunWriteUndo undo, Instant occurredAt) {
}
