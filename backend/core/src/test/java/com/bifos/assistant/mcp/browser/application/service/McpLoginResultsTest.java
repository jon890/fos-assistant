package com.bifos.assistant.mcp.browser.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.service.SavedValueFills;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.domain.LoginResult;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서가 알린 로그인 결과를 값을 넣은 사이트에 돌려주는 조건이다. 값을 넣는 서비스와 저장소는 대역이다. */
@DisplayName("비서가 알린 로그인 결과")
class McpLoginResultsTest {

    private static final Long OWNER = 7L;
    private static final String SITE = "example.org";
    private static final Predicate<String> OPEN = tab -> false;

    private final SavedValueFills fills = mock(SavedValueFills.class);
    private final McpLoginResults results = new McpLoginResults(fills, mock(SavedLogins.class));
    private final McpCaller caller = mock(McpCaller.class);


    @BeforeEach
    void setUp() {
        when(caller.browserKey()).thenReturn(BrowserKeys.browser(OWNER));
        when(caller.executionId()).thenReturn(11L);
    }


    @Test
    @DisplayName("대화에서 새 창의 화면을 읽은 뒤 창이 닫히고 원래 탭에서 로그인됐다고 알리면, 넣은 값을 확인됨으로 바꾼다")
    void conversationSettlesAfterWindowClosed() {
        results.filled(caller, screen("POPUP", "https://login.example.org/"), null);
        results.viewed(caller, screen("POPUP", "https://login.example.org/done"), OPEN);
        results.viewed(caller, screen("TAB1", "https://shop.example.com/"), tab -> {
            throw new AssertionError("대화에서는 창이 닫혔는지 묻지 않는다");
        });

        results.report(caller, LoginResult.SIGNED_IN);

        verify(fills).signedIn(OWNER, BrowserKeys.browser(OWNER).work(), SITE);
    }


    @Test
    @DisplayName("브리핑이 새 창을 읽은 뒤 연 탭을 먼저 읽었어도, 나중에 창이 닫히고 그 탭을 다시 읽으면 결과를 받는다")
    void briefingSettlesOnceWindowCloses() {
        results.filled(caller, screen("POPUP", "https://login.example.org/"), "TAB1");
        results.viewed(caller, screen("POPUP", "https://login.example.org/"), OPEN);
        results.viewed(caller, screen("TAB1", "https://mail.example.com/"), OPEN);
        results.report(caller, LoginResult.SIGNED_IN);
        verify(fills, never()).signedIn(any(), any(), any());

        results.viewed(caller, screen("TAB1", "https://mail.example.com/"), "POPUP"::equals);
        results.report(caller, LoginResult.SIGNED_IN);

        verify(fills).signedIn(OWNER, BrowserKeys.browser(OWNER).work(), SITE);
    }


    private static ScreenRead screen(String tab, String url) {
        return new ScreenRead(tab, PageRead.failed(PageReadStatus.OK), null, url, "D1");
    }
}
