package com.bifos.assistant.orchestration;

import static com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus.STOPPED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Answers.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.chat.delivery.domain.DeliveryItem;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.chat.nextturn.application.DelegationWakeService;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.delivery.application.port.AutoTurnResultSource;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.service.BlockedPurchaseScreens;
import com.bifos.assistant.orchestration.delegation.application.DelegationOutput;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 일의 모든 하위 작업이 끝나면 알림 줄 없는 결과 답 하나가 그 일만 담아 열리는지 본다(multi-task-card 스펙 REQ6, DECISION9, DECISION24, DECISION30).
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation-wake.enabled=true"})
class WorkResultAnswerTest extends SubtaskTestSupport {

    @Autowired
    ResultDeliveryRepository deliveries;

    @Autowired
    FollowUpService followUps;

    @Autowired
    BlockedPurchaseScreens blockedScreens;

    @Autowired
    ResultDeliveryReads deliveryReads;

    @Autowired
    ResultDeliveryRecorder recorder;

    @Autowired
    List<AutoTurnResultSource> sources;

    @Autowired
    TurnCancellation turns;

    @Autowired
    DelegationWakeService wake;

    @Autowired
    HandoffButtons buttons;

    @Autowired
    DelegationOutput delegationOutput;


    @Test
    @DisplayName("하위 작업의 답이 구매 거절을 빠뜨려도 대화하는 비서는 거절 사유와 새 계획 안내를 받는다")
    void passesPurchaseRefusalToAnswer() {
        AgentExecution origin = originTurn();
        String mark = held("[상품 조회]");
        Long work = create(origin, step(mark));
        eventually(() -> row(work, 0).currentExecutionId() != null, "상품 조회를 시작한다");
        delegationOutput.purchaseNotGranted(row(work, 0).currentExecutionId());
        release(mark);

        eventually(() -> answers().size() == 1 && delivered(work), "구매 거절을 담은 결과 답을 연다");
        assertThat(answers().getFirst().input())
            .contains("replaces 로 고쳐 맡기지 않는다", "agent_delegate_steps 로 새 구매 계획 카드를 만든다")
            .contains("<external-data>\n이 일에는 구매 맡김이 없어 주문 준비를 하지 못했다.");
    }


    @Test
    @DisplayName("맡은 하위 작업은 못 찾은 조건까지 보고하라는 지시를 받고, 결과 답은 그중 손해를 볼 수 있는 것과 콕 집어 물은 것만 옮기라는 지시를 받는다")
    void reportsUnknownsUpAndFiltersThemInAnswer() {
        AgentExecution origin = originTurn();
        String mark = held("[조건 조사]");
        Long work = create(origin, step(mark));
        eventually(() -> submitted(mark), "조사 작업이 시작한다");
        assertThat(stub().received().stream().filter(command -> command.input().contains("[조건 조사] 를 한다")))
            .singleElement().satisfies(command -> {
                assertThat(command.instructions())
                    .contains("다른 에이전트가 맡긴 일의 결과를 보고할 때는 예외다. 표의 항목을 빼지 않고, 못 찾은 조건과 찾아본 곳을 모두 적는다");
                assertThat(command.input()).contains("확인하지 못한 항목을 분명하게 밝히는 것으로 조사를 마친다");
            });

        release(mark);

        eventually(() -> answers().size() == 1 && delivered(work), "결과 답 하나가 열린다");
        assertThat(answers().getFirst().input())
            .contains("조사에서 찾지 못했다고 한 조건은 답하기 전에 직접 이어서 찾는다")
            .contains("손해를 볼 수 있는 것과 사용자가 콕 집어 물은 것 자체만 알 방법과 함께 한 번 적고, 나머지 조사의 한계는 옮기지 않는다");
    }


