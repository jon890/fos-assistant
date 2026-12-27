package com.bifos.assistant.connector.accountcard.application.service;

import com.bifos.assistant.connector.accountcard.application.dto.AccountCardFace;
import com.bifos.assistant.connector.accountcard.application.support.AccountCardRows;
import com.bifos.assistant.connector.accountcard.domain.type.AccountCardState;
import com.bifos.assistant.connector.accountcard.infra.repository.AccountCardRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 답 없이 시간이 지난 카드와 처리하다 끊긴 카드를 1분마다 닫고 봉인한 번호를 지운다. 일이 끝났는데 아직 숨어 있는 카드도 보인다. 한 카드의 실패가 다른 카드를 막지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountCardSweep {

    /** 한 번에 닫는 수다. 나머지는 다음 차례에 닫는다. */
    private static final PageRequest BATCH = PageRequest.of(0, 100);
    /** 답 하나를 처리하는 시간보다 넉넉히 길다. 이보다 오래 끝나지 않으면 처리하다 끊긴 것으로 본다. */
    private static final Duration STUCK = Duration.ofMinutes(5);

    private final AccountCardRepository cards;
    private final AccountCardRows rows;
    private final AccountCardAsks asks;
    private final Clock clock;


    @Scheduled(cron = "${assistant.connector.policy.expire-cron}")
    public void sweep() {
        Instant now = clock.instant();
        close(cards.expired(now, BATCH), AccountCardState.EXPIRED, rows::take);
        close(cards.stuck(now.minus(STUCK), BATCH), AccountCardState.UNKNOWN, card -> true);
        asks.settleAll();
    }


    private void close(List<ConnectorAction> found, AccountCardState state, Predicate<ConnectorAction> taken) {
        for (ConnectorAction card : found) {
            try {
                if (taken.test(card)) {
                    Optional<AccountCardFace> face = rows.face(card);
                    if (state == AccountCardState.EXPIRED) {
                        face.ifPresent(ended -> asks.remember(card, ended));
                    }
                    rows.finish(card, face.map(shown -> shown.ended(state)).orElse(null));
                }
            } catch (RuntimeException ex) {
                log.warn("계좌 카드를 닫지 못했다 cardId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
            }
        }
    }
}
