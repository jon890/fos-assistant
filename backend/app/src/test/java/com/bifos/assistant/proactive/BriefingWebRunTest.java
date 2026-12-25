package com.bifos.assistant.proactive;

import com.bifos.assistant.mcp.tool.payment.application.dto.DialogAnswerCall;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentIdentityCall;
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.mcp.tool.payment.application.McpPaymentIdentityTool;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.mcp.tool.payment.application.McpPurchaseDialogTool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.connector.handoff.application.HandoffLoginTurns;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.infra.NotificationRepository;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices.ResumeScope;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.UUID;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.task.application.BriefingResume;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.BriefingWebReads;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 웹 서비스를 넣은 사용자의 아침 브리핑 발화를 본다(docs/features/proactive/briefing-personalization/spec.md 의 REQ6, DECISION18, DECISION32). 연결한
 * 서비스가 하나도 없는 사용자다. 주소는 지어낸 값이고 대역 Hermes 가 답한다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
@OverrideProperties("assistant.browser.enabled=true")
class BriefingWebRunTest extends EventWatchTestSupport {

    /** Asia/Seoul 2026-11-03(화) 07:00 이다. */
    private static final Instant SEVEN = Instant.parse("2026-11-02T22:00:00Z");
    private static final String CALENDAR = "https://calendar.example.com/home";
    private static final String BRIEFING = "좋은 아침이에요. 오늘 10시 회의가 있어요.";

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    BriefingWebReads webSettings;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    BrowserAgentControl browserControl;

    @Autowired
    BriefingBrowserScope scope;

    @Autowired
    BriefingWebServices webServices;

    @Autowired
    BriefingResume resume;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    HandoffLoginTurns loginTurns;

    @Autowired
    BrowserToolAccess toolAccess;
    @Autowired
    McpPaymentTools paymentTools;
    @Autowired
    McpPaymentIdentityTool paymentIdentity;
    @Autowired
    McpPurchaseDialogTool purchaseDialog;

    @Autowired
    NotificationRepository notifications;

    private CurrentUser owner;
    private Task task;


    @BeforeEach
    void prepareBriefing() {
        // 연결이 없는 사용자다. 기본 비서만 있다
        owner = newUser();
        primaries.make(owner, newAgent(owner));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        task = briefings.ensure(owner.id()).orElseThrow();
        browserControl.setUser(owner, true);
        stub().willAnswer(command -> answer(BRIEFING));
    }


    @AfterEach
    void cleanRuns() {
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", owner.id());
        jdbc.update("DELETE FROM notification WHERE user_id = ?", owner.id());
    }


    @Test
    @DisplayName("연결한 서비스가 없어도 켜진 웹 서비스가 있으면 브리핑이 열리고, 입력에 웹 서비스 구역이, 지시에 웹 서비스만 읽는 브라우저 줄이 들어간다")
    void webOnlyUserGetsBriefingWithWebSection() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        webSettings.add(owner, null, "https://news.example.org/today", "머리기사 세 개");
        String off = briefings.withConnectors(owner.id(), briefings.get(owner)).webServices().get(1).id();
        webSettings.update(owner, off, false, null);

        TaskRun run = fire(SEVEN);

        assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.input()).contains("웹 서비스(기본 비서가 내 브라우저로 직접 읽는다)",
            "| 이름: example.com | 주소: " + CALENDAR + " | 읽을 것: 오늘과 내일 일정");
        assertThat(sent.input()).as("끈 웹 서비스는 넣지 않는다").doesNotContain("news.example.org");
        assertThat(sent.instructions()).contains("그 밖에 필요한 공개 웹 페이지도 별도로 읽을 수 있다")
            .doesNotContain("브라우저 조작 도구는 이 실행에서 거절되니");
    }


    @Test
    @DisplayName("사용자가 에이전트의 브라우저 사용을 꺼 두었으면 브리핑은 열리지만 웹 서비스 구역을 넣지 않는다")
    void browserSwitchOffLeavesWebOutOfInput() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        browserControl.setUser(owner, false);

        TaskRun run = fire(SEVEN);

        assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.input()).doesNotContain("웹 서비스(기본 비서가");
        assertThat(sent.instructions()).doesNotContain("브라우저 조작 도구는 이 실행에서 거절되니");
    }


    @Test
    @DisplayName("웹 서비스를 모두 껐고 연결한 서비스도 없으면 브리핑을 열지 않고 건너뛴다")
    void disabledWebServicesAloneSkipBriefing() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        String id = briefings.withConnectors(owner.id(), briefings.get(owner)).webServices().get(0).id();
        webSettings.update(owner, id, false, null);
        int before = stub().received().size();

        TaskRun run = fire(SEVEN);

        assertThat(run.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(run.reason()).isEqualTo(TaskRunReason.NO_CONNECTIONS);
        assertThat(stub().received()).hasSize(before);
    }


    @Test
    @DisplayName("확인된 로그인 안내를 모델이 둔 소식 사이에 남기고 설정과 짚은 일 기록에 같은 웹 서비스를 적는다")
    void loginRequiredServiceGetsLoginLine() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        String webId = webId(0);
        stub().willAnswer(command -> {
            asModel(access -> {
                assertThat(scope.beforeOpen(access.root(), CALENDAR)).isEmpty();
                scope.loginRequired(access.root());
            });
            return answer("""
                좋은 아침이에요.
                <result title="오늘">
                <item emoji="☀️">맑음</item>
                <item login="%s" note="달력을 보려면 다시 로그인해 주세요"></item>
                <item>택배 도착</item>
                </result>""".formatted(webId));
        });

        TaskRun run = fire(SEVEN);

        assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(briefingAnswer().content()).containsSubsequence("맑음",
            "<item emoji=\"🔑\" note=\"달력을 보려면 다시 로그인해 주세요\" resume=\"r1\">example.com</item>", "택배 도착")
            .doesNotContain("login=");
        assertThat(briefings.withConnectors(owner.id(), briefings.get(owner)).webServices().get(0).loginRequired()).isTrue();
        ResumeItems.Item item = lastCheck().resumeItems().item("r1").orElseThrow();
        assertThat(item.web()).isEqualTo(webId);
        assertThat(item.stops()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE user_id = ?", Long.class, owner.id())).as("넘기기 줄").isZero();
    }


    @Test
    @DisplayName("로그인 줄의 이어 하기를 누르면 정해 둔 글이 대기 줄로 가고, 그 turn 의 입력에 웹 서비스 구역이 들며, 그 turn 의 브라우저 범위는 그 서비스 하나다")
    void resumeOfLoginLineOpensScopedReadTurn() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        webSettings.add(owner, null, "https://news.example.org/today", "머리기사 세 개");
        stub().willAnswer(command -> {
            asModel(access -> {
                assertThat(scope.beforeOpen(access.root(), CALENDAR)).isEmpty();
                scope.loginRequired(access.root());
            });
            return answer(BRIEFING);
        });
        fire(SEVEN);
        Long answerId = briefingAnswer().id();
        stub().willAnswer(command -> answer("달력을 다시 읽었어요."));

        ResumeAnswer resumed = resume.resume(owner, answerId, "r1");
        awaitIdle();
        ResumeAnswer again = resume.resume(owner, answerId, "r1");

        assertThat(resumed.outcome()).isEqualTo(ResumeOutcome.RESUMED);
        assertThat(again.outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.input()).contains("example.com 로그인하고 다시 읽어 줘", "[브리핑의 웹 서비스 다시 읽기]", "주소: " + CALENDAR,
            "읽을 것: 오늘과 내일 일정", "browser_login_needed");
        assertThat(sent.instructions()).as("다시 읽기는 보기만 한다").contains(UnattendedInstructions.SECTION);
        assertThat(sent.input()).as("다른 웹 서비스는 주지 않는다").doesNotContain("news.example.org");
        ResumeItems.Item item = lastCheck().resumeItems().item("r1").orElseThrow();
        assertThat(item.runExecutionIds()).as("읽기 turn 의 루트 실행").hasSize(1);
        Long readRoot = item.runExecutionIds().get(0);
        assertThat(webServices.resumed(owner.id(), readRoot)).map(scope -> scope.services().stream().map(web -> web.url()).toList()).contains(List.of(CALENDAR));
        BrowserScopeAccess access = scope.access(caller(readRoot));
        assertThat(access.scoped()).isTrue();
        assertThat(access.root().briefing()).isFalse();
        assertThat(String.valueOf(scope.beforeOpen(access.root(), "https://news.example.org/today").orElseThrow())).contains("outside_service");
        assertThat(webServices.resumed(owner.id(), readRoot + 1000)).as("그 밖의 실행은 범위가 없다").isEmpty();
    }


    @Test
    @DisplayName("이어 하기를 누르기 전에 그 웹 서비스를 지웠으면 그만둔 일이고, 그사이 읽어 로그인 필요가 꺼졌으면 이미 끝난 일이다")
    void resumeOfLoginLineAnswersGoneAndReadServices() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        String webId = webId(0);
        stub().willAnswer(command -> {
            asModel(access -> {
                assertThat(scope.beforeOpen(access.root(), CALENDAR)).isEmpty();
                scope.loginRequired(access.root());
            });
            return answer(BRIEFING);
        });
        fire(SEVEN);
        Long answerId = briefingAnswer().id();
        int before = stub().received().size();

        webServices.markLogin(owner.id(), Map.of(webId, false));
        assertThat(resume.resume(owner, answerId, "r1").outcome()).isEqualTo(ResumeOutcome.FINISHED);
        webSettings.delete(owner, webId);
        assertThat(resume.resume(owner, answerId, "r1").outcome()).isEqualTo(ResumeOutcome.STOPPED);

        awaitIdle();
        assertThat(stub().received()).as("다시 시키지 않는다").hasSize(before);
    }


    @Test
    @DisplayName("한 서비스를 읽고 다른 서비스를 읽지 못한 날은 읽지 못한 서비스에만 읽지 못했어요 줄이 붙고, 읽은 서비스의 로그인 필요는 꺼진다")
    void unreadServiceGetsFailedLineOnly() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        webSettings.add(owner, null, "https://news.example.org/today", "머리기사 세 개");
        webServices.markLogin(owner.id(), Map.of(webId(0), true));
        stub().willAnswer(command -> {
            asModel(access -> {
                assertThat(scope.beforeOpen(access.root(), CALENDAR)).isEmpty();
                assertThat(scope.afterOpen(access.root(), caller(rootOfRunningBriefing()), "TAB1", CALENDAR)).isEmpty();
                scope.read(access.root(), caller(rootOfRunningBriefing()), "T1", "calendar.example.com");
            });
            return answer("좋은 아침이에요.\n<result title=\"오늘\">\n<item emoji=\"📅\" web=\"" + webId(0) + "\">10시 회의</item>\n</result>");
        });

        fire(SEVEN);

        String content = briefingAnswer().content();
        assertThat(content).contains("<item emoji=\"📅\">10시 회의</item>", "<item emoji=\"⚠️\" note=\"읽지 못했어요\">example.org</item>")
            .doesNotContain("web=", "🔑");
        assertThat(briefings.withConnectors(owner.id(), briefings.get(owner)).webServices().get(0).loginRequired()).as("읽은 서비스").isFalse();
        assertThat(lastCheck().resumeItems()).as("로그인 줄이 없으면 짚은 일 기록도 없다").isNull();
    }


    @Test
    @DisplayName("모델이 조용히 끝낸 날에도 읽지 못한 웹 서비스가 있으면 정해 둔 첫 줄과 읽지 못했어요 줄로 답을 남긴다")
    void silentBriefingStillReportsUnreadService() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        stub().willAnswer(command -> answer("[SILENT]"));

        TaskRun run = fire(SEVEN);

        assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(briefingAnswer().content()).startsWith("오늘 확인할 것이 있어요.")
            .contains("<result title=\"웹 서비스\">", "<item emoji=\"⚠️\" note=\"읽지 못했어요\">example.com</item>");
        // 실패 줄만 있는 날에도 답이 남았으므로 브리핑 알림을 보낸다
        assertThat(notifications.findAll()).filteredOn(notification -> notification.userId().equals(owner.id())).singleElement()
            .satisfies(notification -> assertThat(notification.kind()).isEqualTo(NotificationKind.MORNING_BRIEFING));
    }


    @Test
    @DisplayName("웹 서비스 여섯 개를 넣으면 여섯 개가 모두 입력의 웹 서비스 구역에 들어간다")
    void sixWebServicesAllEnterInput() throws InterruptedException {
        for (int i = 1; i <= 6; i++) {
            webSettings.add(owner, null, "https://site" + i + ".example.com/page" + i, "읽을 것 " + i);
        }

        TaskRun run = fire(SEVEN);

        assertThat(run.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        HermesRunCommand sent = stub().received().getLast();
        for (int i = 1; i <= 6; i++) {
            assertThat(sent.input()).contains("주소: https://site" + i + ".example.com/page" + i + " | 읽을 것: 읽을 것 " + i);
        }
    }


    @Test
    @DisplayName("일주일이 넘은 브리핑 답의 로그인 줄은 이어 하기를 받지 않고 그만둔 일로 답하며 읽기 turn 을 열지 않는다")
    void resumeOfOldLoginLineIsRefused() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        loginRequiredBriefing();
        Long answerId = briefingAnswer().id();
        int before = stub().received().size();

        clock.set(SEVEN.plus(Duration.ofDays(7)).plusSeconds(120));
        ResumeAnswer old = resume.resume(owner, answerId, "r1");

        assertThat(old.outcome()).isEqualTo(ResumeOutcome.STOPPED);
        awaitIdle();
        assertThat(stub().received()).as("다시 시키지 않는다").hasSize(before);
        assertThat(lastCheck().resumeItems().item("r1").orElseThrow().runExecutionIds()).isEmpty();
    }


    @Test
    @DisplayName("읽기 turn 이 열린 뒤 그 웹 서비스를 끄면 그 turn 의 브라우저 도구는 보통 대화의 권한으로 풀리지 않고 모두 거절된다")
    void readTurnIsRefusedAfterServiceSwitchedOff() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        String webId = webId(0);
        Long readRoot = readTurnRoot();

        webSettings.update(owner, webId, false, null);

        assertThat(webServices.resumed(owner.id(), readRoot)).as("범위는 그대로이고 서비스만 빈다").contains(new ResumeScope(List.of()));
        BrowserScopeAccess access = scope.access(caller(readRoot));
        assertThat(access.scoped()).isFalse();
        assertThat(access.refusal()).as("판정하지 않는 실행이 되지 않는다").isNotNull();
        assertThat(toolAccess.readOnlyScope(caller(readRoot), "넘기지 않았다")).as("카드를 띄우는 도구").isPresent();
    }


    @Test
    @DisplayName("읽기 turn 이 열린 뒤 그 웹 서비스를 지워도 그 turn 의 브라우저 도구는 모두 거절된다")
    void readTurnIsRefusedAfterServiceDeleted() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        String webId = webId(0);
        Long readRoot = readTurnRoot();

        webSettings.delete(owner, webId);

        assertThat(scope.access(caller(readRoot)).refusal()).isNotNull();
    }


    @Test
    @DisplayName("읽기 turn 이 띄운 로그인 카드를 마친 뒤 이어 가는 turn 도 같은 웹 서비스 하나만 범위라, 다른 사이트 열기와 글 넣기, 화면 넘기기가 거절된다")
    void turnContinuedAfterLoginCardKeepsOneServiceScope() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        webSettings.add(owner, null, "https://news.example.org/today", "머리기사 세 개");
        Long readRoot = readTurnRoot();
        AgentExecution read = executions.findById(readRoot).orElseThrow();
        // 카드를 마치면 새 루트 실행으로 이어 간다
        AgentExecution next = continuedRun(read);

        loginTurns.continued(owner.id(), readRoot, next.id());

        assertThat(lastCheck().resumeItems().item("r1").orElseThrow().runExecutionIds()).containsExactly(readRoot, next.id());
        assertThat(webServices.resumed(owner.id(), next.id())).map(found -> found.services().stream().map(web -> web.url()).toList()).contains(List.of(CALENDAR));
        BrowserScopeAccess access = scope.access(caller(next.id()));
        assertThat(access.scoped()).as("글 넣기와 쓰기 누르기는 범위가 있는 루트에서 거절된다").isTrue();
        assertThat(access.root().briefing()).isFalse();
        assertThat(scope.beforeOpen(access.root(), CALENDAR)).isEmpty();
        assertThat(String.valueOf(scope.beforeOpen(access.root(), "https://news.example.org/today").orElseThrow())).contains("outside_service");
        assertThat(String.valueOf(scope.beforeOpen(access.root(), "https://www.example.net/").orElseThrow())).contains("outside_service");
        assertThat(String.valueOf(toolAccess.readOnlyScope(caller(next.id()), "넘기지 않았다").orElseThrow())).contains("read_only");
        // 읽기만 하는 이어 가기는 화면 넘기기로 사람에게 조작을 부탁하지 않는다
        assertThat(String.valueOf(paymentTools.screen(caller(next.id()), "identity", "current", null, null))).contains("read_only");
        assertThat(String.valueOf(paymentTools.handoff(caller(next.id()), "current", PaymentHandoffs.Stage.ORDER_SHEET, null))).contains("읽기만 하는 일이라");
        assertThat(String.valueOf(paymentTools.handoff(caller(next.id()), "current", PaymentHandoffs.Stage.VERIFY, null))).as("맡긴 구매의 인증 넘기기").contains("read_only");
        assertThat(String.valueOf(paymentIdentity.call(caller(next.id()), new PaymentIdentityCall(List.of(), List.of(), "", false)))).as("본인 정보 준비").contains("read_only");
        assertThat(String.valueOf(purchaseDialog.call(caller(next.id()), new DialogAnswerCall("결제할까요?", true, true)))).as("사이트의 확인 창 답").contains("read_only");

        // 보통 turn 에서 이어 가는 turn 은 범위가 없다
        AgentExecution plain = continuedRun(read);
        AgentExecution after = continuedRun(read);
        loginTurns.continued(owner.id(), plain.id(), after.id());
        assertThat(scope.access(caller(after.id()))).isEqualTo(BrowserScopeAccess.NONE);

        // 앞 실행을 확인하지 못하면 읽기 turn 이었을 수 있어 새 루트의 브라우저 도구를 막는다
        AgentExecution unknown = continuedRun(read);
        loginTurns.continued(owner.id(), Long.MAX_VALUE, unknown.id());
        assertThat(scope.access(caller(unknown.id())).refusal()).isNotNull();
    }


    /** 달력이 로그인이 필요한 채로 끝난 브리핑을 돌린다. 답에 r1 로그인 줄이 남는다. */
    private void loginRequiredBriefing() throws InterruptedException {
        stub().willAnswer(command -> {
            asModel(access -> {
                assertThat(scope.beforeOpen(access.root(), CALENDAR)).isEmpty();
                scope.loginRequired(access.root());
            });
            return answer(BRIEFING);
        });
        fire(SEVEN);
        stub().willAnswer(command -> answer("달력을 다시 읽었어요."));
    }


    /** 같은 대화에서 지금 막 시작한 새 루트 실행이다. */
    private AgentExecution continuedRun(AgentExecution previous) {
        AgentExecution created = McpCallSigner.running(executions, owner.id(), previous.conversationId(), previous.profileName(), "root-" + UUID.randomUUID());
        jdbc.update("UPDATE agent_execution SET started_at = ? WHERE id = ?", Timestamp.from(clock.instant()), created.id());
        return executions.findById(created.id()).orElseThrow();
    }


    /** 로그인 줄의 [이어 하기] 를 눌러 연 읽기 turn 의 루트 실행이다. */
    private Long readTurnRoot() throws InterruptedException {
        loginRequiredBriefing();
        assertThat(resume.resume(owner, briefingAnswer().id(), "r1").outcome()).isEqualTo(ResumeOutcome.RESUMED);
        awaitIdle();
        return lastCheck().resumeItems().item("r1").orElseThrow().runExecutionIds().get(0);
    }


    @Test
    @DisplayName("브라우저 사용을 꺼 둔 사용자의 브리핑 답에는 웹 서비스마다 꺼져 있어 읽지 못했다는 까닭 줄이 붙는다")
    void switchedOffBrowserLeavesReasonLine() throws InterruptedException {
        webSettings.add(owner, null, CALENDAR, "오늘과 내일 일정");
        browserControl.setUser(owner, false);

        fire(SEVEN);

        assertThat(briefingAnswer().content()).contains(BRIEFING,
            "<item emoji=\"⚠️\" note=\"에이전트의 브라우저 사용이 꺼져 있어 읽지 못했어요\">example.com</item>");
    }


    /** 도는 브리핑의 루트 실행으로 브라우저 범위 판정을 부른다. 대역 Hermes 가 답하기 전에 모델이 브라우저 도구를 쓴 것처럼 둔다. */
    private void asModel(Consumer<BrowserScopeAccess> calls) {
        BrowserScopeAccess access = scope.access(caller(rootOfRunningBriefing()));
        assertThat(access.scoped()).as("브리핑 루트의 범위").isTrue();
        calls.accept(access);
    }


    private Long rootOfRunningBriefing() {
        return jdbc.queryForObject("SELECT root_execution_id FROM proactive_check WHERE user_id = ? ORDER BY id DESC LIMIT 1", Long.class, owner.id());
    }


    private McpCaller caller(Long executionId) {
        return new McpCaller(owner, executions.findById(executionId).orElseThrow(), new McpCallContext("root", "root", "call_1"));
    }


    private ProactiveCheck lastCheck() {
        Long id = jdbc.queryForObject("SELECT id FROM proactive_check WHERE user_id = ? ORDER BY id DESC LIMIT 1", Long.class, owner.id());
        return checks.findById(id).orElseThrow();
    }


    private ChatMessage briefingAnswer() {
        return messages.findByConversationIdOrderByIdAsc(rooms.find(owner.id()).orElseThrow().id()).stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT).reduce((first, second) -> second).orElseThrow();
    }


    private String webId(int index) {
        return briefings.withConnectors(owner.id(), briefings.get(owner)).webServices().get(index).id();
    }


    private TaskRun fire(Instant at) throws InterruptedException {
        clock.set(at);
        TaskRun run = runs.save(TaskRun.queued(task.id(), owner.id(), at, at));
        starter.startQueued(at);
        awaitIdle();
        starter.startQueued(at.plusSeconds(1));
        return runs.findById(run.id()).orElseThrow();
    }
}
