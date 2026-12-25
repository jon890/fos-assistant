package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.chat.purge.application.port.ConversationOfferPurge;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.user.application.port.UserPurgeParticipant;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 정리와 대화 정리 때 상품 고르기 카드를 지운다(ADR-20261101 / user-purge). 카드 원문에 지난 구매가가 있어 감사 기록으로
 * 남기지 않는다. 승인 줄은 카드를 가리키지 않으므로 카드를 먼저 지워도 된다. 부르는 쪽의 정리 트랜잭션 안에서만 돈다.
 */
@Component
@Order(60)
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ProductOfferPurge implements UserPurgeParticipant, ConversationOfferPurge {
    private final ProductOfferRepository offers;


    @Override
    public void purgeUser(Long userId) {
        offers.deleteAllOfUser(userId);
    }


    @Override
    public int eraseOffers(Long conversationId) {
        return offers.deleteAllOfConversation(conversationId);
    }
}