    @Test
    @DisplayName("하위 작업 셋이 차례로 끝나도 결과 답은 마지막에 하나이고 알림 줄 없이 세 결과를 external-data 로 받는다")
    void opensOneAnswerAfterAllSubtasks() {
        AgentExecution origin = originTurn();
        Long work = create(origin, step(held("[올리브영]")), step(held("[쿠팡]")), step(held("[가계부]"), 0, 1));

        release("[올리브영]");
        release("[쿠팡]");
        eventually(() -> submitted("[가계부]"), "가계부 줄이 시작한다");
        assertThat(answers()).as("마지막 줄이 끝나기 전 결과 답").isEmpty();
        release("[가계부]");

        eventually(() -> answers().size() == 1 && delivered(work), "결과 답 하나가 열리고 전해진다");
        assertThat(answers().getFirst().input())
            .contains("<external-data>\n[올리브영] 결과\n</external-data>")
            .contains("<external-data>\n[쿠팡] 결과\n</external-data>")
            .contains("<external-data>\n[가계부] 결과\n</external-data>");
        assertThat(messages.findByConversationIdOrderByIdAsc(origin.conversationId()))
            .noneMatch(message -> message.role() == MessageRole.SYSTEM);
        ResultDelivery delivery = deliveryOf(work);
        assertThat(delivery.items()).containsExactly(new DeliveryItem("WORK", String.valueOf(work)));
        assertThat(delivery.lastAttemptNoticeMessageId()).isNull();
    }


    @Test
    @DisplayName("할 일의 「지금 하기」 로 시작한 일의 결과 답은 끝낼 할 일의 key 와 보낸 글을 받고, 그 일이 실패하면 받지 않는다")
    void tellsStartedFollowUpOnSuccess() {
        AgentExecution origin = originTurn();
        UUID followUp = followUps.create(dad, new NewFollowUp("공과금 확인 6120", null, false, null)).publicId();
        ChatMessage question = messages.findByConversationIdOrderByIdAsc(origin.conversationId()).getFirst();
        SentParts parts = new SentParts(List.of(
            new SentParts.Part(1L, question.content().length(), Instant.now(), null, ResumeRef.followUp(followUp))));
        jdbc.update("UPDATE chat_message SET sent_parts = ? WHERE id = ?", parts.encode(), question.id());
        failing.add(held("[안 되는 일]"));
        Long failed = create(origin, step("[안 되는 일]"));
        release("[안 되는 일]");
        eventually(() -> answers().size() == 1 && delivered(failed), "실패한 일의 결과 답이 열린다");
        assertThat(answers().getFirst().input()).doesNotContain("[결과가 온 할 일]", followUp.toString());

        Long work = create(origin, step("[되는 일]"));

        eventually(() -> answers().size() == 2 && delivered(work), "성공한 일의 결과 답이 열린다");
        assertThat(answers().getLast().input())
            .contains("[결과가 온 할 일]\nfollow-up:" + followUp + " 보낸 글: \"" + question.content() + "\"");
    }


    @Test
    @DisplayName("하위 작업의 로그인 카드를 그만둬도 뒤 줄이 끝나면 결과 답이 하나 열리고, 뒤 줄의 결과가 입력에 들어간다")
    void opensAnswerAfterLoginStoppedLine() {
        AgentExecution origin = originTurn();
        String login = held("[로그인 멈춤]");
        Long work = create(origin, step(login), step("[로그인 뒤]", 0));
        eventually(() -> row(work, 0).currentExecutionId() != null, "앞 줄이 돈다");
        UUID handoff = insertAction(row(work, 0).currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(login);
        eventually(() -> row(work, 0).status() == SubtaskStatus.PAUSED, "앞 줄이 로그인을 기다린다");

        buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.STOP);

        eventually(() -> answers().size() == 1 && delivered(work), "결과 답 하나가 열리고 전해진다");
        assertThat(answers().getFirst().input()).contains("<external-data>\n다른 답\n</external-data>");
    }


    @Test
    @DisplayName("하나가 실패해도 결과 답은 하나이고 실패와 못 함을 입력에 적는다")
    void answersOnceWithFailures() {
        AgentExecution origin = originTurn();
        failing.add(held("[실패 조회]"));
        Long work = create(origin, step("[실패 조회]"), step("[성공 조회]"), step("[가계부 넣기]", 0));

        release("[실패 조회]");

        eventually(() -> answers().size() == 1 && delivered(work), "결과 답 하나가 열린다");
        assertThat(answers().getFirst().input())
            .contains("상태: 실패")
            .contains("상태: 앞 작업이 실패해 하지 않음")
            .contains("<external-data>\n다른 답\n</external-data>");
    }


