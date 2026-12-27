package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.domain.DeliveryItem;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.BriefingStops;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.task.application.dto.Revisit;
import com.bifos.assistant.task.application.dto.RevisitState;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 아침 브리핑이 한 사용자의 멈춘 일을 모으고 일 하나로 묶고 짚은 것을 뺀다(resume-yesterday 스펙 REQ2, REQ3). 실행 줄, 판정 줄, 메시지는 각 경로가 남기는
 * 모양으로 직접 넣는다. 선택 카드의 답함 규칙 자체는 {@code OpenAsksTest} 가 본다.
 */
@BackendIntegrationTest
class BriefingStopsTest {
    private static final Instant NOW = Instant.parse("2026-12-05T00:00:00Z");
    private static final Duration WINDOW = Duration.ofDays(7);
    private static final String STORE = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n"
        + "<option>마트</option>\n<option>시장</option>\n</ask>";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    ResultDeliveryRepository deliveries;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    DelegatedAskOpening askOpening;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    BriefingStops briefingStops;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private long second;


    @BeforeEach
    void setUp() {
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "비서");
        room = fixture.room(owner, agent, NOW.minus(Duration.ofDays(30)));
        second = 0;
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM notification WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM proactive_check WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE user_id = ?)", owner.id());
        fixture.cleanup();
    }


    @Test
    @DisplayName("한 루트의 로그인과 승인은 한 항목이고 다른 대화의 결과를 모르는 승인, 만료 승인, 연결 넘기기가 멈춘 때 순으로 들며 자리 글이 종류를 따른다")
    void collectsActionStops() {
        AgentExecution shopping = turn(room, "두유 주문해 줘\n저번 거랑 같은 걸로");
        UUID login = fixture.handoff(shopping, shopping.startedAt().plusSeconds(1), null, null);
        UUID approval = fixture.action(shopping, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        Conversation archive = fixture.archive(owner, agent, NOW.minus(Duration.ofDays(10)));
        AgentExecution mail = turn(archive, "메일 보내 줘");
        UUID unknown = fixture.action(mail, "gmail", "send_mail", "WRITE", "UNKNOWN", null, null);
        AgentExecution expiredTurn = turn(archive, "일정 올려 줘");
        UUID expired = fixture.action(expiredTurn, "calendar", "create_event", "WRITE", "EXPIRED", expiredTurn.startedAt().plusSeconds(30),
            null);
        AgentExecution connect = turn(archive, "노션 정리해 줘");
        UUID connection = fixture.handoff(connect, connect.startedAt().plusSeconds(1), null, null);
        jdbc.update("UPDATE connector_action SET handoff_need = 'CONNECTION' WHERE public_id = ?", FinishedWorkFixture.bytes(connection));

        List<Stop> stops = collect();

        assertThat(stops).extracting(Stop::id, Stop::keys, Stop::work, Stop::defaultChat).containsExactly(
            tuple("r1", List.of("action:" + approval, "action:" + login), "answer:" + shopping.id(), true),
            tuple("r2", List.of("action:" + unknown), "answer:" + mail.id(), false),
            tuple("r3", List.of("action:" + expired), "answer:" + expiredTurn.id(), false),
            tuple("r4", List.of("action:" + connection), "answer:" + connect.id(), false));
        assertThat(stops).extracting(Stop::name).containsExactly("두유 주문해 줘", "메일 보내 줘", "일정 올려 줘", "노션 정리해 줘");
        assertThat(stops).extracting(Stop::place)
            .containsExactly("gmail 승인", "gmail 결과 확인", "calendar 승인", "naver-shopping 연결");
        assertThat(stops.getFirst().lead()).isEqualTo("action:" + approval);
        assertThat(stops.getFirst().stoppedAt()).isEqualTo(shopping.startedAt());
    }


    @Test
    @DisplayName("넘기기가 대표 멈춤이면 자리 글이 사이트 로그인이다")
    void loginPlace() {
        AgentExecution shopping = turn(room, "두유 주문해 줘");
        fixture.handoff(shopping, shopping.startedAt(), null, null);

        assertThat(collect()).extracting(Stop::place).containsExactly("naver-shopping 로그인");
    }


    @Test
    @DisplayName("시간이 지나 닫힌 로그인 카드의 일은 넘기기를 적은 때에 멈춘 일로 들고 자리 글이 사이트 로그인이다")
    void collectsExpiredLogin() {
        AgentExecution shopping = turn(room, "두유 주문해 줘");
        Instant opened = shopping.startedAt().plusSeconds(1);
        UUID login = fixture.expiredLogin(shopping, opened, opened.plusSeconds(20));

        assertThat(collect()).singleElement().satisfies(stop -> {
            assertThat(stop.keys()).containsExactly("action:" + login);
            assertThat(stop.work()).isEqualTo("answer:" + shopping.id());
            assertThat(stop.place()).isEqualTo("naver-shopping 로그인");
            assertThat(stop.name()).isEqualTo("두유 주문해 줘");
            assertThat(stop.stoppedAt()).isEqualTo(opened);
        });
    }


    @Test
    @DisplayName("만료된 로그인 카드는 다시 열었거나 여는 중이거나 사이트가 막았거나 사람이 없는 실행이 띄웠으면 빠지고, 다시 열기에 실패해 되돌아온 카드는 든다")
    void skipsReopenedLogin() {
        for (String dispatch : List.of("REOPENING", "REOPENED", "BLOCKED")) {
            fixture.loginDispatch(expired(turn(archive(), dispatch)), dispatch);
        }
        AgentExecution scheduled = turn(archive(), "예약 작업");
        fixture.unattended(scheduled);
        expired(scheduled);
        UUID givenBack = expired(turn(archive(), "되돌아온 일"));

        assertThat(collect()).extracting(Stop::keys).containsExactly(List.of("action:" + givenBack));

        fixture.loginDispatch(givenBack, "REOPENED");
        assertThat(collect()).isEmpty();
    }


    @Test
    @DisplayName("만료된 로그인 뒤 같은 일에 새 판정 줄이 있거나 바로 다음 내 글의 turn 이 같은 플러그인을 썼으면 이어진 일로 빼고, 다른 플러그인이나 사람이 없는 turn 이면 든다")
    void skipsContinuedLogin() {
        AgentExecution retried = turn(archive(), "같은 일에서 다시 한 일");
        expired(retried);
        fixture.action(retried, "naver-shopping", "search_products", "READ", "SUCCEEDED", retried.startedAt().plusSeconds(600), null);
        Conversation continued = archive();
        expired(turn(continued, "두유 주문해 줘"));
        AgentExecution reply = turn(continued, "로그인했어 이어서 해 줘");
        fixture.action(reply, "naver-shopping", "search_products", "READ", "SUCCEEDED", reply.startedAt().plusSeconds(61), null);
        Conversation other = archive();
        UUID otherLogin = expired(turn(other, "우유 주문해 줘"));
        AgentExecution mail = turn(other, "메일 찾아 줘");
        fixture.action(mail, "gmail", "search_mail", "READ", "SUCCEEDED", mail.startedAt().plusSeconds(61), null);
        Conversation checked = archive();
        UUID checkedLogin = expired(turn(checked, "빵 주문해 줘"));
        AgentExecution briefing = turn(checked, null);
        fixture.unattended(briefing);
        fixture.action(briefing, "naver-shopping", "search_products", "READ", "SUCCEEDED", briefing.startedAt().plusSeconds(61), null);

        assertThat(collect()).extracting(Stop::keys)
            .containsExactly(List.of("action:" + otherLogin), List.of("action:" + checkedLogin));
    }


    @Test
    @DisplayName("비서의 브라우저 로그인이 만료된 뒤 다음 내 글의 turn 이 같은 사이트를 썼을 때만 이어진 일로 빼고, 다른 사이트의 로그인 카드를 띄웠으면 둘 다 든다")
    void expiredBrowserLoginNeedsSameSite() {
        Conversation same = archive();
        AgentExecution sameTurn = turn(same, "네이버에서 찾아 줘");
        browserSite(sameTurn, "nid.naver.com");
        browserLogin(expired(sameTurn), "naver.com");
        browserSite(turn(same, "로그인했어"), "shopping.naver.com");
        Conversation other = archive();
        AgentExecution otherTurn = turn(other, "네이버에서 찾아 줘");
        browserSite(otherTurn, "nid.naver.com");
        UUID naver = browserLogin(expired(otherTurn), "naver.com");
        AgentExecution eleven = turn(other, "11번가에서 찾아 줘");
        browserSite(eleven, "www.11st.co.kr");
        UUID elevenLogin = browserLogin(expired(eleven), "11st.co.kr");

        assertThat(collect()).extracting(Stop::keys).containsExactly(List.of("action:" + naver), List.of("action:" + elevenLogin));
    }


    @Test
    @DisplayName("다음 내 글의 turn 이 옆 하위 작업의 플러그인이나 같은 답에서 연 다른 사이트만 다시 썼으면 만료된 로그인의 일은 그대로 든다")
    void expiredLoginIgnoresNeighborTools() {
        Conversation delegated = archive();
        AgentExecution answer = turn(delegated, "두유 주문하고 메일 정리해 줘");
        UUID subtaskLogin = expired(workRun(answer, "두유 주문", "LOGIN_EXPIRED"));
        AgentExecution sibling = workRun(answer, "메일 정리", "SUCCEEDED");
        fixture.action(sibling, "gmail", "search_mail", "READ", "SUCCEEDED", sibling.startedAt().plusSeconds(61), null);
        AgentExecution mail = turn(delegated, "메일만 다시 찾아 줘");
        fixture.action(mail, "gmail", "search_mail", "READ", "SUCCEEDED", mail.startedAt().plusSeconds(61), null);
        Conversation browsed = archive();
        AgentExecution compared = turn(browsed, "네이버와 11번가에서 비교해 줘");
        browserSite(compared, "www.11st.co.kr");
        UUID naver = browserLogin(expired(compared), "naver.com");
        browserSite(turn(browsed, "11번가만 다시 봐 줘"), "www.11st.co.kr");

        assertThat(collect()).extracting(Stop::keys)
            .containsExactly(List.of("action:" + subtaskLogin), List.of("action:" + naver));
    }


    @Test
    @DisplayName("하위 작업이 띄운 만료된 로그인 카드는 옆 하위 작업이 더 돌았어도 들고, 일을 그만뒀거나 그 하위 작업이 다시 돌았거나 사람이 없는 실행에서 올라온 일이면 빠진다")
    void collectsExpiredSubtaskLogin() {
        AgentExecution answer = turn(room, "장보기 맡겨 줘");
        AgentExecution waiting = workRun(answer, "두유 주문", "LOGIN_EXPIRED");
        UUID login = expired(waiting);
        AgentExecution sibling = workRun(answer, "메일 정리", "SUCCEEDED");
        fixture.action(sibling, "gmail", "search_mail", "READ", "SUCCEEDED", sibling.startedAt().plusSeconds(600), null);
        AgentExecution stopped = workRun(turn(archive(), "그만둔 일"), "우유 주문", "LOGIN_EXPIRED");
        UUID stoppedLogin = expired(stopped);
        jdbc.update("UPDATE delegated_subtask SET work_stopped_at = ? WHERE id = (SELECT subtask_id FROM agent_execution WHERE id = ?)",
            Timestamp.from(NOW), stopped.id());
        expired(workRun(turn(archive(), "다시 돈 일"), "빵 주문", "SUCCEEDED"));
        AgentExecution promoted = workRun(turn(archive(), "올라온 일"), "과일 주문", "LOGIN_EXPIRED");
        expired(promoted);
        jdbc.update("UPDATE delegated_subtask SET origin_execution_id = NULL WHERE id = (SELECT subtask_id FROM agent_execution WHERE id = ?)",
            promoted.id());

        assertThat(collect()).singleElement().satisfies(stop -> {
            assertThat(stop.keys()).containsExactly("action:" + login);
            assertThat(stop.name()).isEqualTo("두유 주문");
        });
        assertThat(briefingStops.revisit(owner, List.of("action:" + stoppedLogin), NOW.minus(WINDOW), room.id()))
            .extractingByKey("action:" + stoppedLogin)
            .satisfies(revisit -> assertThat(revisit.state()).isEqualTo(RevisitState.CARD_STOPPED));
    }


    @Test
    @DisplayName("플러그인이나 내 브라우저를 쓴 답의 답하지 않은 선택 카드는 들고, 답 꼴로 답했거나 입력창 답으로 같은 플러그인 일이 이어졌거나 도구가 일이 아니면 빠진다")
    void collectsAskStops() {
        Conversation plugin = archive();
        AgentExecution pluginTurn = turn(plugin, "장 볼 곳 골라 줘");
        fixture.action(pluginTurn, "gmail", "search_mail", "READ", "SUCCEEDED", pluginTurn.startedAt().plusSeconds(1), null);
        ChatMessage pluginAsk = assistant(plugin, pluginTurn, STORE);
        Conversation browser = archive();
        AgentExecution browserTurn = turn(browser, "내 브라우저로 찾아 줘");
        tool(browserTurn, "mcp__fos-ctx__browser_page_read");
        ChatMessage browserAsk = assistant(browser, browserTurn, STORE);

        Conversation answered = archive();
        AgentExecution answeredTurn = turn(answered, "답한 카드");
        fixture.action(answeredTurn, "gmail", "search_mail", "READ", "SUCCEEDED", answeredTurn.startedAt().plusSeconds(1), null);
        assistant(answered, answeredTurn, STORE);
        user(answered, "가게: 마트");
        Conversation continued = archive();
        AgentExecution continuedTurn = turn(continued, "이어 간 카드");
        fixture.action(continuedTurn, "gmail", "search_mail", "READ", "SUCCEEDED", continuedTurn.startedAt().plusSeconds(1), null);
        assistant(continued, continuedTurn, STORE);
        AgentExecution reply = turn(continued, "응 저장해 줘");
        fixture.action(reply, "gmail", "save_mail", "READ", "SUCCEEDED", reply.startedAt().plusSeconds(1), null);
        Conversation web = archive();
        AgentExecution webTurn = turn(web, "검색해 줘");
        tool(webTurn, "web_search");
        assistant(web, webTurn, STORE);
        Conversation plain = archive();
        assistant(plain, turn(plain, "그냥 물어봐"), STORE);

        List<Stop> stops = collect();

        assertThat(stops).extracting(Stop::keys, Stop::work, Stop::place).containsExactly(
            tuple(List.of("ask:" + pluginAsk.id()), "answer:" + pluginTurn.id(), "가게"),
            tuple(List.of("ask:" + browserAsk.id()), "answer:" + browserTurn.id(), "가게"));
    }


    @Test
    @DisplayName("내 브라우저를 쓴 답의 선택 카드는 다음 글의 turn 이 같은 사이트에서 브라우저를 썼을 때만 빠지고, 다른 사이트로 넘어갔거나 사이트가 적히지 않았으면 든다")
    void continuedBrowserNeedsSameSite() {
        Conversation same = archive();
        AgentExecution sameTurn = turn(same, "네이버 날씨 찾아 줘");
        browserSite(sameTurn, "weather.naver.com");
        assistant(same, sameTurn, STORE);
        browserSite(turn(same, "그 동네로 다시 찾아 줘"), "search.naver.com");
        Conversation other = archive();
        AgentExecution otherTurn = turn(other, "네이버 날씨 찾아 줘");
        browserSite(otherTurn, "weather.naver.com");
        ChatMessage otherAsk = assistant(other, otherTurn, STORE);
        browserSite(turn(other, "11번가에서 두유 찾아 줘"), "www.11st.co.kr");
        Conversation unknown = archive();
        AgentExecution unknownTurn = turn(unknown, "내 브라우저로 찾아 줘");
        browserSite(unknownTurn, null);
        ChatMessage unknownAsk = assistant(unknown, unknownTurn, STORE);
        browserSite(turn(unknown, "다른 것도 찾아 줘"), null);

        List<Stop> stops = collect();

        assertThat(stops).extracting(Stop::keys, Stop::work).containsExactly(
            tuple(List.of("ask:" + otherAsk.id()), "answer:" + otherTurn.id()),
            tuple(List.of("ask:" + unknownAsk.id()), "answer:" + unknownTurn.id()));
    }


    @Test
    @DisplayName("맡긴 일의 승인과 그 결과를 전한 답의 선택 카드는 한 항목이다")
    void groupsDeliveredAsk() {
        AgentExecution answer = turn(room, "메일 정리 맡겨 줘");
        AgentExecution delegated = fixture.delegation(answer, agent, answer.startedAt().plusSeconds(1), answer.startedAt().plusSeconds(60),
            ExecutionStatus.SUCCEEDED);
        UUID approval = fixture.action(delegated, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        AgentExecution turn = turn(room, null);
        ChatMessage ask = assistant(room, turn, STORE);
        ResultDelivery delivery = deliveries.save(ResultDelivery.opened(room.id(),
            List.of(new DeliveryItem("DELEGATION", String.valueOf(delegated.id()))), null, turn.startedAt()));
        jdbc.update("UPDATE result_delivery SET last_attempt_execution_id = ? WHERE id = ?", turn.id(), delivery.id());

        List<Stop> stops = collect();

        assertThat(stops).singleElement().satisfies(stop -> {
            assertThat(stop.keys()).containsExactly("action:" + approval, "ask:" + ask.id());
            assertThat(stop.work()).isEqualTo("answer:" + answer.id());
            assertThat(stop.name()).isEqualTo("메일 정리 맡겨 줘");
        });
    }


    @Test
    @DisplayName("다 했어요로 닫은 넘기기를 이어 간 turn 의 승인과 선택 카드는 넘기기 카드의 한 항목이다")
    void groupsContinuedAsk() {
        AgentExecution shopping = turn(room, "두유 주문해 줘");
        fixture.handoff(shopping, shopping.startedAt().plusSeconds(1), shopping.startedAt().plusSeconds(10), "DONE");
        AgentExecution continued = turn(room, "로그인했어");
        UUID approval = fixture.action(continued, "naver-shopping", "order", "WRITE", "PENDING", null, null);
        ChatMessage ask = assistant(room, continued, STORE);

        List<Stop> stops = collect();

        assertThat(stops).singleElement().satisfies(stop -> {
            assertThat(stop.keys()).containsExactly("action:" + approval, "ask:" + ask.id());
            assertThat(stop.work()).isEqualTo("answer:" + shopping.id());
        });
    }


    @Test
    @DisplayName("일 카드의 열린 질문은 질문 열쇠로 들고 자리 글은 첫 질문 이름표, 이름은 첫 하위 작업 이름이다")
    void collectsOpenQuestion() {
        AgentExecution answer = turn(room, "가계부 정리해 줘");
        AgentExecution run = workRun(answer, "카드 내역 정리", "PAUSED");
        transactions.executeWithoutResult(status -> askOpening.open(run.id(), AskContent.of(List.of(
            new AskContent.Question("카드", "어느 카드부터 볼까요?", "정리 순서를 정하려고요", false,
                List.of(new AskContent.Option("신용", null, null, true), new AskContent.Option("체크", null, null, false)), "더 자주 써요")))));
        Instant asked = run.startedAt().plusSeconds(5);
        jdbc.update("UPDATE agent_execution SET asked_at = ? WHERE id = ?", Timestamp.from(asked), run.id());

        List<Stop> stops = collect();

        assertThat(stops).singleElement().satisfies(stop -> {
            assertThat(stop.keys()).containsExactly("question:" + run.id());
            assertThat(stop.place()).isEqualTo("카드");
            assertThat(stop.name()).isEqualTo("카드 내역 정리");
            assertThat(stop.work()).isEqualTo("answer:" + answer.id());
            assertThat(stop.stoppedAt()).isEqualTo(asked);
        });
    }


    @Test
    @DisplayName("다시 볼 때 답하지 않은 채 하위 작업을 그만둔 질문은 카드 그만둠, 실패한 질문은 실패이고 답함으로 보지 않는다")
    void revisitsClosedQuestions() {
        AgentExecution answer = turn(room, "가계부 정리해 줘");
        AgentExecution stopped = workRun(answer, "카드 내역 정리", "STOPPED");
        AgentExecution failed = workRun(answer, "통장 내역 정리", "FAILED");
        for (AgentExecution run : List.of(stopped, failed)) {
            transactions.executeWithoutResult(status -> askOpening.open(run.id(), AskContent.of(List.of(
                new AskContent.Question("카드", "어느 카드부터 볼까요?", "정리 순서를 정하려고요", false,
                    List.of(new AskContent.Option("신용", null, null, true), new AskContent.Option("체크", null, null, false)), "더 자주 써요")))));
            jdbc.update("UPDATE agent_execution SET asked_at = ? WHERE id = ?", Timestamp.from(run.startedAt().plusSeconds(5)), run.id());
        }

        Map<String, Revisit> revisits = briefingStops.revisit(owner, List.of("question:" + stopped.id(), "question:" + failed.id()),
            NOW.minus(WINDOW), room.id());

        assertThat(revisits.get("question:" + stopped.id()).state()).isEqualTo(RevisitState.CARD_STOPPED);
        assertThat(revisits.get("question:" + failed.id()).state()).isEqualTo(RevisitState.FAILED);
    }


    @Test
    @DisplayName("승인한 줄, 다시 시도한 만료 승인, 실패한 일, 그만둔 카드, 아직 도는 일의 카드, 사람이 없는 실행, 점검 대화, 지운 대화, 짚은 열쇠, 8일 된 줄, 남의 줄은 빠진다")
    void skipsStops() {
        AgentExecution decided = turn(room, "승인한 일");
        fixture.action(decided, "gmail", "send_mail", "WRITE", "SUCCEEDED", decided.startedAt().plusSeconds(60), null);
        AgentExecution retried = turn(room, "다시 시도한 일");
        Instant expiredAt = retried.startedAt().plusSeconds(600);
        fixture.action(retried, "calendar", "create_event", "WRITE", "EXPIRED", expiredAt, null);
        fixture.action(retried, "calendar", "list_events", "READ", "SUCCEEDED", expiredAt.plusSeconds(120), null);
        AgentExecution failed = turn(room, "실패한 일");
        fixture.action(failed, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        fixture.failWith(failed, "HERMES_TIMEOUT");
        AgentExecution stoppedAnswer = turn(room, "그만둔 일");
        fixture.action(workRun(stoppedAnswer, "메일 보내기", "STOPPED"), "gmail", "send_mail", "WRITE", "PENDING", null, null);
        AgentExecution running = turn(room, "도는 일");
        fixture.action(running, "gmail", "search_mail", "READ", "SUCCEEDED", running.startedAt().plusSeconds(1), null);
        fixture.delegation(running, agent, running.startedAt().plusSeconds(2), null, ExecutionStatus.RUNNING);
        assistant(room, running, STORE);
        AgentExecution unattended = turn(room, "예약 작업");
        fixture.unattended(unattended);
        fixture.action(unattended, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        assistant(room, unattended, STORE);
        Conversation check = fixture.checkRun(owner, agent, NOW.minus(Duration.ofDays(2)));
        fixture.action(turn(check, null), "gmail", "send_mail", "WRITE", "PENDING", null, null);
        Conversation deleted = archive();
        fixture.action(turn(deleted, "지운 대화"), "gmail", "send_mail", "WRITE", "PENDING", null, null);
        fixture.delete(deleted, NOW.minusSeconds(60));
        UUID recorded = fixture.action(turn(room, "짚은 일"), "gmail", "send_mail", "WRITE", "PENDING", null, null);
        record("action:" + recorded);
        Instant old = NOW.minus(Duration.ofDays(8));
        fixture.action(fixture.root(owner, agent, room, old, old.plusSeconds(1), ExecutionStatus.SUCCEEDED), "gmail", "send_mail", "WRITE",
            "PENDING", null, null);
        CurrentUser stranger = fixture.user();
        Agent strangerAgent = fixture.agent(stranger, "남의 비서");
        Conversation strangerRoom = fixture.room(stranger, strangerAgent, NOW.minus(Duration.ofDays(3)));
        Instant at = NOW.minus(Duration.ofDays(1));
        fixture.action(fixture.root(stranger, strangerAgent, strangerRoom, at, at.plusSeconds(1), ExecutionStatus.SUCCEEDED), "gmail",
            "send_mail", "WRITE", "PENDING", null, null);

        assertThat(collect()).isEmpty();
    }


    @Test
    @DisplayName("멈춘 뒤 같은 일에서 같은 플러그인의 승인한 쓰기가 성공했으면 끝난 일로 빼고, 다른 플러그인의 성공이나 멈추기 전 성공은 빼지 않는다")
    void skipsStopsFinishedLater() {
        AgentExecution finished = turn(room, "두유 주문해 줘");
        UUID finishedLogin = fixture.handoff(finished, finished.startedAt().plusSeconds(1), null, null);
        fixture.action(finished, "naver-shopping", "order", "WRITE", "SUCCEEDED", finished.startedAt().plusSeconds(600), null);
        AgentExecution other = turn(room, "우유 주문해 줘");
        UUID otherLogin = fixture.handoff(other, other.startedAt().plusSeconds(1), null, null);
        fixture.action(other, "gmail", "send_mail", "WRITE", "SUCCEEDED", other.startedAt().plusSeconds(600), null);
        AgentExecution before = turn(room, "빵 주문해 줘");
        fixture.action(before, "naver-shopping", "order", "WRITE", "SUCCEEDED", before.startedAt().plusSeconds(60), null);
        UUID beforeLogin = fixture.handoff(before, before.startedAt().plusSeconds(120), null, null);

        assertThat(collect()).extracting(Stop::keys)
            .containsExactly(List.of("action:" + otherLogin), List.of("action:" + beforeLogin));
        assertThat(briefingStops.revisit(owner, List.of("action:" + finishedLogin), NOW.minus(WINDOW), room.id()))
            .extractingByKey("action:" + finishedLogin)
            .satisfies(revisit -> assertThat(revisit.state()).isEqualTo(RevisitState.LATER_SUCCEEDED));
    }


    @Test
    @DisplayName("멈춘 일이 51건이면 이른 50건에 r1 부터 r50 까지 번호를 붙인다")
    void limitsToFifty() {
        Conversation archive = archive();
        List<AgentExecution> turns = new ArrayList<>();
        for (int index = 0; index < 51; index++) {
            AgentExecution turn = turn(archive, "일 " + index);
            fixture.action(turn, "gmail", "send_mail", "WRITE", "PENDING", null, null);
            turns.add(turn);
        }

        List<Stop> stops = collect();

        assertThat(stops).hasSize(50);
        assertThat(stops.getFirst().id()).isEqualTo("r1");
        assertThat(stops.getLast().id()).isEqualTo("r50");
        assertThat(stops.getLast().work()).isEqualTo("answer:" + turns.get(49).id());
    }


    @Test
    @DisplayName("브리핑 웹 서비스의 이어 하기 읽기 turn 이 띄운 로그인 카드는 멈춘 일로 모으지 않고, 보통 turn 의 로그인 카드는 그대로 모은다")
    void skipsLoginCardsOfBriefingWebReadTurns() {
        AgentExecution read = turn(room, "example.com 로그인하고 다시 읽어 줘");
        fixture.handoff(read, read.startedAt().plusSeconds(1), null, null);
        assertThat(collect()).as("읽기 turn 으로 적기 전에는 멈춘 일이다").hasSize(1);

        ProactiveCheck check = transactions.execute(status -> checks.save(
            ProactiveCheck.started(owner.id(), agent.id(), room.id(), CheckTrigger.BRIEFING, false, NOW.minus(Duration.ofDays(4)))));
        ResumeItems items = ResumeItems.of(List.of(ResumeItems.Item.ofWeb("r1", "w1", NOW.minus(Duration.ofDays(4))).withRun(read.id())));
        transactions.executeWithoutResult(status -> checks.recordResumeItems(check.id(), items));
        AgentExecution shopping = turn(room, "두유 주문해 줘");
        fixture.handoff(shopping, shopping.startedAt().plusSeconds(1), null, null);

        List<Stop> stops = collect();

        assertThat(stops).as("다음 브리핑이 로그인 줄로 다시 알린다").singleElement()
            .satisfies(stop -> assertThat(stop.work()).isEqualTo("answer:" + shopping.id()));
    }


    private List<Stop> collect() {
        return briefingStops.collect(owner, NOW, WINDOW);
    }


    /** 그 실행이 띄웠고 20초 뒤 시간이 지나 닫힌 로그인 카드다. */
    private UUID expired(AgentExecution run) {
        return fixture.expiredLogin(run, run.startedAt().plusSeconds(1), run.startedAt().plusSeconds(21));
    }


    /** 그 카드를 비서가 「내 브라우저」 에서 낸 그 사이트의 로그인 카드로 바꾼다. 사이트와 상관없이 플러그인 번호가 같다. */
    private UUID browserLogin(UUID card, String site) {
        jdbc.update("UPDATE connector_action SET connector_id = 'fos-assistant', login_site = ? WHERE public_id = ?", site,
            FinishedWorkFixture.bytes(card));
        return card;
    }


    private Conversation archive() {
        return fixture.archive(owner, agent, NOW.minus(Duration.ofDays(6)));
    }


    /** 내 질문으로 돈 루트 turn 이다. 질문이 null 이면 질문 메시지가 없다. 3일 전부터 차례로 시작한다. */
    private AgentExecution turn(Conversation conversation, String question) {
        Instant at = at();
        AgentExecution run = fixture.root(owner, agent, conversation, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        if (question != null) {
            ChatMessage message = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), question, at));
            jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", message.id(), run.id());
        }
        return executions.findById(run.id()).orElseThrow();
    }


    /** 그 답이 맡긴 일의 하위 작업 한 줄과 그 실행이다. */
    private AgentExecution workRun(AgentExecution answer, String name, String status) {
        DelegatedSubtask line = subtasks.save(DelegatedSubtask.waiting(null, 0, "stops-" + UUID.randomUUID(), owner.id(),
            answer.conversationId(), answer.id(), null, agent.id(), name, name + " 해 줘", List.of(), "fos-" + UUID.randomUUID(),
            null, answer.startedAt()));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = ? WHERE id = ?", status, line.id());
        AgentExecution run = fixture.delegation(answer, agent, answer.startedAt().plusSeconds(1), answer.startedAt().plusSeconds(30),
            ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", line.id(), run.id());
        return executions.findById(run.id()).orElseThrow();
    }


    private ChatMessage assistant(Conversation conversation, AgentExecution execution, String content) {
        return messages.save(ChatMessage.fromAssistant(conversation.id(), content, execution.id(), execution.startedAt().plusSeconds(4)));
    }


    private void user(Conversation conversation, String content) {
        messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), content, at()));
    }


    private void tool(AgentExecution execution, String toolName) {
        events.save(ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(1)
            .eventType(ExecutionEventType.TOOL_STARTED)
            .toolName(toolName)
            .occurredAt(execution.startedAt().plusSeconds(1))
            .build());
    }


    /** 그 실행이 「내 브라우저」 로 화면을 읽은 시작과 끝 사건이다. 끝 줄의 {@code detail} 은 서버가 적은 사이트이고, null 이면 사이트가 적히지 않은 옛 사건이다. */
    private void browserSite(AgentExecution execution, String site) {
        tool(execution, "mcp__fos-ctx__browser_page_read");
        events.save(ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(2)
            .eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName("mcp__fos-ctx__browser_page_read")
            .detail(site)
            .occurredAt(execution.startedAt().plusSeconds(2))
            .build());
    }


    private void record(String key) {
        ProactiveCheck check = transactions.execute(status -> checks.save(
            ProactiveCheck.started(owner.id(), agent.id(), room.id(), CheckTrigger.BRIEFING, false, NOW.minus(Duration.ofDays(1)))));
        ResumeItems items = ResumeItems.of(List.of(new ResumeItems.Item("r1", List.of(key), key, room.id(), "answer:1",
            NOW.minus(Duration.ofDays(2)), null, List.of())));
        transactions.executeWithoutResult(status -> checks.recordResumeItems(check.id(), items));
    }


    private Instant at() {
        second += 60;
        return NOW.minus(Duration.ofDays(3)).plusSeconds(second);
    }
}
