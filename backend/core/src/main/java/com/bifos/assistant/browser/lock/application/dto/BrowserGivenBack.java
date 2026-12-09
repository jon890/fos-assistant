package com.bifos.assistant.browser.lock.application.dto;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * 사람이 「돌려주기」 를 눌렀다(docs/features/browser/browser-lock/design.md 의 「돌려주기와 이어 가기」). {@code connector} 가 듣고 이어 갈 카드를 고른다.
 *
 * @param heldAt 놓은 가져오기의 쥔 시각. 가져오지 않았으면 {@code null}. 이 시각 뒤에 생긴 「사람이 브라우저를 쓰는 중」 카드만 이어 간다
 * @param handoffId 멈춘 일의 카드에서 눌렀으면 그 넘기기 번호. 없으면 {@code null}
 * @param marked 돌려주기가 "돌려주는 중" 으로 표시한 맡아 둔 자리의 열쇠. 이어 가지 않은 열쇠의 표시는 듣는 쪽이 푼다
 */
public record BrowserGivenBack(Long userId, Instant heldAt, UUID handoffId, Set<String> marked) {
}
