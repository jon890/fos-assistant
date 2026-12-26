package com.bifos.assistant.connector.action.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.port.BrowserKeptTabs;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.site.application.ServiceConnectTabs;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.domain.CdpTarget;
import java.time.Clock;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.transaction.support.TransactionTemplate;

/** 탭과 로그인 화면 판단만 대신하고 나머지는 실제 빈을 쓰는 사이트 연결이다. 컨텍스트를 나누지 않으려고 빈을 바꾸지 않고 새로 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ServiceConnectFixture {

    /** 어느 주소를 열든 {@code tab} 에 그 주소의 로그인 화면이 뜬다. */
    public static ServiceConnectRequests loginScreen(BeanFactory beans, String tab, String url, String site) {
        return loginScreen(beans, tab, url, site, 0);
    }


    /** 그 시각에 열린 문서로 로그인 화면이 뜬다. 자리 잡은 문서는 실제 탭 보호에 알린다. */
    public static ServiceConnectRequests loginScreen(BeanFactory beans, String tab, String url, String site, double document) {
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        when(tabs.navigate(any(), anyString(), anyBoolean())).thenReturn(Optional.of(new CdpTarget(tab, "", url)));
        doAnswer(call -> {
            beans.getBean(BrowserKeptTabs.class).settled(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3));
            return null;
        }).when(tabs).settled(any(), anyString(), anyString(), anyDouble());
        LoginPages pages = mock(LoginPages.class);
        when(pages.settle(any(), anyString())).thenReturn(Optional.of(new LoginPage(url, site, document)));
        when(pages.screen(any(), any(), any(), any(), anyBoolean())).thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, url, true, site));
        return new ServiceConnects(beans.getBean(AgentExecutionRepository.class), beans.getBean(ConnectorActionRepository.class),
            beans.getBean(ConnectorActionBodies.class), tabs, beans.getBean(BrowserLeftTabs.class), pages, beans.getBean(ConnectorSiteOwners.class),
            beans.getBean(ServiceConnectTabs.class), beans.getBean(BrowserLoginRequester.class), beans.getBean(ConnectorActionSignals.class),
            beans.getBean(ConversationNotices.class), beans.getBean(TransactionTemplate.class), beans.getBean(Clock.class),
            beans.getBean(HandoffOpenings.class), beans.getBean(YieldedLoginCards.class));
    }
}
