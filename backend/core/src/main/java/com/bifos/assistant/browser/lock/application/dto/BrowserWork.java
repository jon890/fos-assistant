package com.bifos.assistant.browser.lock.application.dto;

import java.util.UUID;

/**
 * 화면 위 띠에 보이는 일이다(docs/features/browser/browser-lock/design.md 의 「띠의 일 이름」).
 *
 * @param label 하위 작업 이름, 대화 제목, 승인 카드 제목, 부탁 카드의 사이트와 단계
 * @param conversationId 이름을 누르면 갈 대화의 공개 번호. 화면에서 열 수 없는 대화나 먼저 살펴보기면 {@code null}
 * @param handoffId 부탁 카드면 띠의 「다 했어요」 가 마칠 카드의 공개 번호. 그 밖에는 {@code null}
 */
public record BrowserWork(String label, UUID conversationId, UUID handoffId) {
}
