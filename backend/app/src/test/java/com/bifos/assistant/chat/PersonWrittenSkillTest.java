package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.chat.reply.application.dto.AskAnswerMark;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.chat.turn.application.port.CheckTurn;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.skill.library.application.dto.SkillList;
import com.bifos.assistant.skill.library.application.dto.SkillListItem;
import com.bifos.assistant.skill.library.application.dto.SkillSource;
import com.bifos.assistant.skill.library.application.service.SkillService;
import com.bifos.assistant.skill.usage.domain.entity.ExecutionSkillUse;
import com.bifos.assistant.skill.usage.infra.repository.ExecutionSkillUseRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.TestAutoTurnResultSource;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 사람이 쓴 글에서만 스킬을 찾는지를 turn 종류마다 본다(ADR-035). 모든 값은 합성이다. */
@BackendIntegrationTest
class PersonWrittenSkillTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String APPLIED = "skill_view(name=\"shopping\")";
    private static final String TEXT = "앞 글 /shopping 뒤 글";

    @Autowired
    ChatService chat;

    @Autowired
    TurnCancellation turns;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    TestAutoTurnResultSource testResults;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    SkillService skillService;

    @Autowired
    ExecutionSkillUseRepository skillUses;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ChatAttachmentRepository attachmentRows;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    ResultDeliveryRepository deliveries;

    @Autowired
    MemoryRepository memories;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser dad;
    private Conversation conversation;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        conversations.findAll().forEach(it -> awaitIdle(it.id()));
        stub().reset();
        deleteRows();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        Agent chief = primaries.make(user, agents.save(Agent.of("dad", "비서", "dad", "http://agent-runtime.test/p/dad", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, user.id())));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", chief.id(), Instant.now()));
        stub().willReturn(result("completed", "답"));
        shoppingEnabled(true);
    }


    @AfterEach
    void tearDown() {
        awaitIdle(conversation.id());
        deleteRows();
    }


    @Test
    @DisplayName("맡긴 일의 결과를 전하는 글에서는 스킬을 찾지 않고 스킬 목록도 읽지 않는다")
    void deliveredResultDoesNotCallSkill() {
        testResults.offer(conversation.id(), new AutoTurnResult(UUID.randomUUID().toString(), null, TEXT));

        withTurn(handle -> assertThat(chat.runDelegationResults(dad, conversation.id(), handle, event -> {
        }, deferred -> {
        })).isPresent());

        assertSentWithoutSkill();
    }


    @Test
    @DisplayName("먼저 살펴보기의 글에서는 스킬을 찾지 않고 스킬 목록도 읽지 않는다")
    void proactiveCheckDoesNotCallSkill() {
        CheckTurn check = mock(CheckTurn.class);
        when(check.instructions()).thenReturn("살펴보기 지시");
        when(check.input()).thenReturn(TEXT);
        when(check.notifyStart()).thenReturn(true);
        when(check.startNotice()).thenReturn("살펴보기를 시작했어요");
        when(check.memoryCollections()).thenReturn(null);
        when(check.answer(any(), any())).thenReturn(new CheckAnswer("새로 알릴 것이 없어요", true, false));

        chat.runProactiveCheck(dad, conversation.id(), null, check, event -> {
        });

        assertSentWithoutSkill();
    }


    @Test
    @DisplayName("카드를 마친 뒤 이어 가는 글과 그만둔 뒤 마무리하는 글에서는 스킬을 찾지 않고 스킬 목록도 읽지 않는다")
    void continuationDoesNotCallSkill() {
        Long origin = chat.send(dad, conversation.id(), "주문해 줘", null).executionId();

        continueAfterCard(origin);
        assertSentWithoutSkill();

        assertThat(chat.runStopReply(dad, conversation.id(), null, TEXT, origin, event -> {
        })).isTrue();
        assertSentWithoutSkill();
    }


    @Test
    @DisplayName("승인의 다시 시도 단추가 넣은 글에서는 스킬을 찾지 않고, 그 질문을 다시 시도해도 같다")
    void pressedTextDoesNotCallSkill() {
        PendingMessages queue = pressed(PendingMessages.EMPTY);
        sendQueued(queue);
        assertSentWithoutSkill();

        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), queue.questionText(), Instant.now()).withSentParts(queue.questionParts()));
        retry();
        assertSentWithoutSkill();
    }


    @Test
    @DisplayName("단추가 넣은 글과 사람이 쓴 글을 함께 보내면 사람이 쓴 글의 스킬만 적용하고 다른 글은 그대로 전한다")
    void mergedQueueUsesOnlyTypedSkill() {
        sendQueued(pressed(PendingMessages.EMPTY).append("영수증 /shopping 정리", Instant.now()));

        assertThat(lastInput()).contains(APPLIED).endsWith("그 절차대로 다음을 한다: " + TEXT + "\n\n영수증  정리");
    }


    @Test
    @DisplayName("다르게 하기의 사용자 글에 쓴 스킬은 첫 실행과 실패 뒤 다시 시도에 적용되고 시작 글은 그대로 전한다")
    void directionCallsSkillOnFirstSendAndRetry() {
        UUID id = UUID.randomUUID();
        PendingMessages queue = PendingMessages.EMPTY
            .append(TEXT, Instant.now(), null, ResumeRef.proposal(id))
            .append("/shopping 이번 주", Instant.now(), null, ResumeRef.direction(id));
        stub().willReturn(result("failed", null));

        assertThatThrownBy(() -> sendQueued(queue)).isInstanceOf(ApiException.class);
        retry();

        assertThat(stub().received()).hasSize(2).allSatisfy(command -> assertThat(command.input()).contains(APPLIED, TEXT));
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());
        assertThat(chat.appliedSkillNames(conversation.id(), history)).containsValue("shopping");
    }


    @Test
    @DisplayName("질문 카드의 답은 글 중간에 켜진 스킬 이름이 있어도 적용하지 않고 다시 시도해도 같으며, 맨 앞의 이름은 적용하고 켜지지 않은 이름은 그대로 보낸다")
    void cardAnswerCallsOnlyLeadingSkill() {
        Long card = messages.save(ChatMessage.fromAssistant(conversation.id(), "어느 가게로 할까요?", null, Instant.now())).id();
        stub().willReturn(result("failed", null));
        assertThatThrownBy(() -> answerCard(card, TEXT)).isInstanceOf(ApiException.class);
        assertSentWithoutSkill();
        retry();
        assertSentWithoutSkill();

        answerCard(card, "/nope 해 줘");
        assertThat(lastInput()).endsWith("/nope 해 줘");

        answerCard(card, "/shopping 이번 주");
        assertThat(lastInput()).contains(APPLIED);
    }


    @Test
    @DisplayName("화면이 카드가 든 답의 번호를 몰라도 질문 카드의 답이라고 표시하면, 바로 보내거나 대기 줄을 거치거나 흐르지 않게 보내도 맨 앞의 스킬만 본다")
    void cardAnswerWithoutNumberCallsOnlyLeadingSkill() {
        answerCard(null, TEXT);
        assertSentWithoutSkill();

        sendQueued(PendingMessages.EMPTY.append(TEXT, Instant.now(), null, null, PlanEdit.NONE, TextSource.PERSON, null, false, Followed.ofCardAnswer(null)));
        assertSentWithoutSkill();

        chat.send(dad, conversation.id(), TEXT, null, List.of(), null, PlanEdit.NONE, TextSource.PERSON, AskAnswerMark.of(true, null));
        assertSentWithoutSkill();
        chat.send(dad, conversation.id(), TEXT, null, List.of(), null, PlanEdit.NONE, TextSource.BUTTON, AskAnswerMark.NONE);
        assertSentWithoutSkill();

        answerCard(null, "/shopping 이번 주");
        assertThat(lastInput()).contains(APPLIED);
    }


    @Test
    @DisplayName("답이 시작될 때 적용한 스킬 이름을 함께 알린다. 적용한 스킬이 없으면 비어 있다")
    void startedEventCarriesAppliedSkill() {
        assertThat(startedBy(TEXT).appliedSkillName()).isEqualTo("shopping");
        assertThat(startedBy("영수증 정리").appliedSkillName()).isNull();
    }


    private ChatEvent startedBy(String text) {
        List<ChatEvent> events = new ArrayList<>();
        chat.stream(dad, conversation.id(), text, null, events::add);
        return events.stream().filter(event -> event.type().equals("started")).findFirst().orElseThrow();
    }


    private void answerCard(Long card, String text) {
        chat.stream(dad, conversation.id(), text, null, List.of(), null, null, PlanEdit.NONE, TextSource.PERSON, AskAnswerMark.of(true, card), event -> {
        });
    }


    @Test
    @DisplayName("사람이 쓴 질문은 다시 시도해도 글 중간의 스킬을 적용한다")
    void retryOfTypedQuestionCallsSkill() {
        stub().willReturn(result("failed", null));
        assertThatThrownBy(() -> chat.send(dad, conversation.id(), TEXT, null)).isInstanceOf(ApiException.class);

        retry();

        assertThat(stub().received()).hasSize(2).allSatisfy(command -> assertThat(command.input()).contains(APPLIED));
    }


    @Test
    @DisplayName("예약 작업의 지시를 다시 시도하면 처음 돌 때처럼 맨 앞의 스킬만 적용하고 글 중간의 이름은 그대로 전한다")
    void retryOfScheduledInstructionReadsOnlyLeadingSkill() {
        scheduledQuestion(TEXT);
        retry();
        assertSentWithoutSkill();

        scheduledQuestion("/shopping 이번 주");
        retry();
        assertThat(lastInput()).contains(APPLIED);
    }


    @Test
    @DisplayName("예약 작업의 지시 맨 앞에 적은 스킬이 꺼졌으면 다시 시도도 실패하고 모델에 보내지 않는다")
    void retryOfScheduledInstructionFailsWhenSkillIsOff() {
        shoppingEnabled(false);
        scheduledQuestion("/shopping 이번 주");

        assertThatThrownBy(this::retry)
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SKILL_COMMAND_UNKNOWN));

        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("카드를 마친 뒤 이어 간 답이 생겨도 원래 질문의 스킬 칩이 남는다")
    void appliedSkillStaysAfterContinuation() {
        ChatTurn asked = chat.send(dad, conversation.id(), TEXT, null);
        continueAfterCard(asked.executionId());

        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversation.id());

        assertThat(chat.appliedSkillNames(conversation.id(), history)).containsExactlyEntriesOf(Map.of(history.getFirst().id(), "shopping"));
    }


    private void assertSentWithoutSkill() {
        assertThat(lastInput()).contains(TEXT).doesNotContain(APPLIED);
        assertThat(skillUses.findAll()).extracting(ExecutionSkillUse::skillName).isEmpty();
        verify(skillService, never()).commandList(argThat(agent -> agent != null && conversation.agentId().equals(agent.id())));
    }


    private String lastInput() {
        return stub().received().getLast().input();
    }


    /** 승인 카드의 「다시 시도」 가 대기 줄에 넣는 글이다. */
    private static PendingMessages pressed(PendingMessages queue) {
        return queue.append(TEXT, Instant.now(), null, null, PlanEdit.NONE, TextSource.BUTTON, null, false);
    }


    private void sendQueued(PendingMessages queue) {
        pendingRows.change(conversation.id(), ignored -> queue);
        withTurn(handle -> chat.runPendingMessages(dad, conversation.id(), handle, event -> {
        }));
    }


    private void withTurn(Consumer<TurnHandle> run) {
        TurnHandle handle = turns.open(dad.id(), conversation.id());
        try {
            run.accept(handle);
        } finally {
            turns.close(handle);
        }
    }


    private void continueAfterCard(Long originExecutionId) {
        chat.runContinuation(dad, conversation.id(), null, TEXT, originExecutionId, event -> {
        });
    }


    /** 예약 작업이 지시를 남긴 뒤 답을 받지 못한 상태다. */
    private void scheduledQuestion(String instruction) {
        Instant now = Instant.now();
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), instruction, now).withSentParts(SentParts.ofSchedule(instruction, now)));
    }


    private void retry() {
        stub().willReturn(result("completed", "다시 쓴 답"));
        chat.retryQuestion(dad, conversation.id(), event -> {
        });
    }


    private void shoppingEnabled(boolean enabled) {
        doReturn(new SkillList(List.of(new SkillListItem("shopping", "", SkillSource.UPLOADED, enabled, null)), false, true, 30))
            .when(skillService).commandList(argThat(agent -> agent != null && conversation.agentId().equals(agent.id())));
    }


    private static HermesRunResult result(String status, String output) {
        return HermesRunResult.of("run", "session", status, output, "model", "provider", TokenUsage.empty());
    }


    /** 컨텍스트를 함께 쓰는 다른 검사에 행을 남기지 않게 검사 뒤에도 부른다. */
    private void deleteRows() {
        testResults.reset();
        PendingQueueFixtures.clearAll(jdbc);
        deliveries.deleteAll();
        skillUses.deleteAll();
        executionEvents.deleteAll();
        executions.deleteAll();
        attachmentRows.deleteAll();
        messages.deleteAll();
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
