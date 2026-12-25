package com.bifos.assistant.task.application.dto;

import java.time.Instant;

/**
 * 지켜보기가 마지막으로 돌아 본 확인이다.
 *
 * @param at 확인을 마친 시각
 * @param state 그때 본 상태. 사이트가 막았으면 그 까닭이고, 확인이 실패했거나 저장한 글을 풀지 못했으면 null
 * @param blocked 사이트가 막아 작업을 멈춘 채인가
 */
public record LastSeen(Instant at, String state, boolean blocked) {
}
