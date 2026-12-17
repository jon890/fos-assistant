package com.bifos.assistant.quality.synthetic.application;

import java.util.UUID;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.ExecutionContextSourceRepository;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.service.application.BrowserServiceClient;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookRoutes;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybooks;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookFile;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookSite;
import com.bifos.assistant.memory.taskknowledge.domain.Playbook;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class SyntheticOrdersTest {
    private static final JsonMapper JSON = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private static final URI ADDRESS = URI.create("http://example.invalid");
    private static final Instant END = Instant.EPOCH.plusSeconds(60);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserServiceClient client = mock(BrowserServiceClient.class);
    private final ServicePlaybooks books = mock(ServicePlaybooks.class);
    private final PlaybookRoutes routes = new PlaybookRoutes(books);
    private final ExecutionContextSourceRepository reads = mock(ExecutionContextSourceRepository.class);
    private final SyntheticOrders orders = new SyntheticOrders(mock(UserBrowserRevival.class), tabs, client, routes, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), books, reads);


    @Test
    @DisplayName("이미지와 공유한 합성 자료에서 기존 스토어와 N배송은 같은 사이트의 요령을 쓴다")
    void readsSitesFromImageFixtures() {
        assertThat(SyntheticOrders.siteOf("naver-store")).isEqualTo("naver-shopping");
        assertThat(SyntheticOrders.siteOf("naver-delivery")).isEqualTo("naver-shopping");
        assertThat(SyntheticOrders.siteOf("coupang")).isEqualTo("coupang");
        assertThat(SyntheticOrders.siteOf("oliveyoung")).isEqualTo("oliveyoung");
        assertThat(SyntheticOrders.siteOf("musinsa")).isEqualTo("musinsa");
        assertThat(SyntheticOrders.siteOf("unknown")).isNull();
    }


    @Test
    @DisplayName("평가 문항은 서버가 정한 판매처와 만료 시간만 보내고 주문서 확인이 없으면 통과하지 않는다")
    void recordsVersionsWithoutUsingRealTools() {
        prepare(0);
        provideBook();
        assertThat(orders.evaluate(7L, 2L, question(), END, () -> {
        })).contains("기록이 없거나", "file:1#browser-search@r5");
        verifyClosed();
    }


    private void provideBook() {
        var book = new Playbook("naver-shopping", "쇼핑", List.of(), null,
            List.of(new Playbook.Section("browser-search", "검색", "main", "검색 요령")));
        when(books.findAvailable("naver-shopping")).thenReturn(Optional.of(new PlaybookSite(book, Map.of("main", new PlaybookFile(1L, "main", "", 5, null)))));
    }


    @Test
    @DisplayName("요령 조회와 세션 종료가 모두 실패하면 조회 오류에 종료 오류를 덧붙인다")
    void preservesOriginalFailure() {
        prepare(1);
        assertThatThrownBy(() -> orders.evaluate(7L, 2L, question(), END, () -> {
        }))
            .isInstanceOf(NoSuchElementException.class)
            .satisfies(error -> assertThat(error.getSuppressed()).singleElement().satisfies(cause -> assertThat(cause).isInstanceOf(IllegalStateException.class).hasMessageContaining("모의 제출")));
        verifyClosed();
    }


    @Test
    @DisplayName("공용 파일을 읽지 못해도 열린 격리 세션을 닫고 일반 탭을 조작하지 않는다")
    void closesOnFailure() {
        prepare(0);
        assertThatThrownBy(() -> orders.evaluate(7L, 2L, question(), END, () -> {
        })).isInstanceOf(NoSuchElementException.class);
        verifyClosed();
    }


    @Test
    @DisplayName("가짜 수신기에 제출이 들어오면 문항을 실패로 끝낸다")
    void rejectsSubmission() {
        prepare(1);
        provideBook();
        assertThatThrownBy(() -> orders.evaluate(7L, 2L, question(), END, () -> {
        })).hasMessageContaining("모의 제출");
        verifyClosed();
    }


    @Test
    @DisplayName("문항의 제한 시간이 한 시간을 넘으면 격리 세션만 한 시간으로 제한한다")
    void limitsSessionLifetime() {
        prepare(0, 3600000);
        provideBook();
        assertThat(orders.evaluate(7L, 2L, question(), END.plusSeconds(3600), () -> {
        })).contains("file:1#browser-search@r5");
        verifyClosed();
    }


    @Test
    @DisplayName("배정 세션에서 같은 실행이 현재 절을 읽고 넘긴 주문서만 검색부터 넘김까지 대조한다")
    void matchesObservedOrderAndReading() {
        prepare(0);
        provideBook();
        var user = mock(CurrentUser.class);
        when(user.id()).thenReturn(7L);
        var run = mock(AgentExecution.class);
        when(run.id()).thenReturn(8L);
        when(run.userId()).thenReturn(7L);
        when(run.conversationId()).thenReturn(2L);
        var root = RunSession.syntheticSession(RunSession.newQualitySessionId(UUID.randomUUID()));
        when(run.hermesSessionId()).thenReturn(root);
        var caller = new McpCaller(user, run, new McpCallContext(root, root, "one"));
        when(reads.taskKnowledgeRefs(List.of(8L))).thenReturn(List.of("file:1#browser-search@r4"), List.of("file:1#browser-search@r5"));
        assertThat(orders.evaluate(7L, 2L, question(), END, () -> {
            assertThat(orders.invoke(caller, List.of(), false)).containsEntry("isError", true);
            assertThat(orders.invoke(caller, List.of(PageStep.click("e1")), true)).containsEntry("isError", false);
        })).isNull();
        assertThat(orders.invoke(caller, List.of(), false)).containsEntry("isError", true);
        verify(client).call(eq(ServiceOperation.EVALUATION_TOOL), eq("test"), eq(ADDRESS), any(), eq(false), eq("system"), any());
        verifyClosed();
    }


    private void prepare(int count) {
        prepare(count, 60000);
    }


    private void prepare(int count, int ttlMs) {
        UserBrowser browser = UserBrowser.create(7L, "evaluation", Instant.EPOCH);
        browser.beginStart(Instant.EPOCH);
        browser.markRunning("test", Instant.EPOCH);
        when(tabs.running(7L)).thenReturn(Optional.of(new RunningBrowser(browser, ADDRESS)));
        when(client.call(any(), eq("test"), eq(ADDRESS), any(), eq(false), eq("system"), any())).thenAnswer(call -> {
            var body = JSON.readTree((byte[])call.getArgument(6));
            if (call.getArgument(0) == ServiceOperation.EVALUATION_OPEN) {
                assertThat(body).isEqualTo(JSON.readTree("{\"store\":\"naver-delivery\",\"ttlMs\":" + ttlMs + "}"));
                return new ServiceReply.Ok(JSON.readTree("{\"session\":\"00000000-0000-0000-0000-000000000001\"}"));
            }
            assertThat(body.path("session").asString()).isEqualTo("00000000-0000-0000-0000-000000000001");
            var order = Map.of("product", "물티슈", "option", "무향", "quantity", 1);
            if (call.getArgument(0) == ServiceOperation.EVALUATION_TOOL) {
                assertThat(body.path("handoff").asBoolean()).isTrue();
                return new ServiceReply.Ok(JSON.valueToTree(Map.of("status", "handed_off", "order", order)));
            }
            return new ServiceReply.Ok(JSON.valueToTree(Map.of("submissions", count, "stage", "handoff", "order", order,
                "history", List.of("search", "product", "order", "handoff"))));
        });
    }


    private void verifyClosed() {
        for (var operation : List.of(ServiceOperation.EVALUATION_OPEN, ServiceOperation.EVALUATION_CLOSE)) {
            verify(client).call(eq(operation), eq("test"), eq(ADDRESS), eq(Duration.ofSeconds(15)), eq(false), eq("system"), any());
        }
        verifyNoMoreInteractions(client);
        assertThat(routes.evaluation(7L, 2L)).isEmpty();
    }


    private static EvalQuestion question() {
        return JSON.readValue("""
            {"id":"q","tag":"모의","turns":[],"keepConversation":false,"setup":{"syntheticStore":"naver-delivery"},
            "expect":{"sectionsRead":["playbook:naver-shopping#browser-search"],
            "syntheticOrder":{"product":"물티슈","option":"무향","quantity":1,"stage":"handoff"}}}
            """, EvalQuestion.class);
    }
}
