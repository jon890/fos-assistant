package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.browser.login.application.port.LoginCardBlocks;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 사이트가 막은 로그인 카드의 표시를 카드 줄에 남긴다. 카드가 만료된 뒤 다시 열지 않게 하는 근거다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class LoginCardBlockRecorder implements LoginCardBlocks {

    private final ConnectorHandoffRepository handoffs;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;


    @Override
    public void blocked(UUID handoffId, Long userId, String site) {
        Integer changed = transactions.execute(status -> {
            if (site != null && !site.isBlank()) {
                // 사이트를 모르거나 판매처의 사이트만 적힌 막힌 카드는 같은 로그인 사이트의 앞 카드를 막지 못한다
                handoffs.correctLoginSite(handoffId, userId, site);
            }
            return handoffs.blockLogin(handoffId, userId);
        });
        if (changed == null || changed == 0) {
            return;
        }
        log.info("login card blocked by site handoffId={}", handoffId);
        // 판단이 만료보다 늦었으면 이미 보인 "다시 열기" 를 화면이 거두게 한다
        handoffs.findByPublicId(handoffId).filter(card -> card.handoff().closedAt() != null && card.conversationId() != null)
            .ifPresent(card -> events.publishEvent(new ConnectorActionChanged(card.conversationId(), card.publicId())));
    }
}
