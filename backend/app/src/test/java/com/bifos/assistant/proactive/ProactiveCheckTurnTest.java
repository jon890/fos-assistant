package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.bifos.assistant.followup.domain.ProposalText;
import com.bifos.assistant.followup.application.dto.SuggestedItem;
import com.bifos.assistant.followup.application.dto.SuggestionOutcome;
import com.bifos.assistant.context.application.TurnDate;
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient;
import com.bifos.assistant.hermes.application.port.HermesSkillClient.HermesSkill;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.purge.application.service.CheckRunSpots;
import com.bifos.assistant.chat.purge.application.service.ConversationPurger;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.proactive.check.application.CheckReports;
import com.bifos.assistant.proactive.check.domain.CheckNews;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ReportedFinding;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 먼저 살펴보기 turn 하나가 점검 대화에 무엇을 남기고 Hermes 에 무엇을 보내는지 본다.
 *
 * <p>turn 은 가상 스레드에서 돈다. 검사마다 그 대화의 잠금이 풀릴 때까지 기다린 뒤 단언한다. Hermes 의 실행, 스트림, toolset, 스킬
 * 목록은 대역이고 모든 데이터는 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
@OverrideProperties({"assistant.proactive-check.session-max-checks=2"})
class ProactiveCheckTurnTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String TOPIC_KEY = "study:kafka-exactly-once";
    private static final String SOURCE_URL = "https://docs.example.test/kafka/exactly-once";
    private static final String PROBLEM_KEY = "study:exactly-once-gap";
    private static final String PROBLEM_TEXT = "정확히 한 번 처리를 설명할 근거가 부족하다";

    @Autowired
    ProactiveCheckService service;

    @Autowired
    ProactiveCheckGuard guard;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ConversationEventHub hub;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    /** 답 메시지 저장이 실패하는 검사만 바꾼다. 그 밖의 검사에서는 실제 동작 그대로다. */
    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    CheckReports reports;

    @Autowired
    ChatService chat;

    @Autowired
    CheckRunSpots spots;

    @Autowired
    ConversationPurger purger;

    @Autowired
    TextCipher cipher;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    RoomConversations rooms;

    @Autowired
    FollowUpService followUps;

    @Autowired
    FollowUpRepository followUpRows;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    TransactionTemplate transactions;

    /** 실제 Hermes 를 부르지 않도록 켜진 toolset 을 대역으로 둔다. */
    @Autowired
    HermesToolsetClient toolsets;

    /** 켜진 스킬 목록을 대역으로 둔다. */
    @Autowired
    HermesSkillClient skillClient;

    /** 실제 스트림 주소로 연결하지 않게 대역으로 둔다. 사건을 흘리는 검사만 답을 정한다. */
    @Autowired
    HermesRunEventStream eventStream;

    private CurrentUser owner;
    private Agent agent;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "fos-assistant"));
        when(skillClient.list(anyString())).thenReturn(List.of(new HermesSkill("proactive-check", "살펴보기", true)));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        // 다른 검사의 사용자와 섞이지 않게 새 그룹에 둔다
        long group = 1_000L + Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L);
        AppUser user = users.save(AppUser.of("check-" + suffix + "@example.com", "점검", group, UserRole.MEMBER));
        owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        String code = "check-" + suffix;
        agent = agents.save(Agent.of(
            code,
            "커리어",
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            owner.id()));
    }


    @AfterEach
    void tearDown() {
        List<Conversation> owned = conversations.findAll().stream()
            .filter(conversation -> conversation.userId().equals(owner.id()))
            .toList();
        owned.forEach(conversation -> awaitIdle(conversation.id()));
        List<Long> conversationIds = owned.stream().map(Conversation::id).toList();
        checks.deleteAll(checks.findAll().stream()
            .filter(check -> check.userId().equals(owner.id()))
            .toList());
        List<AgentExecution> ownExecutions = executions.findAll().stream()
            .filter(execution -> execution.userId().equals(owner.id()))
            .toList();
        executionEvents.deleteAll(executionEvents.findAll().stream()
            .filter(event -> ownExecutions.stream()
                .anyMatch(execution -> execution.id().equals(event.executionId())))
            .toList());
        followUpRows.deleteAll(followUpRows.findAll().stream()
            .filter(row -> row.userId().equals(owner.id()))
            .toList());
        executions.deleteAll(ownExecutions);
        transactions.executeWithoutResult(status -> {
            conversationIds.forEach(id -> messages.deleteAll(messages.findByConversationIdOrderByIdAsc(id)));
            conversations.deleteAllById(conversationIds);
        });
        agents.deleteById(agent.id());
        users.deleteById(owner.id());
    }


    @Test
    @DisplayName("결과 블록이 든 답이면 시작 알림 줄과 그려진 답이 남고 보고에 알린 발견이 담기며 발견 줄은 생기지 않는다")
    void leavesStartNoticeAndRenderedAnswerForFindings() {
        stub().willAnswer(command -> answer(findingsBlock(TOPIC_KEY, SOURCE_URL, null)));

        Conversation conversation = runCheck();

        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(history).extracting(ChatMessage::role).containsExactly(MessageRole.SYSTEM, MessageRole.ASSISTANT);
        assertThat(history.getFirst().content()).isEqualTo("먼저 살펴보기를 시작했어요");
        ChatMessage answer = history.getLast();
        assertThat(answer.executionId()).as("실행 번호가 붙은 답").isNotNull();
        assertThat(answer.content())
            .as("그려진 답")
            .contains("**새로 알릴 것**")
            .contains("Kafka 정확히 한 번 처리")
            .doesNotContain("fos-check-result")
            .doesNotContain("\"outcome\"")
            .doesNotContain("블록 밖의 글");

        ProactiveCheck check = onlyCheck();
        assertThat(check.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(check.outcome()).isEqualTo(CheckOutcome.FINDINGS);
        assertThat(check.rootExecutionId()).isEqualTo(answer.executionId());
        assertThat(check.finishedAt()).isNotNull();
        assertThat(reports.of(check).orElseThrow().announced())
            .as("다음 살펴보기의 입력에 실을 것")
            .containsExactly(new ReportedFinding(TOPIC_KEY, SOURCE_URL, "Kafka 정확히 한 번 처리", List.of("트랜잭션 프로듀서를 쓴다"), false));
    }


    @Test
    @DisplayName("남긴 답은 기본 대화에 결과 메시지로 한 번 남고, 알림 줄로 끝난 무소식은 남기지 않는다")
    void transfersAnswerToRoomOnce() {
        primaries.make(owner, agent);
        stub().willAnswer(command -> answer(findingsBlock(TOPIC_KEY, SOURCE_URL, null)));

        runCheck();

        Conversation room = rooms.find(owner.id()).orElseThrow();
        Long rootId = onlyCheck().rootExecutionId();
        assertThat(messages.findByConversationIdOrderByIdAsc(room.id())).singleElement().satisfies(line -> {
            assertThat(line.role()).isEqualTo(MessageRole.SYSTEM);
            assertThat(line.content()).as("답 전문이 아니라 결과 블록으로 만든 결과 메시지").startsWith("[결과 메시지] {");
            RoomResult result = RoomResults.read(line.content()).orElseThrow();
            assertThat(result.kind()).isEqualTo(RoomResult.CHECK);
            assertThat(result.agent().code()).isEqualTo(agent.code());
            assertThat(result.agent().name()).isEqualTo("커리어");
            assertThat(result.rootExecutionId()).isEqualTo(rootId);
            assertThat(result.lines()).extracting(RoomResult.Line::type, RoomResult.Line::text)
                .containsExactly(tuple("FINDING", "Kafka 정확히 한 번 처리"));
            assertThat(result.lines().getFirst().link().url()).isEqualTo(SOURCE_URL);
            assertThat(result.detail()).contains("**새로 알릴 것**").doesNotContain("fos-check-result");
        });

        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\",\"findings\":[]}")));
        runCheck();

        assertThat(messages.findByConversationIdOrderByIdAsc(room.id())).as("무소식은 옮기지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("NOTHING_NEW 면 새로 알릴 것이 없다는 알림 줄만 남는다")
    void leavesOnlyNoticeForNothingNew() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\",\"findings\":[]}")));

        Conversation conversation = runCheck();

        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .extracting(ChatMessage::role, ChatMessage::content)
            .containsExactly(
                tuple(MessageRole.SYSTEM, "먼저 살펴보기를 시작했어요"), tuple(MessageRole.SYSTEM, "살펴봤지만 새로 알릴 것이 없어요"));
        ProactiveCheck check = onlyCheck();
        assertThat(check.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(check.outcome()).isEqualTo(CheckOutcome.NOTHING_NEW);
    }


    @Test
    @DisplayName("NOTHING_NEW 에 읽지 못한 출처가 있으면 그 절을 그린 답이 남는다")
    void rendersSourceFailuresForNothingNew() {
        stub().willAnswer(command -> answer(block("""
                {"version":1,"outcome":"NOTHING_NEW","findings":[],
                 "sourceFailures":[{"text":"시험 출처를 읽지 못했어요 [링크](https://example.com)"}]}
                """)));

        Conversation conversation = runCheck();

        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(history).extracting(ChatMessage::role).containsExactly(MessageRole.SYSTEM, MessageRole.ASSISTANT);
        assertThat(history.getLast().content())
            .contains("새로 알릴 것은 없어요", "**확인하지 못한 출처**")
            .contains("시험 출처를 읽지 못했어요 \\[링크\\]\\(https\\://example\\.com\\)");
        assertThat(onlyCheck().outcome()).isEqualTo(CheckOutcome.NOTHING_NEW);
    }


    @Test
    @DisplayName("NOTHING_NEW 에 질문이 있으면 질문을 그린 답이 남는다")
    void rendersQuestionsForNothingNew() {
        stub().willAnswer(command -> answer(block("""
                {"version":1,"outcome":"NOTHING_NEW","questions":["이번 달도 같은 분야를 볼까요"]}
                """)));

        Conversation conversation = runCheck();

        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(history).extracting(ChatMessage::role).containsExactly(MessageRole.SYSTEM, MessageRole.ASSISTANT);
        assertThat(history.getLast().content())
            .contains("**물어보고 싶은 것**", "이번 달도 같은 분야를 볼까요")
            .doesNotContain("새로 알릴 것은 없어요");
        assertThat(onlyCheck().outcome()).isEqualTo(CheckOutcome.NOTHING_NEW);
    }


    @Test
    @DisplayName("NOTHING_NEW 의 요약과 할 일 후보는 질문이 있어도 그리지 않는다")
    void hidesUncheckedSummaryAndCandidatesForNothingNew() {
        stub().willAnswer(command -> answer(block("""
                {"version":1,"outcome":"NOTHING_NEW","questions":["이번 달도 같은 분야를 볼까요"],
                 "summary":"검사하지 않은 요약","followUpCandidates":["검사하지 않은 후보"]}
                """)));

        Conversation conversation = runCheck();

        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(history).extracting(ChatMessage::role).containsExactly(MessageRole.SYSTEM, MessageRole.ASSISTANT);
        assertThat(history.getLast().content())
            .contains("**물어보고 싶은 것**", "이번 달도 같은 분야를 볼까요")
            .doesNotContain("검사하지 않은 요약", "검사하지 않은 후보");
    }


    @Test
    @DisplayName("결과 블록이 없으면 다시 누르라는 알림 줄과 INVALID_RESULT 와 그 까닭이 남는다")
    void leavesInvalidResultWhenBlockIsMissing() {
        stub().willAnswer(command -> answer("블록 없이 끝난 답"));

        Conversation conversation = runCheck();

        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(history).extracting(ChatMessage::role).containsExactly(MessageRole.SYSTEM, MessageRole.SYSTEM);
        assertThat(history.getLast().content()).isNotBlank();
        ProactiveCheck check = onlyCheck();
        assertThat(check.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(check.outcome()).isEqualTo(CheckOutcome.INVALID_RESULT);
        assertThat(check.invalidReason()).isEqualTo(CheckInvalidReason.NO_BLOCK);
    }


    @Test
    @DisplayName("답이 비었으면 답을 받지 못했다는 알림 줄과 EMPTY_ANSWER 가 남는다")
    void leavesEmptyAnswerWhenAnswerIsBlank() {
        stub().willAnswer(command -> answer(""));

        Conversation conversation = runCheck();

        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(history.getLast().content()).isEqualTo("살펴봤지만 답을 받지 못했어요. 다시 눌러 주세요");
        ProactiveCheck check = onlyCheck();
        assertThat(check.outcome()).isEqualTo(CheckOutcome.INVALID_RESULT);
        assertThat(check.invalidReason()).isEqualTo(CheckInvalidReason.EMPTY_ANSWER);
    }


    @Test
    @DisplayName("결과 블록을 읽으면 읽지 못한 까닭을 비워 둔다")
    void leavesInvalidReasonEmptyWhenBlockIsRead() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        Conversation conversation = runCheck();

        ProactiveCheck check = onlyCheck();
        assertThat(check.outcome()).isEqualTo(CheckOutcome.NOTHING_NEW);
        assertThat(check.invalidReason()).isNull();
    }


    @Test
    @DisplayName("Hermes 에 보낸 명령이 Control Plane 지시와 공통 지침, 감싼 최근 발견을 싣고 분야 지침 스킬을 읽게 하지 않는다 (REQ13)")
    void sendsInstructionsAndInputWithWrappedRecentFindings() {
        stub().willAnswer(command -> answer(findingsBlock(TOPIC_KEY, SOURCE_URL, null)));
        runCheck();
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        runCheck();

        HermesRunCommand second = stub().received().getLast();
        assertThat(second.instructions())
            .contains("승인 없는 쓰기는 맡은 일에 필요한 만큼")
            .contains("<fos-check-result>")
            .as("살펴보기도 공통 지시의 정리된 결과 절을 받고, 두 블록이 다른 것임을 함께 읽는다")
            .contains("# 정리된 결과", "JSON 결과 블록과는 다른 것이다")
            .contains("changeSinceLast")
            .contains("problemCandidates")
            .contains("relatedGoal")
            .as("제안 배열과 한 칸의 이름, 비서가 할 수 있는 일만 제안한다는 원칙")
            .contains("- suggestions: 배열, 5개까지")
            .contains("suggestions 의 한 칸:")
            .contains("- reason: ", "- source: ", "- offer: ", "- startText: ", ProposalText.PRINCIPLE)
            .as("스킬이 주던 공통 지침")
            .contains("facts")
            .doesNotContain("분야 지침");
        assertThat(second.input())
            .doesNotContain("skill_view(name=\"proactive-check\")")
            .contains("Control Plane 지시대로 살펴본다")
            .contains("<external-data>")
            .contains("</external-data>");
        String wrapped = second.input().substring(second.input().indexOf("<external-data>"));
        assertThat(wrapped).as("감싼 단락 안의 최근 발견").contains(TOPIC_KEY).contains(SOURCE_URL);
    }


    @Test
    @DisplayName("붙은 연결이 없는 에이전트의 살펴보기에도 직접 도구 호출과 위임 안내를 준다")
    void instructsDirectCallsWithoutDelegationWhenNoConnectorIsBound() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        runCheck();

        assertThat(stub().received().getLast().instructions())
            .contains("필요한 도구는 직접 부르는 것이 먼저다", "agent_delegate 로 맡긴다")
            .doesNotContain("agent_status")
            .doesNotContain("wait_seconds")
            .contains("승인 없는 쓰기는 맡은 일에 필요한 만큼");
    }


    @Test
    @DisplayName("아침 8시의 살펴보기 turn 은 지시가 한국 날짜로 끝나고, 최신 정보와 출처 절과 작업 보드 구역은 받지 않는다")
    void endsCheckTurnWithKoreanDateWithoutSearchInstructions() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        clock.set(Instant.parse("2026-11-17T23:00:00Z"));
        runCheck();

        assertThat(stub().received().getLast().instructions())
            .contains("GFM")
            .doesNotContain("# 최신 정보와 출처", "memory_remember", "# 지금 맡았거나 챙기는 일")
            .endsWith("\n\n오늘은 2026년 11월 18일 수요일이다(한국 시간). " + TurnDate.NO_SEARCH);
    }


    @Test
    @DisplayName("단추로 연 살펴보기는 안전 경계와 도구 사용 안내를 싣는다")
    void sendsWritesRuleInsteadOfReadOnlyRuleWhenWritesAllowed() {
        when(toolsets.readEnabled(anyString(), anyString()))
            .thenReturn(List.of("web", "skills", "terminal", "file", "fos-assistant"));
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        Conversation conversation = runCheck();

        String instructions = stub().received().getLast().instructions();
        assertThat(instructions)
            .contains("승인 없는 쓰기는 맡은 일에 필요한 만큼", "결제·송금 확정은 하지 않는다")
            .doesNotContain(UnattendedInstructions.SECTION)
            .contains("<fos-check-result>");
        assertThat(onlyCheck().writesAllowed()).as("옮겨 적은 값").isTrue();
        assertThat(executions.findById(onlyCheck().rootExecutionId()).orElseThrow().viewOnly()).as("뒤따르는 실행이 물려받을 값").isFalse();
    }


    @Test
    @DisplayName("매일 깨우기가 연 살펴보기는 보기만 하는 기준을 받고 쓰기를 하라는 문장을 받지 않는다")
    void tellsScheduledCheckToOnlyView() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        runCheck(CheckTrigger.SCHEDULED);

        assertThat(stub().received().getLast().instructions())
            .contains(UnattendedInstructions.SECTION)
            .doesNotContain("승인 없는 쓰기는 맡은 일에 필요한 만큼");
        assertThat(executions.findById(onlyCheck().rootExecutionId()).orElseThrow().viewOnly()).as("뒤따르는 실행이 물려받을 값").isTrue();
    }


    @Test
    @DisplayName("살펴보기 turn 은 Memory 제안 실행을 보내지 않고 자동 turn 수와 제목을 바꾸지 않는다")
    void doesNotProposeMemoryNorTouchAutoTurnsAndTitle() {
        stub().willAnswer(command -> answer(findingsBlock(TOPIC_KEY, SOURCE_URL, null)));

        Conversation conversation = runCheck();

        assertThat(stub().received()).as("Hermes 에 보낸 실행은 살펴보기 하나뿐이다").hasSize(1);
        Conversation stored = conversations.findById(conversation.id()).orElseThrow();
        assertThat(stored.autoTurnCount()).isZero();
        assertThat(stored.title()).isEqualTo("먼저 살펴보기 · 커리어");
    }


    @Test
    @DisplayName("두 번째 살펴보기는 앞의 발견과 변화 신호를 싣고 모델이 다시 고른 발견을 거르지 않고 그린다")
    void secondCheckCarriesPreviousFindingsAndShowsChosen() {
        primaries.make(owner, agent);
        stub().willAnswer(command -> answer(findingsBlock(TOPIC_KEY, SOURCE_URL, null)));
        runCheck();
        ProactiveCheck first = onlyCheck();
        Conversation room = rooms.find(owner.id()).orElseThrow();
        messages.save(ChatMessage.fromUser(room.id(), owner.id(), "공부 자료 고마워요", first.finishedAt().plusSeconds(1)));

        Conversation conversation = runCheck();

        String input = stub().received().getLast().input();
        assertThat(input)
            .contains("- 지난 살펴보기: " + ProactiveTestSupport.serviceTime(first.finishedAt()))
            .contains("- 그 뒤 사용자가 기본 대화에 보낸 메시지: 1개")
            .contains("- Memory 문맥이 지난 살펴보기와 같은지: 같음")
            .contains("- " + TOPIC_KEY + " · Kafka 정확히 한 번 처리 · " + SOURCE_URL + " · 알린 날 ")
            .contains("그 뒤 사용자 메시지 1개 · 알린 사실: (1) 트랜잭션 프로듀서를 쓴다");
        ChatMessage answer = messages.findByConversationIdOrderByIdAsc(conversation.id()).getLast();
        assertThat(answer.role()).isEqualTo(MessageRole.ASSISTANT);
        assertThat(answer.content()).contains("**새로 알릴 것**").contains("Kafka 정확히 한 번 처리");
        ProactiveCheck second = ownChecks().getLast();
        assertThat(reports.of(second).orElseThrow().announced()).as("다시 알린 발견도 알린 것으로 담는다")
            .extracting(ReportedFinding::topicKey).containsExactly(TOPIC_KEY);
    }


    @Test
    @DisplayName("사실이 여럿인 소식을 알리면 다음 살펴보기 입력에 그 사실이 모두 실리고, 상한을 넘겨 적은 소식에는 잘렸다고 적는다")
    void secondCheckCarriesEveryAnnouncedFact() {
        String oneFact = "\"트랜잭션 프로듀서를 쓴다\"";
        String block = findingsBlock(TOPIC_KEY, SOURCE_URL, null);
        stub().willAnswer(command -> answer(block.replace(oneFact, "\"마감 12월 31일\",\"만 19세 이상\",\"참가비 1만 원\"")));
        runCheck();
        stub().willAnswer(command -> answer(block.replace(oneFact, "\"1\",\"2\",\"3\",\"4\",\"5\",\"6\",\"일곱째 사실\"")));

        runCheck();

        assertThat(stub().received().getLast().input())
            .contains(" · 알린 사실: (1) 마감 12월 31일 (2) 만 19세 이상 (3) 참가비 1만 원\n")
            .doesNotContain("잘렸다");

        runCheck();

        assertThat(stub().received().getLast().input())
            .contains(" · 알린 사실: (1) 1 (2) 2 (3) 3 (4) 4 (5) 5 (6) 6 (상한을 넘어 일부가 잘렸다)\n")
            .doesNotContain("일곱째 사실");
    }


    @Test
    @DisplayName("보고는 사용자 key 로 봉인해 저장하고, 끝난 점검 자리를 서버가 지워 정리해도 남아 다음 살펴보기가 읽는다")
    void sealsReportAndKeepsItAfterSpotIsPurged() {
        stub().willAnswer(command -> answer(findingsBlock(TOPIC_KEY, SOURCE_URL, null)));
        Conversation spot = runCheck();
        spots.tryClose(spot.id());
        purger.purgeDue(Instant.now().plusSeconds(1));

        assertThat(conversations.findById(spot.id()).orElseThrow().purgedAt()).as("본문까지 정리한 자리").isNotNull();
        ProactiveCheck stored = onlyCheck();
        assertThat(stored.reportKeyId()).isNotNull();
        assertThat(stored.reportText()).doesNotContain("트랜잭션 프로듀서", SOURCE_URL, TOPIC_KEY);
        assertThat(cipher.open(stored.reportKeyId(), owner.id(),
            "proactive_check:" + stored.id() + ":report:user:" + owner.id(), stored.reportText()))
                .hasValueSatisfying(plain -> assertThat(plain).contains("트랜잭션 프로듀서를 쓴다"));

        runCheck();

        assertThat(stub().received().getLast().input()).contains("알린 사실: (1) 트랜잭션 프로듀서를 쓴다");
    }


    @Test
    @DisplayName("사용자가 점검 자리를 지우면 그 자리의 보고와 key 참조만 지우고, 먼저 읽어 둔 줄을 저장하거나 뒤늦게 보고를 적어도 되살아나지 않는다")
    void erasesReportWhenOwnerDeletesConversation() {
        CheckReport report = new CheckReport(List.of("소식"), List.of(), List.of(), List.of(), List.of());
        ProactiveCheck erased = finishedCheck();
        ProactiveCheck kept = finishedCheck();
        reports.record(erased, report);
        reports.record(kept, report);
        ProactiveCheck readBefore = checks.findById(erased.id()).orElseThrow();
        assertThat(reports.of(readBefore)).contains(report);

        chat.delete(owner, erased.conversationId());
        readBefore.openReport(Instant.now());
        checks.save(readBefore);
        reports.record(erased, report);

        ProactiveCheck after = checks.findById(erased.id()).orElseThrow();
        assertThat(after.hasReport()).isFalse();
        assertThat(after.reportKeyId()).isNull();
        assertThat(after.outcome()).as("상태는 남는다").isEqualTo(CheckOutcome.FINDINGS);
        assertThat(reports.of(checks.findById(kept.id()).orElseThrow())).as("다른 자리의 보고").contains(report);
    }


    /** 지우지 않은 새 점검 자리에서 끝난 살펴보기 줄이다. 보고는 아직 없다. */
    private ProactiveCheck finishedCheck() {
        Conversation spot = conversations.save(
            Conversation.startedForCheckRun(owner.id(), "먼저 살펴보기 · 커리어", agent.id(), Instant.now()));
        ProactiveCheck check = ProactiveCheck.started(owner.id(), agent.id(), spot.id(), CheckTrigger.MANUAL, false, Instant.now());
        check.succeed(CheckOutcome.FINDINGS, 0, 0, Instant.now());
        return checks.save(check);
    }


    @Test
    @DisplayName("다음 살펴보기 입력은 같은 에이전트 살펴보기의 거절한 제안과 반응을 싣고 만료한 제안과 살펴보기가 내지 않은 제안은 싣지 않는다")
    void carriesRecentSuggestionsWithStatusAndReaction() {
        primaries.make(owner, agent);
        stub().willAnswer(command -> answer(suggestionsBlock("거절할 제안", "그대로 둘 제안", "만료될 제안")));
        runCheck();
        assertThat(suggestion("거절할 제안").conversationId())
            .as("살펴보기 제안은 기본 대화에 둔다")
            .isEqualTo(rooms.find(owner.id()).orElseThrow().id());
        followUps.reject(owner, suggestion("거절할 제안").publicId());
        // 열린 제안 상한을 넘기지 않은 채 네 가지 이력 상태를 준비한다.
        Long executionId = suggestion("그대로 둘 제안").proposedByExecutionId();
        assertThat(followUps.proposeSuggestion(executionId, List.of(
            new SuggestedItem("s3", "옮길 제안", new ProposalText("까닭", "Gmail", "다시 알려 드려요", "다시 알려 줘")))))
                .containsExactly(SuggestionOutcome.CREATED);
        jdbc.update(
            "UPDATE follow_up SET expires_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minusSeconds(1)),
            suggestion("만료될 제안").id());
        // 사람 대화의 실행이 낸 제안과 같다. 살펴보기 실행이 낸 줄이 아니라 입력에 넣지 않는다
        Conversation elsewhere = conversations.save(Conversation.startedBy(owner.id(), "다른 대화", agent.id(), Instant.now()));
        AgentExecution chatRun = executions.save(AgentExecution.builder()
            .userId(owner.id())
            .conversationId(elsewhere.id())
            .agentId(agent.id())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());
        jdbc.update("UPDATE follow_up SET proposed_by_execution_id = ? WHERE id = ?", chatRun.id(), suggestion("옮길 제안").id());
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        runCheck();

        String input = stub().received().getLast().input();
        String section = input.substring(input.indexOf("최근 제안\n"), input.indexOf("최근 보고에서 알린 것"));
        assertThat(section)
            .contains("<external-data>\n- ")
            .contains("- 거절할 제안 · 거절함 · 반응 거절")
            .contains("- 그대로 둘 제안 · 제안됨 · 반응 없음")
            .doesNotContain("만료될 제안")
            .doesNotContain("옮길 제안");
    }


    @Test
    @DisplayName("입력의 최근 제안 절은 digest-max-items 줄까지 최근 것부터 싣는다")
    void capsRecentSuggestionsAtDigestMaxItems() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));
        Conversation conversation = runCheck();
        Long rootExecutionId = onlyCheck().rootExecutionId();
        // 살펴보기 turn 이 follow_up_propose 로 낸 줄과 같은 모양이다. 기본 상한 20 보다 하나 많다.
        for (int i = 1; i <= 21; i++) {
            String title = "도구로 낸 제안 " + i;
            followUpRows.save(FollowUp.proposed(
                owner.id(), conversation.id(), rootExecutionId, title, FollowUpService.titleKey(title), null, false, Instant.now()));
        }

        runCheck();

        String input = stub().received().getLast().input();
        String section = input.substring(input.indexOf("최근 제안\n"), input.indexOf("최근 보고에서 알린 것"));
        assertThat(section.lines().filter(line -> line.startsWith("- "))).hasSize(20);
        assertThat(section).contains("- 도구로 낸 제안 21 · 제안됨 · 반응 없음").doesNotContain("- 도구로 낸 제안 1 ·");
    }


    @Test
    @DisplayName("입력의 최근 보고 절은 알린 발견과 받아들인 문제 키를 digest-max-items 와 상관없이 모두 싣는다")
    void carriesAllRecentReported() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));
        runCheck();
        Conversation spot = conversations.save(
            Conversation.startedForCheckRun(owner.id(), "먼저 살펴보기 · 커리어", agent.id(), Instant.now()));
        List<ReportedFinding> announced = new ArrayList<>();
        List<String> problemKeys = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            announced.add(new ReportedFinding("study:topic-" + i, "https://example.test/" + i, "알린 소식 " + i, List.of(), false));
            problemKeys.add("study:problem-" + i);
        }
        ProactiveCheck reported = ProactiveCheck.started(
            owner.id(), agent.id(), spot.id(), CheckTrigger.MANUAL, false, Instant.now().minusSeconds(60));
        reported.succeed(CheckOutcome.FINDINGS, 0, 0, Instant.now().minusSeconds(30));
        checks.save(reported);
        reports.record(reported, new CheckReport(List.of(), List.of(), List.of(), List.of(), List.of(), announced, problemKeys, CheckNews.EMPTY));

        runCheck();

        String input = stub().received().getLast().input();
        String section = input.substring(input.indexOf("최근 보고에서 알린 것"), input.indexOf("열린 할 일\n"));
        assertThat(section.lines().filter(line -> line.startsWith("- "))).hasSize(30);
        assertThat(section).contains("- study:topic-15 · ").contains("- 받아들인 문제 키 · study:problem-15 · ");
    }


    @Test
    @DisplayName("다음 살펴보기는 같은 에이전트가 알린 발견만 최근 보고로 받고 다른 에이전트와 아침 브리핑의 보고는 받지 않는다")
    void carriesOnlyReportsOfSameAgent() {
        stub().willAnswer(command -> answer(findingsBlock(TOPIC_KEY, SOURCE_URL, null)));
        runCheck();
        Agent other = agents.save(Agent.of(
            agent.code() + "-other",
            "공부",
            agent.code() + "-other",
            "http://agent-runtime.test/p/" + agent.code() + "-other",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            owner.id()));
        Conversation otherSpot = conversations.save(
            Conversation.startedForCheckRun(owner.id(), "먼저 살펴보기 · 공부", other.id(), Instant.now()));
        Conversation room = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), Instant.now()));
        reportedBy(other.id(), otherSpot.id(), CheckTrigger.MANUAL, "study:other-agent");
        reportedBy(agent.id(), room.id(), CheckTrigger.BRIEFING, "study:briefing");
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        runCheck();

        String section = stub().received().getLast().input();
        section = section.substring(section.indexOf("최근 보고에서 알린 것"));
        assertThat(section)
            .contains("- " + TOPIC_KEY + " · ")
            .doesNotContain("study:other-agent")
            .doesNotContain("study:briefing");
        checks.deleteAll(checks.findAll().stream().filter(check -> check.agentId().equals(other.id())).toList());
        agents.deleteById(other.id());
    }


    /** 그 에이전트와 계기로 끝나 그 주제를 알린 보고를 남긴 살펴보기 줄 하나를 넣는다. */
    private void reportedBy(Long agentId, Long conversationId, CheckTrigger trigger, String topicKey) {
        ProactiveCheck reported = ProactiveCheck.started(
            owner.id(), agentId, conversationId, trigger, false, Instant.now().minusSeconds(60));
        reported.succeed(CheckOutcome.FINDINGS, 0, 0, Instant.now().minusSeconds(30));
        checks.save(reported);
        reports.record(reported, new CheckReport(List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(new ReportedFinding(topicKey, "https://example.test/" + topicKey, "다른 보고", List.of(), false)), List.of(), CheckNews.EMPTY));
    }


    @Test
    @DisplayName("버전 3의 문제 후보는 목표가 비어도 모델이 고른 대로 문제 키를 보고에 담고 답에 그리지 않으며 문제 후보 줄은 생기지 않는다")
    void keepsAcceptedProblemKeysInReportWithoutRenderingThem() {
        stub().willAnswer(command -> answer(problemBlock(PROBLEM_KEY, null, true)));

        Conversation conversation = runCheck();

        ChatMessage answer = messages.findByConversationIdOrderByIdAsc(conversation.id()).getLast();
        assertThat(answer.content())
            .contains("**새로 알릴 것**")
            .doesNotContain(PROBLEM_TEXT)
            .doesNotContain(PROBLEM_KEY)
            .doesNotContain("목표 없는 관찰");
        ProactiveCheck check = onlyCheck();
        assertThat(reports.of(check).orElseThrow().acceptedProblemKeys()).as("서버는 목표가 빈 후보도 버리지 않는다").containsExactly(PROBLEM_KEY, "study:observation");
    }


    @Test
    @DisplayName("다음 살펴보기는 보고의 받아들인 문제 키를 감싸 싣고, 모델이 같은 문제 키를 다시 고르면 버리지 않는다")
    void secondCheckCarriesAcceptedProblemsAndKeepsChosen() {
        stub().willAnswer(command -> answer(problemBlock(PROBLEM_KEY, null, false)));
        Conversation conversation = runCheck();

        runCheck();

        String input = stub().received().getLast().input();
        String wrapped = input.substring(input.indexOf("최근 보고에서 알린 것"));
        assertThat(wrapped).contains("<external-data>").contains("- 받아들인 문제 키 · " + PROBLEM_KEY + " · 알린 날 ");
        ProactiveCheck second = ownChecks().getLast();
        assertThat(reports.of(second).orElseThrow().acceptedProblemKeys()).as("다시 고른 문제 키").containsExactly(PROBLEM_KEY);
    }


    @Test
    @DisplayName("예약 살펴보기에서 모델이 새로 알릴 것을 고르지 않으면 답과 보고 없이 끝나고 다음 예약 살펴보기는 읽지 않은 보고로 건너뛰지 않는다")
    void scheduledWithNothingChosenEndsQuietlyAndDoesNotBlockNextWake() {
        stub().willAnswer(command -> answer(problemBlock(PROBLEM_KEY, null, false)));
        runCheck();
        ProactiveCheck first = onlyCheck();
        first.openReport(Instant.now());
        checks.save(first);
        stub().willAnswer(command -> answer(block("{\"version\":3,\"outcome\":\"NOTHING_NEW\"}")));

        Conversation secondSpot = runCheck(CheckTrigger.SCHEDULED);

        ProactiveCheck second = ownChecks().getLast();
        assertThat(second.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(second.hasReport()).isFalse();
        assertThat(messages.findByConversationIdOrderByIdAsc(secondSpot.id()))
            .extracting(ChatMessage::role)
            .as("답을 남기지 않는다")
            .doesNotContain(MessageRole.ASSISTANT);

        runCheck(CheckTrigger.SCHEDULED);

        ProactiveCheck third = ownChecks().getLast();
        assertThat(third.id()).isNotEqualTo(second.id());
        assertThat(third.skippedReason()).as("읽지 않은 보고가 없어 건너뛰지 않는다").isNull();
        assertThat(third.rootExecutionId()).isNotNull();
    }


    @Test
    @DisplayName("버전 1과 2의 블록은 문제 후보 0개다")
    void savesNoProblemsForOlderVersions() {
        stub().willAnswer(command -> answer(findingsBlock(TOPIC_KEY, SOURCE_URL, null)));

        Conversation conversation = runCheck();

        assertThat(reports.of(onlyCheck()).orElseThrow().acceptedProblemKeys()).isEmpty();
    }


    @Test
    @DisplayName("처음 살펴보기는 변화 신호를 처음과 모름으로 싣고 최근 발견이 없다고 적는다")
    void firstCheckSaysFirstAndNoRecentFindings() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        runCheck();

        assertThat(stub().received().getFirst().input())
            .contains("- 지난 살펴보기: 처음")
            .contains("- Memory 문맥이 지난 살펴보기와 같은지: 모름")
            .contains("최근 제안이 없다.")
            .contains("최근 보고에서 알린 것이 없다.")
            .doesNotContain("<external-data>");
    }


    @Test
    @DisplayName("답 조각은 대화 사건으로 흘리지 않고 도구 사건은 흘리며 도구 호출 수를 적는다")
    void streamsToolEventsButNotDeltas() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));
        List<ChatEvent> published = new CopyOnWriteArrayList<>();
        List<Runnable> unsubscribe = new CopyOnWriteArrayList<>();
        // 점검 자리는 시작할 때 만들어지므로 Hermes 스트림이 열리는 때 그 자리를 구독한다
        doAnswer(invocation -> {
            unsubscribe.add(hub.subscribe(ownChecks().getLast().conversationId(), published::add));
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            onEvent.accept(new HermesRunEvent("message.delta", "<fos-check-result>{\"version\"", null, null, null, null));
            onEvent.accept(new HermesRunEvent("tool.started", null, "web_search", "kafka", null, null));
            onEvent.accept(new HermesRunEvent("tool.started", null, "web_extract", "docs", null, null));
            onEvent.accept(new HermesRunEvent("run.completed", null, null, null, null, null));
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
        Conversation existing;
        try {
            existing = runCheck();
        } finally {
            unsubscribe.forEach(Runnable::run);
        }

        assertThat(published).extracting(ChatEvent::type).contains("tool", "done");
        assertThat(published).extracting(ChatEvent::type).doesNotContain("delta");
        assertThat(published)
            .filteredOn(event -> "tool".equals(event.type()))
            .extracting(ChatEvent::toolName)
            .containsExactly("web_search", "web_extract");
        assertThat(onlyCheck().toolCalls()).isEqualTo(2);
        assertThat(messages.findByConversationIdOrderByIdAsc(existing.id()))
            .extracting(ChatMessage::content)
            .noneMatch(content -> content.contains("fos-check-result"));
    }


    @Test
    @DisplayName("살펴보기마다 새 점검 자리에서 돌아 앞 살펴보기의 루트 session 을 이어 쓰지 않는다")
    void startsNewRootSessionForEveryCheck() {
        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));

        Conversation first = runCheck();
        Conversation second = runCheck();

        List<ProactiveCheck> ran = ownChecks();
        assertThat(ran).hasSize(2);
        assertThat(second.id()).as("두 번째 살펴보기의 자리").isNotEqualTo(first.id());
        assertThat(ran.get(0).hermesRootSessionId()).startsWith("fos-");
        assertThat(ran.get(1).hermesRootSessionId()).as("둘째 살펴보기의 루트 session").isNotEqualTo(ran.get(0).hermesRootSessionId());
        assertThat(stub().received().get(1).sessionId()).isEqualTo(ran.get(1).hermesRootSessionId());
    }


    @Test
    @DisplayName("실행이 실패하면 FAILED 와 실패 알림 줄이 남고 잠금이 풀려 다음 살펴보기를 시작할 수 있다")
    void failedRunLeavesFailureAndReleasesLock() {
        stub().willFail(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "runtime is down"));

        Conversation conversation = runCheck();

        ProactiveCheck failed = onlyCheck();
        assertThat(failed.status()).isEqualTo(CheckStatus.FAILED);
        assertThat(failed.errorCode()).isEqualTo("HERMES_UNAVAILABLE");
        assertThat(failed.finishedAt()).isNotNull();
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .extracting(ChatMessage::content)
            .containsExactly("먼저 살펴보기를 시작했어요", "살펴보기를 끝내지 못했어요. 잠시 뒤 다시 눌러 주세요");

        stub().willAnswer(command -> answer(block("{\"version\":1,\"outcome\":\"NOTHING_NEW\"}")));
        runCheck();

        assertThat(ownChecks())
            .extracting(ProactiveCheck::status)
            .containsExactly(CheckStatus.FAILED, CheckStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("답 메시지를 저장하지 못하면 보고와 발견을 남기지 않고 살펴보기는 실패로 남는다")
    void leavesNoFindingWhenAnswerMessageFailsToSave() {
        stub().willAnswer(command -> answer(findingsBlock(TOPIC_KEY, SOURCE_URL, null)));
        // 답 메시지 저장만 실패시킨다. 알림 줄 저장은 실제로 저장된다.
        doThrow(new DataAccessResourceFailureException("답 메시지를 저장할 수 없다"))
            .when(messages)
            .save(argThat((ChatMessage message) -> message != null && message.role() == MessageRole.ASSISTANT));

        Conversation conversation = runCheck();

        assertThat(onlyCheck().status()).isEqualTo(CheckStatus.FAILED);
        assertThat(onlyCheck().hasReport()).as("알리지 못한 발견을 다음 판정에서 알린 것으로 보지 않는다").isFalse();
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()))
            .extracting(ChatMessage::content)
            .containsExactly("먼저 살펴보기를 시작했어요", "살펴보기를 끝내지 못했어요. 잠시 뒤 다시 눌러 주세요");
    }


    /** 살펴보기를 시작하고 그 자리의 잠금이 풀릴 때까지 기다린 뒤 점검 자리를 돌려준다. */
    private Conversation runCheck() {
        return runCheck(CheckTrigger.MANUAL);
    }


    /** 그 계기로 살펴보기를 시작하고 그 자리의 잠금이 풀릴 때까지 기다린 뒤 점검 자리를 돌려준다. */
    private Conversation runCheck(CheckTrigger trigger) {
        service.start(owner, agent.code(), trigger);
        Long spotId = checks.findAll().stream()
            .filter(check -> check.userId().equals(owner.id()) && check.agentId().equals(agent.id()))
            .max(Comparator.comparing(ProactiveCheck::id))
            .orElseThrow()
            .conversationId();
        awaitIdle(spotId);
        return conversations.findById(spotId).orElseThrow();
    }


    private ProactiveCheck onlyCheck() {
        List<ProactiveCheck> found = ownChecks();
        assertThat(found).as("그 사용자와 에이전트의 살펴보기 줄").hasSize(1);
        return found.getFirst();
    }


    /** 그 사용자와 에이전트의 살펴보기 줄이다. 살펴보기마다 점검 자리가 달라 대화가 아니라 사용자와 에이전트로 읽는다. */
    private List<ProactiveCheck> ownChecks() {
        return checks.findAll().stream()
            .filter(check -> check.userId().equals(owner.id()) && check.agentId().equals(agent.id()))
            .sorted(Comparator.comparing(ProactiveCheck::id))
            .toList();
    }


    /**
     * 발견 하나와 문제 후보를 담은 버전 3 블록이다. 첫 후보는 그 발견을 근거로 한다.
     *
     * @param withObservation 목표 없는 관찰 후보를 하나 더 넣는다
     */
    private static String problemBlock(String problemKey, String changeSinceLast, boolean withObservation) {
        String change = changeSinceLast == null ? "" : ",\"changeSinceLast\":\"" + changeSinceLast + "\"";
        String observation = withObservation
            ? ",{\"problemKey\":\"study:observation\",\"problem\":\"목표 없는 관찰\","
                + "\"evidence\":[\"" + TOPIC_KEY
                + "\"],\"proposedAction\":{\"type\":\"ACTION\",\"text\":\"읽기\"},"
                + "\"confidence\":\"LOW\",\"expectedBenefit\":\"모른다\",\"sideEffect\":\"NONE\"}"
            : "";
        return block("{\"version\":3,\"outcome\":\"FINDINGS\",\"findings\":[{"
            + "\"area\":\"study\",\"topicKey\":\"" + TOPIC_KEY + "\",\"title\":\"Kafka 정확히 한 번 처리\","
            + "\"sourceUrl\":\"" + SOURCE_URL + "\",\"checkedAt\":\"" + Instant.now() + "\","
            + "\"whyItMatters\":\"지금 하는 일과 닿아 있어요\","
            + "\"facts\":[\"트랜잭션 프로듀서를 쓴다\"],\"next\":{\"type\":\"ACTION\",\"text\":\"문서를 읽는다\"}}],"
            + "\"problemCandidates\":[{\"problemKey\":\"" + problemKey + "\",\"problem\":\"" + PROBLEM_TEXT + "\","
            + "\"relatedGoal\":\"다음 분기 면접 준비\",\"evidence\":[\"" + TOPIC_KEY + "\"],"
            + "\"proposedAction\":{\"type\":\"ACTION\",\"text\":\"예제를 한 번 돌려 본다\"},"
            + "\"confidence\":\"MEDIUM\",\"expectedBenefit\":\"면접에서 설계 근거를 말한다\","
            + "\"sideEffect\":\"NONE\"" + change + "}" + observation + "]}");
    }


    /** 그 제목의 owner 제안 줄이다. */
    private FollowUp suggestion(String title) {
        return followUpRows.findAll().stream()
            .filter(row -> row.userId().equals(owner.id()) && row.title().equals(title))
            .findFirst()
            .orElseThrow();
    }


    /** 그 제목들의 제안을 담은 버전 3 NOTHING_NEW 블록이다. 제안은 블록의 순서대로 저장된다. */
    private static String suggestionsBlock(String... titles) {
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < titles.length; i++) {
            items.append(i == 0 ? "" : ",").append("{\"id\":\"s").append(i).append("\",\"title\":\"").append(titles[i])
                .append("\",\"reason\":\"까닭\",\"source\":\"Gmail\",\"offer\":\"다시 알려 드려요\",\"startText\":\"다시 알려 줘\"}");
        }
        return block("{\"version\":3,\"outcome\":\"NOTHING_NEW\",\"suggestions\":[" + items + "]}");
    }


    /** 확인 시각을 지금으로 둔 발견 하나짜리 결과 블록이다. */
    private static String findingsBlock(String topicKey, String sourceUrl, String changeSinceLast) {
        String change = changeSinceLast == null ? "" : ",\"changeSinceLast\":\"" + changeSinceLast + "\"";
        return block("{\"version\":1,\"outcome\":\"FINDINGS\",\"summary\":\"공부할 자료를 찾았어요\",\"findings\":[{"
            + "\"area\":\"study\",\"topicKey\":\"" + topicKey + "\",\"title\":\"Kafka 정확히 한 번 처리\","
            + "\"sourceUrl\":\"" + sourceUrl + "\",\"checkedAt\":\"" + Instant.now() + "\","
            + "\"whyItMatters\":\"지금 하는 일과 닿아 있어요\","
            + "\"facts\":[\"트랜잭션 프로듀서를 쓴다\"],\"next\":{\"type\":\"ACTION\",\"text\":\"문서를 읽는다\"}"
            + change + "}]}");
    }


    private static String block(String json) {
        return "블록 밖의 글\n<fos-check-result>\n" + json + "\n</fos-check-result>";
    }


    /** session 을 비워 돌려준다. 대화의 session 이 그대로 남아 다음 turn 이 같은 session 으로 이어진다. */
    private static HermesRunResult answer(String output) {
        return HermesRunResult.of(
            "run-" + UUID.randomUUID(), null, "completed", output, "model", "provider", TokenUsage.empty());
    }


    /** Hermes 가 스트림으로 이 사건들을 차례로 보낸 것처럼 만든다. */
    private void hermesStreams(HermesRunEvent... events) {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            for (HermesRunEvent event : events) {
                onEvent.accept(event);
            }
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
    }


    /**
     * 그 대화에 도는 turn 이 없어질 때까지 기다린 뒤 배경 작업도 끝나기를 기다린다. 결과 메시지는 잠금을 푼 뒤 같은 배경 작업에서 적힌다. 제한
     * 시간을 넘으면 실패한다.
     */
    private void awaitIdle(Long conversationId) {
        awaitTurn(conversationId);
        try {
            backgroundTasks.awaitIdle(WAIT_LIMIT);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("기다리는 중에 끊겼다");
        }
    }


    private void awaitTurn(Long conversationId) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (turns.markOf(conversationId).running()) {
            if (System.nanoTime() > deadline) {
                fail("대화 %d 의 turn 이 %s 안에 끝나지 않았다", conversationId, WAIT_LIMIT);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail("기다리는 중에 끊겼다");
            }
        }
    }
}
