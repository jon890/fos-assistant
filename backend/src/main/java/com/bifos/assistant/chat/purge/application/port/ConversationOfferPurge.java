package com.bifos.assistant.chat.purge.application.port;

/** 지운 대화에 뜬 상품 고르기 카드를 지우는 경계다. 카드 원문에 사용자의 지난 구매가가 있어 남기지 않는다. */
public interface ConversationOfferPurge {
    /**
     * 그 대화의 카드를 모두 지운다. 부르는 쪽의 대화 정리 트랜잭션 안에서 부른다.
     *
     * @return 지운 줄 수
     */
    int eraseOffers(Long conversationId);
}
