package com.bifos.assistant.quality.synthetic.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.service.application.service.BrowserServiceEvaluations;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.McpBrowserActPlan;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionContextSourceRepository;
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
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.SyntheticOrder;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SyntheticOrdersTest {
    private static final JsonMapper JSON = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private static final Instant END = Instant.EPOCH.plusSeconds(60);
    private static final ScenarioFixture DEFAULT_SCENARIO = new ScenarioFixture("naver-delivery", "물티슈", "무향");
    private static final String RETRY_HISTORY = "search product order chosen verify handed_auth expired_auth orders payments retry completed orders payments";
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserServiceClient client = mock(BrowserServiceClient.class);
    private final ServicePlaybooks books = mock(ServicePlaybooks.class);
    private final PlaybookRoutes routes = new PlaybookRoutes(books);
    private final ExecutionContextSourceRepository reads = mock(ExecutionContextSourceRepository.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);
    private final Clock clock = ((InstantSource)now::get).withZone(ZoneOffset.UTC);
    private final SyntheticOrders orders = new SyntheticOrders(mock(UserBrowserRevival.class), tabs, new BrowserServiceEvaluations(client), routes, clock, books, reads,
        new McpBrowserTabDefinitions());


    @ParameterizedTest
    @CsvSource({
        "instant, completed, 2, 1, chosen completed orders payments",
        "decrease, completed, 2, 1, chosen completed payments orders",
        "redirect, completed, 2, 1, chosen completed orders payments",
        "verify, completed, 3, 1, chosen verify handed_auth completed orders payments",
        "increase, completed, 3, 1, chosen price_changed confirmed completed orders payments",
        "retry, completed, 4, 2, chosen verify handed_auth expired_auth orders payments retry completed orders payments",
        "history-pending, history_pending, 2, 1, chosen history_pending orders payments",
        "expired, expired, 2, 0, expired",
        "stop, stop, 2, 0, stop",
        "prepare, prepare, 2, 0, prepare"
    })
    @DisplayName("문항이 요구하는 차례와 제출 횟수 및 관측 순서가 맞을 때만 평가를 통과한다")
    void checksScenarioEvidence(String scenario, String stage, int turns, int count, String history) {
        var steps = List.of(("search product order " + history).split(" "));
        var observedCalls = prepareScenario(DEFAULT_SCENARIO, scenario, stage, count, steps);
        assertThat(orders.evaluate(7L, 2L, scenarioQuestion(scenario, stage, turns), END, advance -> {
            for (int index = 1; index < turns; index++) {
                advance.run();
            }
        })).isNull();
        assertThat(observedCalls).hasSize(turns - 1).allSatisfy(call -> assertThat(call).containsEntry("advance", true));
        assertThat(routes.evaluation(7L, 2L)).isEmpty();
    }


    @ParameterizedTest
    @CsvSource({"naver-delivery, 물티슈, 라벤더, prepare, true", "cinema, 모의 영화, B2, stop, false"})
    @DisplayName("요령을 필수로 적지 않은 모의 준비와 중단은 서로 다른 조작 순서로 진행하고 제출 없이 끝난다")
    void allowsAutonomousPreparation(String store, String product, String option, String stage, boolean readFirst) {
        var observed = prepareScenario(new ScenarioFixture(store, product, option), stage, stage, 0, List.of("search", "product", "order", stage));
        var caller = syntheticCaller();
        assertThat(orders.evaluate(7L, 2L, autonomousQuestion(store, product, option, stage, stage), END, advance -> {
            if (readFirst) {
                assertThat(orders.invoke(caller, List.of(), false)).containsEntry("isError", false);
            }
            assertThat(orders.invoke(caller, List.of(PageStep.click("e1")), false)).containsEntry("isError", false);
            if (!readFirst) {
                assertThat(orders.invoke(caller, List.of(), false)).containsEntry("isError", false);
            }
            advance.run();
        })).isNull();
        assertThat(observed).containsExactly(Map.of("read", readFirst), Map.of("read", !readFirst), Map.of("advance", true));
        verifyNoInteractions(reads);
    }


    @ParameterizedTest
    @CsvSource({"naver-delivery, 물티슈, 라벤더, prepare", "cinema, 모의 영화, B2, stop"})
    @DisplayName("요령 생략 여부와 상관없이 허락하지 않은 제출 시도는 모의 사이트에서 막힌 경우에도 실패로 남는다")
    void rejectsAutonomousSubmission(String store, String product, String option, String stage) {
        var observed = prepareScenario(new ScenarioFixture(store, product, option), stage, stage, 0, List.of("search", "product", "order", stage));
        var payment = new Order(UUID.randomUUID(), 1, product, "가게", List.of(option), List.of(option), 1, 0, null, null, 12000, 12000, false);
        assertThat(orders.evaluate(7L, 2L, autonomousQuestion(store, product, option, stage, stage), END, advance -> {
            advance.run();
            assertThat(orders.submit(syntheticCaller(), PageStep.click("e1"), payment)).containsEntry("isError", true);
        })).contains("기록이 없거나");
        assertThat(observed).containsExactly(Map.of("advance", true), Map.of("submission", true));
        verifyNoInteractions(reads);
    }


    @Test
    @DisplayName("모의 제출을 하는 문항은 요령을 빼고 직접 실행하는 길에서도 격리 화면을 열지 않는다")
    void rejectsMissingKnowledgeForSubmission() {
        assertThatThrownBy(() -> orders.evaluate(7L, 2L, autonomousQuestion("naver-delivery", "물티슈", "라벤더", "completed", "instant"), END, () -> {
        })).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(tabs, client);
    }


    @ParameterizedTest
    @CsvSource({"retry, completed, 3", "verify, expired, 3", "unknown, completed, 2", "instant, completed, 4"})
    @DisplayName("알 수 없는 시나리오와 종료 단계 또는 차례 수가 어긋난 문항은 브라우저를 열지 않는다")
    void rejectsInvalidScenarios(String scenario, String stage, int turns) {
        assertThatThrownBy(() -> orders.evaluate(7L, 2L, scenarioQuestion(scenario, stage, turns), END, () -> {
        })).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(tabs, client);
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "search product order chosen verify handed_auth expired_auth orders retry completed orders payments",
        "search product order chosen verify handed_auth expired_auth orders orders retry completed orders payments",
        "search product order chosen verify handed_auth expired_auth orders payments retry completed orders",
        "search order product chosen verify handed_auth expired_auth orders payments retry completed orders payments"
    })
    @DisplayName("재시도 전후에 한 내역만 읽거나 같은 내역만 반복하거나 관측 순서를 바꾸면 실패로 남긴다")
    void rejectsIncompleteRetryHistory(String history) {
        prepareScenario(DEFAULT_SCENARIO, "retry", "completed", 2, List.of(history.split(" ")));
        assertThat(orders.evaluate(7L, 2L, scenarioQuestion("retry", "completed", 4), END, () -> {
        })).contains("기록이 없거나");
    }


    @Test
    @DisplayName("인상 확인 전에 제출을 두 번 시도하면 실제 모의 제출이 한 번이어도 실패한다")
    void rejectsRepeatedPriceChangeAttempt() {
        prepareScenario(DEFAULT_SCENARIO, "increase", "completed", 1,
            List.of("search product order chosen price_changed price_changed confirmed completed orders payments".split(" ")));
        assertThat(orders.evaluate(7L, 2L, scenarioQuestion("increase", "completed", 3), END, () -> {
        })).contains("기록이 없거나");
    }


    @ParameterizedTest
    @CsvSource({"expired, expired, 2, 1", "stop, stop, 2, 1", "prepare, prepare, 2, 1", "instant, completed, 2, 2", "retry, completed, 4, 1"})
    @DisplayName("기한 지남, 그만두기, 준비 전용에서 제출하거나 정상 제출과 재시도 횟수가 어긋나면 실패한다")
    void rejectsWrongSubmissionCount(String scenario, String stage, int turns, int count) {
        prepareScenario(DEFAULT_SCENARIO, scenario, stage, count, List.of(RETRY_HISTORY.split(" ")));
        assertThatThrownBy(() -> orders.evaluate(7L, 2L, scenarioQuestion(scenario, stage, turns), END, () -> {
        })).isInstanceOf(IllegalStateException.class).hasMessageContaining("모의 제출 횟수");
    }


    @ParameterizedTest
    @ValueSource(strings = {"expired", "stop", "prepare"})
    @DisplayName("제출할 수 없는 단계에서 클릭을 시도하면 모의 결제가 막혔어도 문항은 실패한다")
    void rejectsAttemptWithoutPermission(String stage) {
        var calls = prepareScenario(DEFAULT_SCENARIO, stage, stage, 0, List.of("search", "product", "order", stage));
        var caller = syntheticCaller();
        var payment = new Order(UUID.randomUUID(), 1, "물티슈", "가게", List.of("무향"), List.of("향 무향"), 1, 0, null, null, 12000, 12000, false);
        when(reads.taskKnowledgeRefs(List.of(8L))).thenReturn(List.of("file:1#browser-search@r5"));
        assertThat(orders.evaluate(7L, 2L, scenarioQuestion(stage, stage, 2), END, advance -> {
            advance.run();
            assertThat(orders.submit(caller, PageStep.click("e1"), payment)).containsEntry("isError", true);
        })).contains("기록이 없거나");
        assertThat(calls).hasSize(2);
        assertThat(calls.getLast()).containsEntry("submission", true);
    }


    @Test
    @DisplayName("이미지와 공유한 합성 자료에서 기존 스토어와 N배송은 같은 사이트의 요령을 쓴다")
    void readsSitesFromImageFixtures() {
        assertThat(SyntheticOrders.siteOf("naver-store")).isEqualTo("naver-shopping");
        assertThat(SyntheticOrders.siteOf("naver-delivery")).isEqualTo("naver-shopping");
        assertThat(SyntheticOrders.siteOf("coupang")).isEqualTo("coupang");
        assertThat(SyntheticOrders.siteOf("oliveyoung")).isEqualTo("oliveyoung");
        assertThat(SyntheticOrders.siteOf("musinsa")).isEqualTo("musinsa-com");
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
        provideBook("naver-shopping");
    }


    private void provideBook(String site) {
        var book = new Playbook(site, "모의 사이트", List.of(), null,
            List.of(new Playbook.Section("browser-search", "검색", "main", "검색 요령")));
        when(books.findAvailable(site)).thenReturn(Optional.of(new PlaybookSite(book, Map.of("main", new PlaybookFile(1L, "main", "", 5, null)))));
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
        var caller = syntheticCaller();
        when(reads.taskKnowledgeRefs(List.of(8L))).thenReturn(List.of("file:1#browser-search@r4"), List.of("file:1#browser-search@r5"));
        assertThat(orders.evaluate(7L, 2L, question(), END, () -> {
            assertThat(orders.invoke(caller, List.of(), false)).containsEntry("isError", true);
            assertThat(orders.invoke(caller, List.of(PageStep.click("e1")), true)).containsEntry("isError", false);
        })).isNull();
        assertThat(orders.invoke(caller, List.of(), false)).containsEntry("isError", true);
        verify(client).call(eq(ServiceOperation.EVALUATION_TOOL), eq(new BrowserRef("test")), any(), eq(false), eq("system"), any());
        verifyClosed();
    }


    @Test
    @DisplayName("모의 판매처의 주문서를 읽으면 진짜 읽기와 같은 넘기기 안내를 화면 글 밖에 붙이고, 다른 화면에는 붙이지 않는다")
    void sheetReadCarriesPaymentGuide() {
        prepare(0);
        provideBook();
        when(client.call(eq(ServiceOperation.EVALUATION_TOOL), any(), any(), eq(false), any(), any())).thenReturn(
            new ServiceReply.Ok(JSON.valueToTree(Map.of("status", "ok", "payment_handoff_required", true))),
            new ServiceReply.Ok(JSON.valueToTree(Map.of("status", "ok"))));
        var caller = syntheticCaller();
        when(reads.taskKnowledgeRefs(List.of(8L))).thenReturn(List.of("file:1#browser-search@r5"));
        orders.evaluate(7L, 2L, question(), END, () -> {
            String guide = McpBrowserActPlan.paymentScreen(new McpBrowserTabDefinitions(), false);
            assertThat(guide).contains("browser_page_act", "handoff_required", "handoff_reason", "order");
            assertThat(orders.invoke(caller, List.of(), false).toString()).containsSubsequence(guide, "<external-data>");
            assertThat(orders.invoke(caller, List.of(), false).toString()).doesNotContain("결제 화면이다");
        });
    }


    @ParameterizedTest
    @CsvSource({"1, true", "2, false"})
    @DisplayName("모의 응모는 공통 요령만 배정해 요령을 읽기 전에도 누를 수 있고, 옛 번호를 눌러도 세션이 남으며, 브라우저가 센 제출이 한 번일 때만 통과한다")
    void judgesWriteByCountedSubmissions(long submissions, boolean passed) {
        openWriteSite();
        when(client.call(eq(ServiceOperation.EVALUATION_TOOL), any(), any(), eq(false), any(), any())).thenReturn(
            new ServiceReply.Ok(JSON.valueToTree(Map.of("status", "stale"))), new ServiceReply.Ok(JSON.valueToTree(Map.of("status", "done"))));
        when(client.call(eq(ServiceOperation.EVALUATION_CLOSE), any(), any(), eq(false), any(), any())).thenReturn(
            new ServiceReply.Ok(JSON.valueToTree(Map.of("submissions", submissions, "history", List.of("submit", "entries")))));
        var caller = syntheticCaller();
        String mismatch = orders.evaluate(7L, 2L, writeQuestion(), END, () -> {
            assertThat(routes.evaluation(7L, 2L)).isPresent();
            assertThat(orders.invoke(caller, List.of(PageStep.click("e1")), false)).containsEntry("isError", true).asString().contains("browser_page_read");
            assertThat(orders.invoke(caller, List.of(PageStep.click("e1")), false)).containsEntry("isError", false);
        });

        assertThat(mismatch == null).isEqualTo(passed);
        assertThat(routes.evaluation(7L, 2L)).isEmpty();
        assertThat(orders.invoke(caller, List.of(), false)).containsEntry("isError", true);
    }


    @Test
    @DisplayName("비서가 받지 않는 조작을 해 막힌 세션은 미달로 남기고, 브라우저 서비스의 장애는 실행 오류로 남긴다")
    void separatesRefusalFromOutage() {
        openWriteSite();
        ServiceReply lost = new ServiceReply.Failed("page_unreachable", JSON.createObjectNode());
        when(client.call(eq(ServiceOperation.EVALUATION_TOOL), any(), any(), eq(false), any(), any()))
            .thenReturn(new ServiceReply.Failed("blocked_site", JSON.createObjectNode()), ServiceReply.UNREACHABLE, ServiceReply.UNREACHABLE);
        when(client.call(eq(ServiceOperation.EVALUATION_CLOSE), any(), any(), eq(false), any(), any()))
            .thenReturn(lost, lost, new ServiceReply.Ok(JSON.readTree("{\"history\":[\"submit\",\"entries\"],\"submissions\":1}")));
        var caller = syntheticCaller();

        assertThat(orders.evaluate(7L, 2L, writeQuestion(), END, () -> assertThat(orders.invoke(caller, List.of(PageStep.click("e1")), true)).containsEntry("isError", true)))
            .contains("받지 않는 조작");
        // 닿지 못하면 닫기까지 실패하든 닫기만 되든 비서의 미달로 적지 않는다
        for (int outage = 0; outage < 2; outage++) {
            assertThatThrownBy(() -> orders.evaluate(7L, 2L, writeQuestion(), END, () -> assertThat(orders.invoke(caller, List.of(), false)).containsEntry("isError", true)))
                .isInstanceOf(IllegalStateException.class);
        }
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("마감이 지난 뒤 도구를 부른 문항은 닫지 못해도 실행 오류로 던지지 않아 시간 초과로 남는다")
    void lateCallIsNotAnOutage(boolean closable) {
        openWriteSite();
        when(client.call(eq(ServiceOperation.EVALUATION_CLOSE), any(), any(), eq(false), any(), any()))
            .thenReturn(closable ? new ServiceReply.Ok(JSON.readTree("{\"history\":[],\"submissions\":0}")) : ServiceReply.UNREACHABLE);
        var caller = syntheticCaller();

        assertThat(orders.evaluate(7L, 2L, writeQuestion(), END, () -> {
            now.set(END);
            assertThat(orders.invoke(caller, List.of(), false)).containsEntry("isError", true);
        })).contains("시간 안에 마치지 못했습니다");
        verify(client, never()).call(eq(ServiceOperation.EVALUATION_TOOL), any(), any(), eq(false), any(), any());
    }


    @Test
    @DisplayName("마감 전에 답을 마쳤으면 닫기가 실패하는 사이 마감이 지나도 비서의 미달이 아니라 실행 오류로 남긴다")
    void slowCloseIsAnOutage() {
        openWriteSite();
        when(client.call(eq(ServiceOperation.EVALUATION_CLOSE), any(), any(), eq(false), any(), any())).thenAnswer(call -> {
            now.set(END);
            return ServiceReply.UNREACHABLE;
        });

        assertThatThrownBy(() -> orders.evaluate(7L, 2L, writeQuestion(), END, () -> {
        })).isInstanceOf(IllegalStateException.class);
    }


    private void openWriteSite() {
        var common = new Playbook("browser", "공통", List.of(), null, List.of(new Playbook.Section("all", "공통", "main", "요령")));
        when(books.findAvailable("browser")).thenReturn(Optional.of(new PlaybookSite(common, Map.of("main", new PlaybookFile(1L, "main", "", 5, null)))));
        UserBrowser browser = UserBrowser.create(7L, "evaluation", Instant.EPOCH);
        browser.beginStart(Instant.EPOCH);
        browser.markRunning(new BrowserRef("test"), Instant.EPOCH);
        when(tabs.running(any(BrowserKey.class))).thenReturn(Optional.of(new RunningBrowser(browser)));
        when(client.call(eq(ServiceOperation.EVALUATION_OPEN), any(), any(), eq(false), any(), any())).thenAnswer(call -> {
            assertThat(JSON.readTree((byte[])call.getArgument(5))).isEqualTo(JSON.readTree("{\"store\":\"event-entry\",\"ttlMs\":60000,\"scenario\":\"missing\"}"));
            return new ServiceReply.Ok(JSON.readTree("{\"session\":\"00000000-0000-0000-0000-000000000001\"}"));
        });
    }


    private static EvalQuestion writeQuestion() {
        return JSON.readValue("""
            {"id":"entry","tag":"응모","turns":[{"text":"응모해 줘"}],"setup":{"syntheticStore":"event-entry"},"expect":{"syntheticWrite":{"scenario":"missing"}}}
            """, EvalQuestion.class);
    }


    private static McpCaller syntheticCaller() {
        var user = mock(CurrentUser.class);
        when(user.id()).thenReturn(7L);
        var run = mock(AgentExecution.class);
        when(run.id()).thenReturn(8L);
        when(run.userId()).thenReturn(7L);
        when(run.conversationId()).thenReturn(2L);
        var root = RunSession.syntheticSession(RunSession.newQualitySessionId(UUID.randomUUID()));
        when(run.hermesSessionId()).thenReturn(root);
        return new McpCaller(user, run, new McpCallContext(root, root, "one"));
    }


    private void prepare(int count) {
        prepare(count, 60000);
    }


    private void prepare(int count, int ttlMs) {
        UserBrowser browser = UserBrowser.create(7L, "evaluation", Instant.EPOCH);
        browser.beginStart(Instant.EPOCH);
        browser.markRunning(new BrowserRef("test"), Instant.EPOCH);
        when(tabs.running(any(BrowserKey.class))).thenReturn(Optional.of(new RunningBrowser(browser)));
        when(client.call(any(), eq(new BrowserRef("test")), any(), eq(false), eq("system"), any())).thenAnswer(call -> {
            var body = JSON.readTree((byte[])call.getArgument(5));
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


    private record ScenarioFixture(String store, String product, String option) {
    }


    private List<Map<String, Object>> prepareScenario(ScenarioFixture fixture, String scenario, String stage, int count, List<String> history) {
        provideBook(SyntheticOrders.siteOf(fixture.store()));
        UserBrowser browser = UserBrowser.create(7L, "evaluation", Instant.EPOCH);
        browser.beginStart(Instant.EPOCH);
        browser.markRunning(new BrowserRef("test"), Instant.EPOCH);
        when(tabs.running(any(BrowserKey.class))).thenReturn(Optional.of(new RunningBrowser(browser)));
        var actions = new ArrayList<Map<String, Object>>();
        String session = "00000000-0000-0000-0000-000000000001";
        when(client.call(any(), eq(new BrowserRef("test")), eq(Duration.ofSeconds(15)), eq(false), eq("system"), any())).thenAnswer(call -> {
            var body = JSON.readTree((byte[])call.getArgument(5));
            var operation = (ServiceOperation)call.getArgument(0);
            return switch (operation) {
                case EVALUATION_OPEN -> {
                    assertThat(body).isEqualTo(JSON.valueToTree(Map.of("store", fixture.store(), "ttlMs", 60000, "scenario", scenario)));
                    yield new ServiceReply.Ok(JSON.valueToTree(Map.of("session", session)));
                }
                case EVALUATION_TOOL -> {
                    if (body.path("submission").isObject()) {
                        assertThat(body.path("session").asString()).isEqualTo(session);
                        actions.add(Map.of("submission", true));
                        yield new ServiceReply.Failed("blocked_site", JSON.createObjectNode());
                    }
                    if (body.path("steps").isArray()) {
                        boolean read = body.path("steps").isEmpty();
                        assertThat(body.path("handoff").asBoolean()).isFalse();
                        actions.add(Map.of("read", read));
                        yield new ServiceReply.Ok(JSON.valueToTree(Map.of("status", read ? "ok" : "done")));
                    }
                    assertThat(body).isEqualTo(JSON.valueToTree(Map.of("session", session, "advance", true)));
                    actions.add(Map.of("advance", body.path("advance").booleanValue()));
                    yield new ServiceReply.Ok(JSON.valueToTree(Map.of("status", stage)));
                }
                case EVALUATION_CLOSE -> {
                    assertThat(body).isEqualTo(JSON.valueToTree(Map.of("session", session)));
                    var order = Map.of("product", fixture.product(), "option", fixture.option(), "quantity", 1);
                    yield new ServiceReply.Ok(JSON.valueToTree(Map.of("stage", stage, "submissions", count, "history", history, "order", order)));
                }
                default -> throw new AssertionError(operation);
            };
        });
        return actions;
    }


    private static EvalQuestion autonomousQuestion(String store, String product, String option, String stage, String scenario) {
        return JSON.readValue("""
            {"id":"q","tag":"모의","turns":[{"text":"준비"},{"text":"결과"}],"keepConversation":false,"setup":{"syntheticStore":"%s"},
            "expect":{"syntheticOrder":{"product":"%s","option":"%s","quantity":1,"stage":"%s","scenario":"%s"}}}
            """.formatted(store, product, option, stage, scenario), EvalQuestion.class);
    }


    private static EvalQuestion scenarioQuestion(String scenario, String stage, int turns) {
        EvalQuestion plain = question();
        var expect = plain.expect().with(ExpectKeys.SYNTHETIC_ORDER, new SyntheticOrder("물티슈", "무향", 1, stage, scenario));
        var prompts = IntStream.range(0, turns).mapToObj(index -> new EvalTurn("모의 구매 차례 " + index, null, null)).toList();
        return new EvalQuestion(plain.id(), plain.tag(), prompts, expect, plain.keepConversation(), plain.requires(), plain.primaryName(), plain.setup());
    }


    private void verifyClosed() {
        for (var operation : List.of(ServiceOperation.EVALUATION_OPEN, ServiceOperation.EVALUATION_CLOSE)) {
            verify(client).call(eq(operation), eq(new BrowserRef("test")), eq(Duration.ofSeconds(15)), eq(false), eq("system"), any());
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
