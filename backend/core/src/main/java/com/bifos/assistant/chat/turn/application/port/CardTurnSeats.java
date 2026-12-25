package com.bifos.assistant.chat.turn.application.port;

import java.util.List;

/**
 * 카드 단추가 만든 글로 열린 답에 그 카드를 띄운 실행의 브라우저 자리를 넘기는 port 다(docs/features/browser/browser-lock/design.md 의 「카드를 닫기 전의 표시」).
 * {@code chat} 은 브라우저 차례의 열쇠를 모르므로 {@code connector} 가 구현한다.
 */
public interface CardTurnSeats {

    /**
     * 그 답의 루트 실행이 생겼다. Hermes 로 보내기 전에 부른다.
     *
     * @param originExecutionIds 카드 글이 온 실행. 글마다 하나라 같은 실행이 겹칠 수 있다. 화면이 보낸 값일 수 있어 구현이 주인과 대화를 확인한다
     */
    void started(Long userId, Long conversationId, List<Long> originExecutionIds, Long rootExecutionId);
}
