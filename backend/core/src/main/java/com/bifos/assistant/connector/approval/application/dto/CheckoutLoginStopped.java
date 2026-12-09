package com.bifos.assistant.connector.approval.application.dto;

import java.util.UUID;

/**
 * 승인한 주문서 채우기가 로그인 화면에서 멈춰 이어 갈 기다림 줄({@code WAITING})과 {@code LOGIN} 넘기기를 적었다는 사건이다(docs/features/browser/in-chat-login/design.md
 * 의 「PR3 승인한 주문서 채우기」).
 *
 * <p>그 줄을 적은 트랜잭션 안에서 내고 받는 쪽은 커밋한 뒤에 듣는다. 기다림 알림과 대화에 전하는 자동 turn 은 미뤄 두었으므로, 받는 쪽이 저장한 로그인으로
 * 다시 로그인해 같은 승인으로 이어 가거나, 그러지 못하면 미룬 알림과 사건을 낸다.
 *
 * <p>다시 로그인하는 동안 다른 turn 이 끝나도 자동 turn 이 기다림을 전하지 않게, 아직 전하지 않은 줄은 전한 것으로 표시해 둔다. 카드로 넘길 때
 * {@code redeliver} 면 그 표시를 비워 기다림을 전한다.
 *
 * @param actionId 기다리는 승인 줄의 번호
 * @param userId 그 줄의 주인
 * @param redeliver 다시 로그인 동안만 전한 것으로 표시했다. 거짓이면 이어 가기 도구가 이미 결과로 전했다
 */
public record CheckoutLoginStopped(UUID actionId, Long userId, boolean redeliver) {
}
