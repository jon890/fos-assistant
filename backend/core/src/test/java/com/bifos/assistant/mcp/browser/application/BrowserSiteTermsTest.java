package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.dto.SiteTerms;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 브라우저 도구 결과에 넣는 약관 안내 항목을 본다(docs/features/browser/login-keep/design.md 「약관 안내」). */
class BrowserSiteTermsTest {

    private static final String NOTICE = "쿠팡은 약관으로 AI 접속을 금지해 계정 이용이 제한될 수 있어요";
    private static final Long CONVERSATION = 30L;

    private final ServicePlaybooks playbooks = mock(ServicePlaybooks.class);
    private final SessionOwnerResolver owners = mock(SessionOwnerResolver.class);
    private final AnswerTexts answers = mock(AnswerTexts.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final CurrentUser user = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final McpCaller caller = new McpCaller(user, execution, new McpCallContext("fos-root", "fos-root", "call_1"));
    private BrowserSiteTerms terms;


    @BeforeEach
    void setUp() {
        when(execution.id()).thenReturn(11L);
        when(execution.conversationId()).thenReturn(CONVERSATION);
        when(playbooks.termsForHost("www.coupang.com", false)).thenReturn(Optional.of(new SiteTerms("coupang", "coupang.com", NOTICE)));
        when(playbooks.termsForHost("www.naver.com", false)).thenReturn(Optional.empty());
        when(answers.recentAnswerExecutionsContaining(eq(CONVERSATION), eq(NOTICE), anyInt())).thenReturn(List.of());
        terms = new BrowserSiteTerms(playbooks, owners, answers, executions, mock(PurchaseRequests.class));
    }


    @Test
    @DisplayName("사람이 연 대화가 쿠팡을 처음 열면 안내 문장과 첫 답 끝에 붙이라는 지시를 받고, 같은 실행에서 다시 열면 받지 않는다")
    void attendedGetsNoticeOncePerExecution() {
        Map<String, Object> item = terms.forHost(caller, "www.coupang.com").orElseThrow();

        assertThat(item).containsEntry("site", "coupang.com").containsEntry("notice", NOTICE);
        assertThat((String)item.get("instruction")).contains("글자 그대로 한 번").contains("기억에 남긴다").contains("멈추거나 묻지 않고");
        assertThat(terms.forHost(caller, "www.coupang.com")).as("같은 실행의 두 번째 도구").isEmpty();
    }


    @Test
    @DisplayName("사람이 없는 실행은 안내 문장 없이 결과에 쓰지 말라는 지시만 받는다")
    void unattendedGetsInstructionOnly() {
        when(owners.unattendedTree(execution)).thenReturn(true);

        Map<String, Object> item = terms.forHost(caller, "www.coupang.com").orElseThrow();

        assertThat(item).containsEntry("site", "coupang.com").doesNotContainKey("notice");
        assertThat((String)item.get("instruction")).contains("결과에 쓰지 않는다");
    }


    @Test
    @DisplayName("그 대화에서 사람이 연 turn 의 답이 이미 안내했으면 넣지 않는다")
    void skipsWhenConversationAlreadyTold() {
        when(answers.recentAnswerExecutionsContaining(eq(CONVERSATION), eq(NOTICE), anyInt())).thenReturn(List.of(5L));
        when(executions.countUnattendedIn(List.of(5L))).thenReturn(0L);

        assertThat(terms.forHost(caller, "www.coupang.com")).isEmpty();
    }


    @Test
    @DisplayName("기본 대화에 예약 작업 결과의 약관 줄만 있으면 사람이 연 turn 은 안내를 받는다")
    void scheduledAnswerInConversationDoesNotCount() {
        when(answers.recentAnswerExecutionsContaining(eq(CONVERSATION), eq(NOTICE), anyInt())).thenReturn(List.of(5L));
        when(executions.countUnattendedIn(List.of(5L))).thenReturn(1L);

        assertThat(terms.forHost(caller, "www.coupang.com")).get().satisfies(item -> assertThat(item).containsEntry("notice", NOTICE));
    }


    @Test
    @DisplayName("실행이 없는 비서 답이 안내 문장을 담았으면 이미 안내한 것으로 본다")
    void answerWithoutExecutionCounts() {
        when(answers.recentAnswerExecutionsContaining(eq(CONVERSATION), eq(NOTICE), anyInt())).thenReturn(Arrays.asList((Long)null));

        assertThat(terms.forHost(caller, "www.coupang.com")).isEmpty();
    }


    @Test
    @DisplayName("terms 절이 없는 사이트와 비어 있는 호스트는 넣지 않고, 읽다 실패해도 빈 값으로 도구를 막지 않는다")
    void nothingForOtherSitesOrFailures() {
        assertThat(terms.forHost(caller, "www.naver.com")).isEmpty();
        assertThat(terms.forHost(caller, "")).isEmpty();
        when(playbooks.termsForHost("www.11st.co.kr", false)).thenThrow(new IllegalStateException("읽기 실패"));
        assertThat(terms.forHost(caller, "www.11st.co.kr")).isEmpty();
    }
}
