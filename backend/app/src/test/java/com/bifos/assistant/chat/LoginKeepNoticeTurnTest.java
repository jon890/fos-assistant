package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.skill.usage.infra.repository.ExecutionSkillUseRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.testsupport.TestPlaybookData;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionContextSourceRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 서버가 로그인 상태 유지를 켠 사이트를 그 일의 결과를 전하는 답 끝에 사이트마다 한 번 알리는지 실제 turn 으로 본다(login-keep 설계 「답 끝 안내 줄」).
 *
 * <p>유지를 켠 사실({@code LOGIN_KEPT})은 로그인 흐름이 적는 자리인 {@link ModelTraceWriter#kept} 로 심는다. 실제 로그인은 브라우저가 있어야 해
 * 여기서 돌리지 않는다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
class LoginKeepNoticeTurnTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String COUPANG_LINE = "쿠팡 (coupang.com) 로그인 상태 유지를 켜 두었어요";
    private static final String KAKAO_LINE = "카카오 (kakao.com) 로그인 상태 유지를 켜 두었어요";
    /** 쿠팡 공용 playbook 의 terms 절 첫 줄이다. 마이그레이션 시드가 넣는다. */
    private static final String COUPANG_TERMS = "쿠팡은 약관으로 AI 접속을 금지해 계정 이용이 제한될 수 있어요";

    @Autowired
    ChatService chat;

    @Autowired
    ModelTraceWriter keptRecords;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    ExecutionContextSourceRepository contextSources;

    @Autowired
    ExecutionSkillUseRepository skillUses;

    @Autowired
    ResultDeliveryRepository deliveries;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TaskKnowledgeTrail siteVisits;

    private CurrentUser dad;
    private Agent chief;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        conversations.findAll().forEach(it -> awaitIdle(it.id()));
        stub().reset();
        deleteRows();
        TestPlaybookData.seedTerms(jdbc);
        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        chief = primaries.make(user, agents.save(agent("dad", "비서", user.id())));
    }


    @AfterEach
    void tearDown() {
        stub().beforeAwait(() -> {
        });
        conversations.findAll().forEach(it -> awaitIdle(it.id()));
        // 마지막 테스트의 에이전트와 사용자가 남으면 같은 포크에서 뒤에 도는 테스트가 같은 profile 이름으로 에이전트를 만들다 유일 제약에 걸린다
        deleteRows();
    }


    @Test
    @DisplayName("대화 turn 이 도는 중 이번 실행에 쿠팡 유지가 적히면 저장된 답 끝에 빈 줄 하나를 두고 안내 줄이 붙고 유지 안내로 적힌다")
    void appendsKeepLineToConversationAnswer() {
        stub().willReturn(result("run-1", "주문 내역을 확인했어요"));
        keepDuringRun("coupang.com");

        ChatTurn turn = chat.send(dad, room(), "쿠팡 주문 확인해 줘", "dad");

        String expected = "주문 내역을 확인했어요\n\n" + COUPANG_LINE;
        assertThat(turn.assistantText()).as("turn 이 돌려준 답").isEqualTo(expected);
        assertThat(answerOf(turn.executionId()).content()).as("저장된 답").isEqualTo(expected);
        assertThat(shownNotices()).as("사용자의 안내 기록").containsExactly("keep:coupang.com");
    }


    @Test
    @DisplayName("한 번 알린 사이트는 다른 대화의 답과 예약 작업 답에 다시 붙지 않고 처음인 사이트만 붙는다")
    void doesNotRepeatSiteAcrossConversationsAndScheduledTurns() {
        stub().willReturn(result("run-1", "첫 답"));
        keepDuringRun("coupang.com");
        chat.send(dad, room(), "첫 질문", "dad");

        stub().willReturn(result("run-2", "다른 대화의 답"));
        keepDuringRun("coupang.com", "kakao.com");
        ChatTurn other = chat.send(dad, room(), "다른 질문", "dad");
        assertThat(answerOf(other.executionId()).content()).as("다른 대화는 처음인 카카오만 붙는다").isEqualTo("다른 대화의 답\n\n" + KAKAO_LINE);

        stub().willReturn(result("run-3", "예약 작업 결과"));
        keepDuringRun("coupang.com", "kakao.com");
        ChatTurn scheduled = chat.runScheduledTurn(dad, room(), null, "예약 작업", "쿠팡 특가 알려 줘", null, event -> {
        });
        assertThat(answerOf(scheduled.executionId()).content()).as("예약 작업 답에는 다시 붙지 않는다").isEqualTo("예약 작업 결과");
        assertThat(shownNotices()).containsExactly("keep:coupang.com", "keep:kakao.com");
    }


    @Test
    @DisplayName("맡긴 일에서 켠 유지는 맡겼어요 답이 아니라 그 결과를 전하는 답 끝에 붙는다")
    void appendsChildKeepLineToDelegationResultAnswer() {
        Long conversationId = room();
        AgentExecution[] child = new AgentExecution[1];
        stub().willReturnInOrder(result("run-root", "조사원에게 맡겼어요"), result("run-result", "정리한 답"));
        // 맡긴 답이 도는 동안 맡은 일이 쿠팡 로그인을 마치고 유지를 켰다
        stub().beforeAwait(() -> {
            AgentExecution root = running();
            child[0] = executions.save(delegated(root, agents.save(agent("worker", "조사원", dad.id()))));
            keptRecords.kept(dad.id(), child[0].id(), List.of("coupang.com"));
            stub().beforeAwait(() -> {
            });
        });

        ChatTurn root = chat.send(dad, conversationId, "쿠팡 조사해 줘", "dad");
        publisher.publishEvent(new DelegationFinished(conversationId, child[0].id()));
        awaitIdle(conversationId);

        assertThat(answerOf(root.executionId()).content()).as("맡겼어요 답").isEqualTo("조사원에게 맡겼어요");
        ChatMessage delivered = messages.findByConversationIdOrderByIdAsc(conversationId).getLast();
        assertThat(delivered.executionId()).as("결과를 전하는 답의 실행").isNotEqualTo(root.executionId());
        assertThat(delivered.content()).as("결과를 전하는 답").isEqualTo("정리한 답\n\n" + COUPANG_LINE);
        assertThat(shownNotices()).containsExactly("keep:coupang.com");
    }


    @Test
    @DisplayName("답을 저장한 뒤 켜져 어느 답의 범위에도 들지 않은 유지는 안내하지 않고 안내 기록에도 적지 않아, 뒤 대화에서 그 사이트를 켜면 한 번 안내한다")
    void outOfScopeKeepIsNotMarkedAsNotified() {
        stub().willReturn(result("run-1", "맡겼어요"));
        ChatTurn root = chat.send(dad, room(), "쿠팡 나눠 조사해 줘", "dad");
        // 답을 저장한 뒤 어느 답도 결과를 전하지 않는 실행에 유지 기록이 남았다
        keptRecords.kept(dad.id(), root.executionId(), List.of("coupang.com"));
        assertThat(answerOf(root.executionId()).content()).as("범위 밖 사이트는 붙지 않는다").isEqualTo("맡겼어요");
        assertThat(shownNotices()).as("안내하지 않은 사이트는 적지 않는다").isEmpty();

        stub().willReturn(result("run-2", "주문 내역을 확인했어요"));
        keepDuringRun("coupang.com");
        ChatTurn later = chat.send(dad, room(), "쿠팡 주문 확인해 줘", "dad");
        assertThat(answerOf(later.executionId()).content()).isEqualTo("주문 내역을 확인했어요\n\n" + COUPANG_LINE);
        assertThat(shownNotices()).containsExactly("keep:coupang.com");
    }


    @Test
    @DisplayName("로그인 카드를 마친 뒤 이어 가는 답에 카드를 띄운 실행에서 켠 유지가 붙는다")
    void appendsOriginKeepLineToLoginContinuation() {
        Long conversationId = room();
        stub().willReturn(result("run-1", "쿠팡에 로그인해 주세요"));
        ChatTurn origin = chat.send(dad, conversationId, "쿠팡 주문 확인해 줘", "dad");
        assertThat(origin.assistantText()).as("카드를 띄운 답").isEqualTo("쿠팡에 로그인해 주세요");
        // 카드 로그인이 끝나면 로그인 흐름이 카드를 띄운 실행에 적는다
        keptRecords.kept(dad.id(), origin.executionId(), List.of("coupang.com"));

        stub().willReturn(result("run-2", "주문 내역을 확인했어요"));
        chat.runContinuation(dad, conversationId, null, "로그인을 마쳤어요. 이어 가세요", origin.executionId(), event -> {
        });

        ChatMessage continued = messages.findByConversationIdOrderByIdAsc(conversationId).getLast();
        assertThat(continued.executionId()).as("이어 가는 turn 의 실행").isNotEqualTo(origin.executionId());
        assertThat(continued.content()).isEqualTo("주문 내역을 확인했어요\n\n" + COUPANG_LINE);
        assertThat(shownNotices()).containsExactly("keep:coupang.com");
    }


    @Test
    @DisplayName("알릴 것이 없는 예약 작업 답([SILENT])에는 안내 줄을 붙이지 않고 안내 기록에도 적지 않는다")
    void skipsSilentScheduledAnswer() {
        stub().willReturn(result("run-1", "[SILENT]"));
        keepDuringRun("coupang.com");

        ChatTurn scheduled = chat.runScheduledTurn(dad, room(), null, "예약 작업", "쿠팡 특가 알려 줘", null, event -> {
        });

        assertThat(keptRecords.keptSites(List.of(scheduled.executionId()))).as("유지를 켠 기록은 있다").containsExactly("coupang.com");
        assertThat(answerOf(scheduled.executionId()).content()).isEqualTo("[SILENT]");
        assertThat(shownNotices()).as("다음 답이 알릴 수 있게 비워 둔다").isEmpty();
    }


    @Test
    @DisplayName("먼저 살펴보기가 알림 줄로 끝나면 안내 줄을 붙이지 않고 안내 기록에도 적지 않는다")
    void skipsProactiveCheckNotice() {
        Long conversationId = room();
        stub().willReturn(result("run-1", "NOTHING_NEW"));
        keepDuringRun("coupang.com");

        chat.runProactiveCheck(dad, conversationId, null, check(true), event -> {
        });

        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId))
            .extracting(ChatMessage::role, ChatMessage::content)
            .as("시작 알림 줄과 끝 알림 줄만 남는다")
            .containsExactly(
                tuple(MessageRole.SYSTEM, "살펴보기를 시작했어요"),
                tuple(MessageRole.SYSTEM, "새로 알릴 것이 없어요"));
        Long checkId = executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 1)).getFirst().id();
        assertThat(keptRecords.keptSites(List.of(checkId))).as("유지를 켠 기록은 있다").containsExactly("coupang.com");
        assertThat(shownNotices()).isEmpty();
    }


    @Test
    @DisplayName("먼저 살펴보기가 답 줄로 끝나면 답 끝에 안내 줄이 붙고 유지 안내로 적힌다")
    void appendsKeepLineToProactiveCheckAnswer() {
        Long conversationId = room();
        stub().willReturn(result("run-1", "쿠팡 배송이 늦어지고 있어요"));
        keepDuringRun("coupang.com");

        chat.runProactiveCheck(dad, conversationId, null, check(false), event -> {
        });

        ChatMessage answer = messages.findByConversationIdOrderByIdAsc(conversationId).getLast();
        assertThat(answer.role()).isEqualTo(MessageRole.ASSISTANT);
        assertThat(answer.content()).isEqualTo("쿠팡 배송이 늦어지고 있어요\n\n" + COUPANG_LINE);
        assertThat(shownNotices()).containsExactly("keep:coupang.com");
    }


    @Test
    @DisplayName("답 끝 안내가 건너뛰는 알릴 것 없음 표시는 예약 작업이 알릴 것 없음으로 닫는 표시와 같은 글이다")
    void nothingToReportMatchesTaskRunStarter() throws ReflectiveOperationException {
        assertThat(staticString("com.bifos.assistant.chat.turn.application.AnswerSiteNotices", "NOTHING_TO_REPORT"))
            .isEqualTo(staticString("com.bifos.assistant.task.application.TaskRunStarter", "NOTHING_TO_REPORT"));
    }


    @Test
    @DisplayName("카카오에서 켠 유지는 카카오 (kakao.com) 로그인 상태 유지를 켜 두었어요 로 알린다")
    void namesKakaoSite() {
        stub().willReturn(result("run-1", "카카오 일정을 확인했어요"));
        keepDuringRun("kakao.com");

        ChatTurn turn = chat.send(dad, room(), "카카오 일정 봐 줘", "dad");

        assertThat(answerOf(turn.executionId()).content()).isEqualTo("카카오 일정을 확인했어요\n\n" + KAKAO_LINE);
        assertThat(shownNotices()).containsExactly("keep:kakao.com");
    }


    @Test
    @DisplayName("쿠팡을 연 예약 작업 답 끝에 약관 안내 문장이 한 줄 붙고 약관 안내로 적히며, 다음 예약 작업 답에는 다시 붙지 않는다")
    void appendsTermsLineToFirstScheduledAnswerOnly() {
        stub().willReturn(result("run-1", "쿠팡 특가를 정리했어요"));
        visitDuringRun("www.coupang.com");
        ChatTurn first = chat.runScheduledTurn(dad, room(), null, "예약 작업", "쿠팡 특가 알려 줘", null, event -> {
        });
        assertThat(answerOf(first.executionId()).content()).isEqualTo("쿠팡 특가를 정리했어요\n\n" + COUPANG_TERMS);
        assertThat(shownNotices()).containsExactly("terms:coupang.com");

        stub().willReturn(result("run-2", "오늘의 쿠팡 특가예요"));
        visitDuringRun("www.coupang.com");
        ChatTurn next = chat.runScheduledTurn(dad, room(), null, "예약 작업", "쿠팡 특가 알려 줘", null, event -> {
        });
        assertThat(answerOf(next.executionId()).content()).as("한 번 보인 사이트에는 다시 붙지 않는다").isEqualTo("오늘의 쿠팡 특가예요");
    }


    @Test
    @DisplayName("예약 작업에서 유지도 켜고 쿠팡도 열었으면 유지 줄 다음에 약관 줄이 붙는다")
    void appendsKeepLineThenTermsLine() {
        stub().willReturn(result("run-1", "주문을 확인했어요"));
        stub().beforeAwait(() -> {
            AgentExecution run = running();
            keptRecords.kept(dad.id(), run.id(), List.of("coupang.com"));
            siteVisits.visitScreen(run.id(), "www.coupang.com");
            stub().beforeAwait(() -> {
            });
        });

        ChatTurn scheduled = chat.runScheduledTurn(dad, room(), null, "예약 작업", "쿠팡 주문 확인해 줘", null, event -> {
        });

        assertThat(answerOf(scheduled.executionId()).content()).isEqualTo("주문을 확인했어요\n\n" + COUPANG_LINE + "\n" + COUPANG_TERMS);
        assertThat(shownNotices()).containsExactly("keep:coupang.com", "terms:coupang.com");
    }


    @Test
    @DisplayName("대화 답에는 Control Plane 이 약관 줄을 붙이지 않고, 비서가 답에 안내 문장을 썼을 때만 약관 안내로 적으며, 그 뒤 예약 작업 답에는 붙지 않는다")
    void conversationAnswerRecordsTermsOnlyWhenAssistantWroteIt() {
        stub().willReturn(result("run-1", "쿠팡 검색 결과예요"));
        visitDuringRun("www.coupang.com");
        ChatTurn silent = chat.send(dad, room(), "쿠팡에서 생수 찾아 줘", "dad");
        assertThat(answerOf(silent.executionId()).content()).as("대화 답에 줄을 붙이지 않는다").isEqualTo("쿠팡 검색 결과예요");
        assertThat(shownNotices()).as("보이지 않은 안내는 적지 않는다").isEmpty();

        String written = "쿠팡 검색 결과예요\n\n" + COUPANG_TERMS;
        stub().willReturn(result("run-2", written));
        visitDuringRun("www.coupang.com");
        ChatTurn told = chat.send(dad, room(), "쿠팡에서 생수 찾아 줘", "dad");
        assertThat(answerOf(told.executionId()).content()).as("비서가 쓴 답 그대로").isEqualTo(written);
        assertThat(shownNotices()).containsExactly("terms:coupang.com");

        stub().willReturn(result("run-3", "쿠팡 특가예요"));
        visitDuringRun("www.coupang.com");
        ChatTurn scheduled = chat.runScheduledTurn(dad, room(), null, "예약 작업", "쿠팡 특가 알려 줘", null, event -> {
        });
        assertThat(answerOf(scheduled.executionId()).content()).as("대화에서 보인 사이트는 예약 결과에 다시 붙지 않는다").isEqualTo("쿠팡 특가예요");
    }


    @Test
    @DisplayName("방문 기록이 없는 실행의 결과를 옮겨 온 답이라도 안내 문장이 있으면 보인 것으로 적는다")
    void recordsNoticeCopiedFromOutOfScopeRun() {
        String written = "조사원이 정리했어요. " + COUPANG_TERMS;
        stub().willReturn(result("run-1", written));

        chat.send(dad, room(), "쿠팡 조사 결과 알려 줘", "dad");

        assertThat(shownNotices()).containsExactly("terms:coupang.com");
    }


    @Test
    @DisplayName("예약 작업 답에 비서가 이미 안내 문장을 썼으면 줄을 더 붙이지 않고 보인 것으로 적는다")
    void scheduledAnswerWithNoticeIsNotRepeated() {
        String written = "쿠팡 특가예요. " + COUPANG_TERMS;
        stub().willReturn(result("run-1", written));
        visitDuringRun("www.coupang.com");

        ChatTurn scheduled = chat.runScheduledTurn(dad, room(), null, "예약 작업", "쿠팡 특가 알려 줘", null, event -> {
        });

        assertThat(answerOf(scheduled.executionId()).content()).isEqualTo(written);
        assertThat(shownNotices()).containsExactly("terms:coupang.com");
    }


    @Test
    @DisplayName("약관 절이 없는 사이트를 연 예약 작업 답과 알릴 것 없는 예약 작업 답에는 약관 줄이 없고 기록도 없다")
    void noTermsLineWithoutTermsSectionOrForSilentAnswer() {
        stub().willReturn(result("run-1", "네이버 소식이에요"));
        visitDuringRun("www.naver.com");
        ChatTurn naver = chat.runScheduledTurn(dad, room(), null, "예약 작업", "네이버 소식 알려 줘", null, event -> {
        });
        assertThat(answerOf(naver.executionId()).content()).isEqualTo("네이버 소식이에요");

        stub().willReturn(result("run-2", "[SILENT]"));
        visitDuringRun("www.coupang.com");
        ChatTurn silent = chat.runScheduledTurn(dad, room(), null, "예약 작업", "쿠팡 특가 알려 줘", null, event -> {
        });
        assertThat(answerOf(silent.executionId()).content()).isEqualTo("[SILENT]");
        assertThat(shownNotices()).isEmpty();
    }


    /** 가짜 Hermes 가 답을 돌려주기 전에, 지금 도는 실행이 화면 도구로 그 호스트를 연 것처럼 방문을 적는다. 한 번만 적는다. */
    private void visitDuringRun(String host) {
        stub().beforeAwait(() -> {
            siteVisits.visitScreen(running().id(), host);
            stub().beforeAwait(() -> {
            });
        });
    }


    /** 가짜 Hermes 가 답을 돌려주기 전에, 지금 도는 실행에 그 사이트들의 유지를 켰다고 적는다. 한 번만 적는다. */
    private void keepDuringRun(String... sites) {
        stub().beforeAwait(() -> {
            keptRecords.kept(dad.id(), running().id(), List.of(sites));
            stub().beforeAwait(() -> {
            });
        });
    }


    /** 지금 도는 dad 의 실행이다. turn 이 실행 줄을 만든 뒤 Hermes 를 기다리는 자리에서 부른다. */
    private AgentExecution running() {
        AgentExecution latest = executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 1)).getFirst();
        assertThat(latest.status()).as("가짜 Hermes 를 기다리는 실행").isEqualTo(ExecutionStatus.RUNNING);
        return latest;
    }


    /** 새 대화 하나를 둔다. 테스트마다 다른 대화에서 돌려 앞 대화의 실행과 섞이지 않게 한다. */
    private Long room() {
        return conversations.save(Conversation.startedForRoom(dad.id(), "", chief.id(), Instant.now())).id();
    }


    private ChatMessage answerOf(Long executionId) {
        return messages.findAll().stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT && executionId.equals(message.executionId()))
            .reduce((first, second) -> second)
            .orElseThrow(() -> new AssertionError("실행 " + executionId + " 의 답이 없다"));
    }


    private List<String> shownNotices() {
        return jdbc.queryForList("SELECT CONCAT(LOWER(kind), ':', site) FROM user_site_notice WHERE user_id = ? ORDER BY kind, site", String.class, dad.id());
    }


    private AgentExecution delegated(AgentExecution root, Agent worker) {
        AgentExecution execution = AgentExecution.builder()
            .userId(dad.id())
            .conversationId(root.conversationId())
            .agentId(worker.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.treeRootId())
            .delegationKey(UUID.randomUUID().toString())
            .profileName("worker")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now().minusSeconds(5))
            .build();
        execution.recordOutput("쿠팡 조사 결과");
        return execution;
    }


    /** 살펴보기만의 일이다. {@code notice} 가 참이면 끝을 알림 줄로, 거짓이면 받은 답 그대로 답 줄로 남긴다. */
    private static CheckTurn check(boolean notice) {
        return new CheckTurn() {
            @Override
            public String instructions() {
                return "살펴보기 지시";
            }


            @Override
            public String input() {
                return "새로 알릴 것이 있는지 살펴봐 줘";
            }


            @Override
            public String startNotice() {
                return "살펴보기를 시작했어요";
            }


            @Override
            public boolean startedByPerson() {
                return false;
            }


            @Override
            public boolean evaluation() {
                return false;
            }


            @Override
            public boolean renewSession() {
                return false;
            }


            @Override
            public void started(Long executionId, String hermesRootSessionId) {
            }


            @Override
            public void toolStarted(Long executionId) {
            }


            @Override
            public CheckAnswer answer(Long executionId, String output) {
                return notice ? new CheckAnswer("새로 알릴 것이 없어요", true, false) : new CheckAnswer(output, false, false);
            }


            @Override
            public String stoppedNotice() {
                return null;
            }
        };
    }


    private static String staticString(String className, String fieldName) throws ReflectiveOperationException {
        Field field = Class.forName(className).getDeclaredField(fieldName);
        field.setAccessible(true);
        return (String)field.get(null);
    }


    private static Agent agent(String code, String name, Long ownerId) {
        return Agent.of(code, name, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, ownerId);
    }


    private static HermesRunResult result(String runId, String output) {
        return HermesRunResult.of(runId, "sess-" + runId, "completed", output, "model", "provider", TokenUsage.empty());
    }


    private void deleteRows() {
        deliveries.deleteAll();
        skillUses.deleteAll();
        contextSources.deleteAll();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    private void awaitIdle(Long conversationId) {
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
