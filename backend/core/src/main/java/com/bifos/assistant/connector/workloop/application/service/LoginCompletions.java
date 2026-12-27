package com.bifos.assistant.connector.workloop.application.service;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.dto.SiteLoggedIn;
import com.bifos.assistant.connector.action.application.port.SiteChangeRequests;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.assistantlogin.application.service.LoginWorks;
import com.bifos.assistant.connector.site.application.ServiceConnectTabs;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.mcp.browser.application.port.LoginProgress;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** 비서가 로그인된 화면을 읽었다고 알렸을 때 그 로그인을 기다리던 곳에 전한다. 카드로 마친 로그인은 카드 쪽이 전한다. */
@Slf4j
@Component
@RequiredArgsConstructor
class LoginCompletions implements LoginProgress {

    private final ServiceConnectTabs connectTabs;
    private final SiteChangeRequests siteChanges;
    private final ConversationNotices conversations;
    private final ApplicationEventPublisher events;
    private final LoginWorks works;


    @Override
    public Optional<String> workOf(AgentExecution origin) {
        return works.of(origin);
    }


    @Override
    public void signedIn(CurrentUser user, AgentExecution origin, String tabId, String site, boolean filled) {
        try {
            var connecting = connectTabs.take(user, origin, tabId);
            if (!filled && connecting.isEmpty()) {
                return;
            }
            siteChanges.loggedIn(user, site);
            connecting.filter(connect -> !connect.then()).ifPresent(connect -> conversations.post(origin.conversationId(),
                ServiceConnectArgs.connectedNoticeOf(LoginSites.withAddress(LoginSites.name(connect.site()), connect.site()))));
            events.publishEvent(new SiteLoggedIn(user.id(), origin.id(), List.of(), site));
        } catch (RuntimeException ex) {
            log.warn("login completion failed executionId={} kind={}", origin.id(), ex.getClass().getSimpleName());
        }
    }
}
