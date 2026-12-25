package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.action.application.port.LoginCardChoices;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 조건을 읽지 못했다는 보고가 먼저 저장되고 로그인 카드가 뒤에 뜨면, 하위 작업이 상품 카드와 로그인 카드 두 곳에서 사람을 기다린다. 로그인 카드를 띄울 때 그
 * 조회를 다시 열어 로그인만 기다리게 하고, 로그인한 뒤 조건을 이어서 읽게 한다. 보고가 뒤에 오는 순서는 {@link LastChoiceOffers} 가 보고를 받지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LoginChoiceLookups implements LoginCardChoices {

    private final AppUserRepository users;
    private final ProductOfferRepository offers;
    private final ChoiceCards cards;
    private final Clock clock;


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void opening(AgentExecution origin) {
        if (origin.subtaskId() == null) {
            return;
        }
        users.findByIdForUpdate(origin.userId()).orElseThrow(CheckoutDrafts::unavailable);
        var now = clock.instant();
        offers.findNewestPublicIdOfSubtask(origin.subtaskId()).flatMap(id -> offers.findByPublicIdAndUserIdForUpdate(id, origin.userId()))
            .filter(row -> row.lastChoice() && row.openAt(now)).ifPresent(row -> readAgain(row, now));
    }


    /** 봉인한 선택을 풀지 못해도 로그인 카드는 떠야 하므로 상품 카드를 그대로 두고 넘어간다. */
    private void readAgain(ProductOffer row, Instant now) {
        try {
            var choice = cards.read(row);
            if (choice.unread(now)) {
                cards.save(row, choice.readAgain(now));
            }
        } catch (RuntimeException ex) {
            log.warn("선택 카드를 읽지 못해 조회를 다시 열지 않고 로그인 카드를 띄운다 offerId={}", row.publicId());
        }
    }
}
