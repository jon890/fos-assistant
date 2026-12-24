package com.bifos.assistant.chat.search.application.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 한 번 찾은 결과다.
 *
 * @param searchedFrom 어느 날까지 거슬러 찾았는가. 찾을 줄이 하나도 없고 기간도 없으면 null 이다
 * @param unreadable 풀지 못해 빼고 찾은 줄 수
 * @param scanned 본 줄 수. 로그에만 쓴다
 * @param nextCursor 아직 주지 않은 결과나 보지 않은 줄이 있으면 이어 볼 자리. 기간 안을 모두 주었으면 null 이다
 */
public record PastSearchResult(List<PastLineView> items, LocalDate searchedFrom, int unreadable, int scanned, String nextCursor) {
}