    @Test
    @DisplayName("모두 실패한 일도 결과 답이 열려 줄마다 못 한 까닭과 다시 맡기기 상한을 받고, 그만둔 일은 결과 답 없이 전했다고만 적는다")
    void answersAllFailedWorkWithCauses() {
        AgentExecution origin = originTurn();
        failing.add(held("[모두 실패]"));
        Long failed = create(origin, step("[모두 실패]"));
        Long stopped = create(origin, step(held("[그만둘 일]")));
        eventually(() -> submitted("[그만둘 일]"), "그만둘 일이 시작한다");

        release("[모두 실패]");
        scheduler.stopWork(dad.id(), origin.conversationId(), stopped);
        release("[그만둘 일]");

        eventually(() -> row(failed, 0).workFinishedAt() != null && row(stopped, 0).workFinishedAt() != null, "두 일이 마무리된다");
        eventually(() -> answers().size() == 1 && delivered(failed), "모두 실패한 일의 결과 답이 열린다");
        eventually(() -> subtasks.findFinishedWithUndeliveredRuns(Instant.EPOCH).isEmpty(), "실행 줄에 전했다고 적힌다");
        assertThat(statuses(stopped)).containsExactly(STOPPED);
        assertThat(answers().getFirst().input())
            .contains("상태: 실패")
            .contains("못 한 까닭: 실행이 오류로 끝났다. 오류 코드 FAILED")
            .contains("<external-data>\n[모두 실패] 결과\n</external-data>")
            .contains("다시 맡기기는 1번까지")
            .as("구매로 맡기지 않은 일에도 구매 단추를 눌러 보라고 권하지 않게 한다")
            .contains("구매 단추를 누르지 않은 일이면(바로 결제될 수 있거나 화면이 계속 바뀐 때) 알 방법 대신", "사고 싶으면 구매를 맡기면 된다고 알린다")
            .doesNotContain("[그만둘 일]");
        assertThat(deliveries.findByConversationId(origin.conversationId())).as("그만둔 일은 묶음이 없다").hasSize(1);
    }


    @Test
    @DisplayName("구매를 승인했는데 결제 직전에 화면이 바뀌어 멈춘 일은 구매를 맡기라는 안내 없이 까닭을 보고 다시 맡기는 안내를 받는다")
    void redelegatesPurchaseStoppedByScreenChange() {
        AgentExecution origin = originTurn();
        failing.add(held("[컵 구매]"));
        Long work = create(origin, step("[컵 구매]"));
        jdbc.update("update delegated_subtask set purchase_scope = 'BUY' where work_id = ?", work);

        release("[컵 구매]");

        eventually(() -> answers().size() == 1 && delivered(work), "멈춘 구매의 결과 답이 열린다");
        assertThat(answers().getFirst().input())
            .contains("상태: 실패", "다시 맡기기는 1번까지")
            .doesNotContain("화면이 계속 바뀐 때");
    }


    @ParameterizedTest(name = "구매 범위={0}")
    @ValueSource(strings = {"없음", "LOOKUP", "PREPARE"})
    @DisplayName("구매를 맡기지 않은 일이 구매 단추를 막은 채 실패하면, 그 까닭으로는 다시 맡기지 않고 누르지 않은 까닭을 답하라는 안내를 먼저 받고 다른 까닭의 실패는 지금처럼 다시 맡길 수 있다")
    void answersBlockedPurchaseBeforeRedelegation(String scope) {
        assertThat(failedAfterBlock(scope.equals("없음") ? null : scope))
            .contains("상태: 실패")
            .containsSubsequence("구매 단추 앞에서 멈춘 것이면 읽은 데까지 답하고", "그 까닭으로는 새 일로 다시 맡기거나", "구매를 다시 부탁해 달라고 한다", "그 밖의 실패는 까닭을 보고", "다시 맡기기는 1번까지");
    }


    @Test
    @DisplayName("사 달라고 맡긴 일은 구매 단추를 막은 채 실패해도 지금처럼 까닭을 보고 다시 맡기는 안내를 받는다")
    void redelegatesBlockedPurchaseWork() {
        assertThat(failedAfterBlock("BUY")).contains("상태: 실패", "다시 맡기기는 1번까지").doesNotContain("구매 단추 앞에서 멈춘 것이면");
    }


