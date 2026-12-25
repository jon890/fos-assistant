package com.bifos.assistant.connector.offer.application.port;

import com.bifos.assistant.connector.action.domain.ConnectorAction;

/** 만료된 로그인 카드에 지금 "다시 열기" 단추가 있는지 묻는다. 판정은 넘기기 쪽이 갖는다. */
public interface LoginCardReopenable {

    boolean reopenable(ConnectorAction card);
}
