package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.browser.login.application.port.LoginCardBlocks;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 사이트가 막은 로그인 카드의 표시를 카드 줄에 남긴다. 카드가 만료된 뒤 다시 열지 않게 하는 근거다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class LoginCardBlockRecorder implements LoginCardBlocks {

    private final ConnectorHandoffRepository handoffs;


    @Override
    @Transactional
    public void blocked(UUID handoffId, Long userId) {
        if (handoffs.blockLogin(handoffId, userId) == 1) {
            log.info("login card blocked by site handoffId={}", handoffId);
        }
    }
}