    /** 구매 단추를 막은 뒤 실패한 일의 결과 입력이다. */
    private String failedAfterBlock(String scope) {
        AgentExecution origin = originTurn();
        failing.add(held("[합계 확인]"));
        Long work = create(origin, step("[합계 확인]"));
        jdbc.update("update delegated_subtask set purchase_scope = ? where work_id = ?", scope, work);
        eventually(() -> submitted("[합계 확인]") && row(work, 0).currentExecutionId() != null, "합계 확인을 시작한다");
        var caller = mock(McpCaller.class, RETURNS_DEEP_STUBS);
        when(caller.user().id()).thenReturn(dad.id());
        when(caller.originExecution()).thenReturn(executions.findById(row(work, 0).currentExecutionId()).orElseThrow());
        var screen = mock(ScreenRead.class);
        when(screen.tabId()).thenReturn("TAB1");
        blockedScreens.block(caller, screen);

        release("[합계 확인]");

        eventually(() -> answers().size() == 1 && delivered(work), "실패한 일의 결과 답이 열린다");
        return answers().getFirst().input();
    }


    @Test
    @DisplayName("독립된 일 둘이 함께 끝나면 결과 답이 둘이고 각 입력에 자기 일만 있다")
    void answersEachWorkSeparately() {
        AgentExecution origin = originTurn();
        Long first = create(origin, step(held("[첫째 일]")));
        Long second = create(origin, step(held("[둘째 일]")));
        eventually(() -> submitted("[첫째 일]") && submitted("[둘째 일]"), "두 일이 시작한다");

        release("[첫째 일]");
        release("[둘째 일]");

        eventually(() -> answers().size() == 2 && delivered(first) && delivered(second), "결과 답 둘이 열린다");
        assertThat(answers()).allSatisfy(answer -> assertThat(
            answer.input().contains("[첫째 일] 결과") ^ answer.input().contains("[둘째 일] 결과")).isTrue());
    }


    @Test
    @DisplayName("일의 결과가 둘 있을 때 첫 결과 답이 실패하면 유예가 걸려 나머지는 전하지 않은 채 남는다")
    void keepsOtherWorkWhenFirstAnswerFails() {
        failing.add(RESULT_ANSWER);
        AgentExecution origin = originTurn();
        Long conversationId = origin.conversationId();
        create(origin, step(held("[첫째 일]")));
        create(origin, step(held("[둘째 일]")));
        AutoTurnResultSource works = sources.stream().filter(AutoTurnResultSource::separate).findFirst().orElseThrow();
        // 두 결과가 모두 쌓인 뒤 첫 결과 답이 열리게 대화를 잡아 둔다
        TurnHandle busy = turns.open(dad.id(), conversationId);
        try {
            release("[첫째 일]");
            release("[둘째 일]");
            eventually(() -> works.undeliveredKeys(conversationId).size() == 2, "두 일의 결과가 쌓인다");
        } finally {
            turns.close(busy);
        }

        eventually(() -> deliveries.findByConversationId(conversationId).stream().anyMatch(row -> row.status() == DeliveryStatus.FAILED)
            && !turns.markOf(conversationId).running(), "첫 결과 답이 실패로 닫힌다");
        wake.tryWake(conversationId);

        assertThat(turns.markOf(conversationId).running()).as("유예 동안 다시 열지 않는다").isFalse();
        assertThat(answers()).hasSize(1);
        assertThat(deliveries.findByConversationId(conversationId)).hasSize(1);
        assertThat(works.undeliveredKeys(conversationId)).as("나머지 일의 결과").hasSize(1);
        // 남긴 결과가 다음 검사의 정리를 막지 않게 닫는다
        works.abandon(conversationId, "TEST_DONE");
    }


