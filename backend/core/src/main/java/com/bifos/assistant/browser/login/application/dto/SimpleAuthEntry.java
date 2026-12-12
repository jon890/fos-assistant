package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;

/**
 * 비서가 짚은 간편인증 여는 항목을 그 탭에서 읽은 것이다(docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신 누르기」).
 *
 * @param url 읽은 문서의 주소
 * @param target 그 항목의 서명과 화면 이름표
 */
public record SimpleAuthEntry(String url, SimpleAuthPlan.Target target) {

    @Override
    public String toString() {
        return "SimpleAuthEntry[글 숨김]";
    }
}
