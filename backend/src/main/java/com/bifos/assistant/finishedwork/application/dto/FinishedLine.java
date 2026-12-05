package com.bifos.assistant.finishedwork.application.dto;

import com.bifos.assistant.finishedwork.domain.type.FinishedKind;
import com.bifos.assistant.finishedwork.domain.type.FinishedState;
import java.time.Instant;

/**
 * 맡긴 일 줄을 펼치면 보이는 그 맡긴 일 안의 한 줄이다. 쓰기는 {@code AGENT} 와 작업 기록 요약, 승인은 {@code APPROVAL} 과 승인 카드 제목이다.
 *
 * @param target 대상 서비스, 사이트나 플러그인 이름
 */
public record FinishedLine(FinishedKind kind, String title, String target, FinishedState state, Instant finishedAt) {
}