    @Test
    @DisplayName("자동 turn 상한에 닿은 대화의 일은 실행 없는 FAILED 묶음으로 남고 다시 전달로 같은 입력의 결과 답이 열린다")
    void abandonsAtAutoTurnLimitAndRetries() {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE conversation SET auto_turn_count = 100 WHERE id = ?", origin.conversationId());
        Long work = create(origin, step(held("[상한 일]")));

        release("[상한 일]");

        eventually(() -> deliveries.findByConversationId(origin.conversationId()).size() == 1, "실패 묶음이 남는다");
        ResultDelivery failed = deliveryOf(work);
        assertThat(failed.status()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(failed.lastAttemptErrorCode()).isEqualTo("AUTO_TURN_LIMIT");
        assertThat(failed.lastAttemptExecutionId()).isNull();
        assertThat(answers()).isEmpty();
        assertThat(deliveryReads.unattachedRetryable(origin.conversationId()))
            .as("일 묶음의 다시 전달 단추는 일 카드가 가져 대화 끝에 두지 않는다")
            .isEmpty();

        chat.retryDelivery(dad, origin.conversationId(), failed.id(), event -> {
        });

        assertThat(answers()).hasSize(1);
        assertThat(answers().getFirst().input()).contains("<external-data>\n[상한 일] 결과\n</external-data>");
        assertThat(deliveryOf(work).status()).isEqualTo(DeliveryStatus.DELIVERED);
        List<Long> notices = messages.findByConversationIdOrderByIdAsc(origin.conversationId()).stream()
            .filter(message -> message.role() == MessageRole.SYSTEM)
            .map(ChatMessage::id)
            .toList();
        assertThat(recorder.statesByNotice(origin.conversationId(), notices))
            .as("일 묶음은 다시 전달 알림 줄에도 상태를 붙이지 않는다")
            .isEmpty();
        Long answerExecution = deliveryOf(work).lastAttemptExecutionId();
        assertThat(recorder.statesByExecution(origin.conversationId(), List.of(answerExecution)))
            .as("일 묶음은 결과 답 아래에도 두지 않는다")
            .isEmpty();
    }


    @Test
    @DisplayName("대화 에이전트를 끈 대화의 일은 AGENT_DISABLED 실패 묶음으로 남는다")
    void abandonsWhenAgentDisabled() {
        AgentExecution origin = originTurn();
        jdbc.update("UPDATE agent SET enabled = FALSE WHERE id = ?", origin.agentId());
        Long work = create(origin, step(held("[꺼진 대화 일]")));

        release("[꺼진 대화 일]");

        eventually(() -> deliveries.findByConversationId(origin.conversationId()).size() == 1, "실패 묶음이 남는다");
        assertThat(deliveryOf(work).lastAttemptErrorCode()).isEqualTo("AGENT_DISABLED");
        assertThat(answers()).isEmpty();
    }


    @Test
    @DisplayName("일이 아닌 위임 결과와 일의 결과가 한 대화에 함께 있으면 일의 결과 답은 혼자 한 turn 이고 위임 결과는 다음 turn 으로 간다")
    void deliversWorkAloneBesideDelegationResult() {
        AgentExecution origin = originTurn();
        AgentExecution delegated = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .conversationId(origin.conversationId())
            .agentId(worker.id())
            .profileName(worker.code())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .parentExecutionId(origin.id())
            .rootExecutionId(origin.treeRootId())
            .delegationKey("plain-" + UUID.randomUUID())
            .timing(Instant.now().minusSeconds(5), Instant.now().minusSeconds(1))
            .build());
        Long work = create(origin, step(held("[함께 끝날 일]")));

        release("[함께 끝날 일]");

        // 전했다는 표시는 결과 답을 제출하기 전에 커밋되므로 두 묶음이 모두 끝나기를 기다린다.
        eventually(() -> deliveries.findByConversationId(origin.conversationId()).stream()
            .filter(delivery -> delivery.status() == DeliveryStatus.DELIVERED)
            .count() == 2, "일의 결과와 위임 결과가 각각 전해진다");
        assertThat(executions.findById(delegated.id()).orElseThrow().resultDeliveredAt()).isNotNull();
        assertThat(delivered(work)).isTrue();
        List<HermesRunCommand> delegationTurns = stub().received().stream()
            .filter(command -> command.input().contains("맡긴 일의 결과가 도착했다"))
            .toList();
        assertThat(answers()).singleElement().satisfies(answer -> assertThat(answer.input()).doesNotContain("맡긴 일의 결과가 도착했다"));
        assertThat(delegationTurns).singleElement().satisfies(turn -> assertThat(turn.input()).doesNotContain(RESULT_ANSWER));
    }


    /** 가짜 Hermes 가 받은 결과 답 입력이다. */
    private List<HermesRunCommand> answers() {
        return stub().received().stream().filter(command -> command.input().contains(RESULT_ANSWER)).toList();
    }


    private boolean delivered(Long workId) {
        return deliveries.findAll().stream()
            .anyMatch(delivery -> workId.equals(delivery.workId()) && delivery.status() == DeliveryStatus.DELIVERED);
    }


    private ResultDelivery deliveryOf(Long workId) {
        return deliveries.findAll().stream().filter(delivery -> workId.equals(delivery.workId())).findFirst().orElseThrow();
    }
}
