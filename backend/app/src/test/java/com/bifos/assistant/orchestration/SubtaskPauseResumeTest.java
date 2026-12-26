package com.bifos.assistant.orchestration;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.approval.application.ConnectorActionResultSource;
import com.bifos.assistant.connector.approval.application.ConnectorApprovalResume;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 하위 작업의 멈춤과 조용한 이어 가기를 본다(docs/features/agent/multi-task-card/design.md 의 「멈춤과 조용한 이어 가기」, 스펙 REQ5).
 *
 * <p>넘기기와 승인 줄은 판정 경로가 남기는 모양으로 직접 넣고, 닫기와 승인 끝은 실제 서비스나 그 사건으로 낸다. 하위 작업 자리를 하나로 줄여 멈춘 줄이 자리를
 * 비우는지 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=1"})
class SubtaskPauseResumeTest extends SubtaskTestSupport {

    private static final String LOGIN_DONE = HandoffNeed.LOGIN.done();

    @Autowired
    SubtaskWaits waits;
    @Autowired
    HandoffButtons buttons;
    @Autowired
    ConnectorHandoffs handoffs;

    @Autowired
    ConnectorHandoffRepository connectorHandoffs;

    @Autowired
    ConnectorApprovalResume approvalResumes;

    @Autowired
    ConnectorActionResultSource resultSource;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    DelegatedTaskCards cards;

    @Autowired
    WorkViews views;


    @Test
    @DisplayName("로그인 대기 중 목표 미달 보고는 이어 간 실행을 실패로 만들지 않고, 다 했어요로 닫으면 RESUMED 이고 같은 session 에 로그인 끝 글로 다시 실행하며 대화 메시지는 그대로이고 사람 차례가 된 시각은 남는다")
    void pausesOnOpenLoginAndResumesSilently() {
        AgentExecution origin = originTurn();
        String mark = held("로그인작업");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        SubtaskReport waiting = new SubtaskReport(null, null, "로그인 전이라 아직 등록하지 못했어요", List.of(),
            null, null, null, null, false, false);
        assertThat(views.recordReport(dad.id(), running.currentExecutionId(), waiting).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
        long messagesBefore = messages.count();

        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "열린 넘기기를 남긴 하위 작업이 멈춘다");
        assertThat(row(workId, 0).pausedAt()).isNotNull();
        assertThat(waits.waitingOn(running.id())).as("비서가 무엇을 기다리는지 사용자에게 알릴 수 있다").containsExactly("로그인 화면이 떴어요");
        // 사람 손을 기다리며 멈춘 시각이 카드를 맨 아래로 옮길 기준이다(work-in-view 설계 "인터페이스와 데이터")
        assertThat(row(workId, 0).movedAt()).isEqualTo(row(workId, 0).pausedAt());
        var movedAt = row(workId, 0).movedAt();

        loggedIn(handoff);
        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "같은 하위 작업이 다시 실행해 끝난다");
        // 사람 차례가 끝나 이어 가도 기준 시각은 남아 카드가 옮겨 온 자리에 있다(spec DECISION5)
        assertThat(row(workId, 0).movedAt()).isEqualTo(movedAt);
        List<HermesRunCommand> runs = subtaskRuns(running);
        assertThat(runs).hasSize(2);
        assertThat(runs.get(1).input()).isEqualTo(LOGIN_DONE);
        assertThat(runs).extracting(HermesRunCommand::sessionId).containsOnly(running.runtimeSessionId());
        assertThat(messages.count()).isEqualTo(messagesBefore);
    }


    @Test
    @DisplayName("앞 단계가 로그인을 기다리는 동안 뒤 단계는 시작하지 않고, 로그인을 마치면 앞 단계를 이어서 끝낸 뒤에 뒤 단계를 시작한다")
    void laterStepWaitsUntilEarlierStepFinishesAfterLogin() {
        AgentExecution origin = originTurn();
        String booking = held("예매단계");
        Long workId = create(origin, step(booking), step("가계부단계", 0));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        String resumed = held("로그인을 마쳤어요");

        release(booking);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "앞 단계가 로그인을 기다린다");
        scheduler.sweepOnce();
        assertThat(row(workId, 1).status()).as("로그인을 기다리는 동안의 뒤 단계").isEqualTo(SubtaskStatus.WAITING);

        loggedIn(handoff);
        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);
        eventually(() -> subtaskRuns(running).size() == 2, "로그인 뒤 앞 단계가 이어 간다");
        scheduler.sweepOnce();
        assertThat(row(workId, 1).status()).as("앞 단계가 이어 가는 동안의 뒤 단계").isEqualTo(SubtaskStatus.WAITING);
        assertThat(submitted("가계부단계")).isFalse();

        release(resumed);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "앞 단계가 끝난 뒤에 뒤 단계가 돈다");
        assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("맡긴 답 뒤에 대화가 이어진 뒤 사람 손을 기다리며 멈추면 카드 응답이 그 시각과 그때의 마지막 메시지를 주고, 이어 가 끝나도 그 자리를 준다")
    void pausedCardPointsBelowLatestMessage() {
        AgentExecution origin = originTurn();
        String mark = held("옮길카드");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        eventually(() -> messages.findByConversationIdOrderByIdAsc(origin.conversationId()).stream()
            .anyMatch(message -> origin.id().equals(message.executionId())), "맡긴 답이 저장된다");
        var later = chat.send(dad, origin.conversationId(), "그 사이 다른 질문", CHIEF);
        eventually(() -> messages.findByConversationIdOrderByIdAsc(origin.conversationId()).stream()
            .anyMatch(message -> later.executionId().equals(message.executionId())), "뒤 질문의 답이 저장된다");
        Long lastMessage = messages.findByConversationIdOrderByIdAsc(origin.conversationId()).getLast().id();

        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "열린 넘기기를 남긴 하위 작업이 멈춘다");
        var paused = cards.work(dad, origin.conversationId(), workId).orElseThrow();
        assertThat(paused.movedAt()).isEqualTo(row(workId, 0).movedAt());
        assertThat(paused.movedAfterMessageId()).isEqualTo(lastMessage);
        assertThat(cards.cards(dad, origin.conversationId()).cards()).filteredOn(card -> workId.equals(card.workId()))
            .singleElement().satisfies(card -> assertThat(card.movedAfterMessageId()).isEqualTo(lastMessage));

        loggedIn(handoff);
        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "이어 가 끝난다");
        assertThat(cards.work(dad, origin.conversationId(), workId).orElseThrow().movedAfterMessageId()).isEqualTo(lastMessage);
    }


    @Test
    @DisplayName("멈추기 전에 남긴 보고가 멈춘 카드 줄에 보이고, 로그인을 마쳐 이어서 돌면 보이지 않으며, 새 실행의 보고가 오면 그것이 보인다. 옛 실행으로 부른 보고는 받지 않는다")
    void reportSurvivesPauseAndResumedRunReplacesIt() {
        AgentExecution origin = originTurn();
        String mark = held("보고멈춤");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        Long firstRun = running.currentExecutionId();
        assertThat(views.recordReport(dad.id(), firstRun, summaryOnly("로그인을 기다려요")).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
        UUID handoff = insertAction(firstRun, origin.conversationId(), null, "LOGIN", null, null);
        String resumed = held("로그인을 마쳤어요");

        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "열린 넘기기를 남긴 하위 작업이 멈춘다");
        assertThat(cards.work(dad, origin.conversationId(), workId)).hasValueSatisfying(card -> assertThat(card.subtasks().getFirst().report().summary()).isEqualTo("로그인을 기다려요"));

        loggedIn(handoff);
        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);
        eventually(() -> {
            DelegatedSubtask line = row(workId, 0);
            return line.status() == SubtaskStatus.RUNNING && line.currentExecutionId() != null && !line.currentExecutionId().equals(firstRun);
        }, "이어 간 새 실행이 돈다");
        Long secondRun = row(workId, 0).currentExecutionId();
        assertThat(cards.work(dad, origin.conversationId(), workId)).hasValueSatisfying(card -> assertThat(card.subtasks().getFirst().report())
            .as("로그인을 마쳤는데 로그인 대기 보고가 지금 상태처럼 보이면 안 된다").isNull());
        assertThat(row(workId, 0).reportText()).as("저장한 보고는 지우지 않는다").isNotNull();

        assertThat(views.recordReport(dad.id(), firstRun, summaryOnly("옛 실행의 보고")).kind()).isEqualTo(ReportOutcome.Kind.NOT_SUBTASK);
        assertThat(views.recordReport(dad.id(), secondRun, summaryOnly("저장까지 마쳤어요")).kind()).isEqualTo(ReportOutcome.Kind.SAVED);
        assertThat(views.of(dad.id(), origin.conversationId())).singleElement()
            .satisfies(line -> assertThat(line.report().summary()).isEqualTo("저장까지 마쳤어요"));
        release(resumed);
    }


    @Test
    @DisplayName("실행이 도는 동안 사람이 로그인을 마치면 실행 끝에 끝남이 아니라 다시 실행하고, 같은 기다림은 두 번 넘어가지 않는다")
    void closedDuringRunResumesOnce() {
        AgentExecution origin = originTurn();
        String mark = held("먼저닫힘");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", Instant.now(), "DONE");

        release(mark);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "다시 실행한 뒤 끝난다");
        List<HermesRunCommand> runs = subtaskRuns(running);
        assertThat(runs).hasSize(2);
        assertThat(runs.get(1).input()).isEqualTo(LOGIN_DONE);
    }


    @Test
    @DisplayName("맡긴 일의 로그인 카드를 확인하지 못한 채 이어서 하기로 닫으면 로그인을 마쳤다고 하지 않고 화면을 먼저 확인하라는 글로 다시 실행한다")
    void unconfirmedLoginResumesWithCheckFirstText() {
        AgentExecution origin = originTurn();
        String mark = held("확인못한로그인");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다리며 멈춘다");

        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE_UNCONFIRMED)).isEqualTo(HandoffCloseResult.RESUMED);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "같은 하위 작업이 다시 실행해 끝난다");
        assertThat(subtaskRuns(running).get(1).input()).contains("로그인됐는지 확인하지 못했어요", "화면을 먼저 확인").doesNotContain(LOGIN_DONE);
    }


    @Test
    @DisplayName("사이트가 막은 맡긴 일의 로그인 카드를 확인하지 못한 채 이어서 하기로 닫으면 다시 로그인하지 말고 멈춘 까닭을 알리라는 글로 다시 실행한다")
    void blockedLoginResumesWithoutAskingToLoginAgain() {
        AgentExecution origin = originTurn();
        String mark = held("막힌로그인");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        jdbc.update("UPDATE connector_action SET login_dispatch = 'BLOCKED' WHERE public_id = ?", bytes(handoff));
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다리며 멈춘다");

        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE_UNCONFIRMED)).isEqualTo(HandoffCloseResult.RESUMED);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "같은 하위 작업이 다시 실행해 끝난다");
        assertThat(subtaskRuns(running).get(1).input()).contains("같은 사이트에 다시 로그인하거나 로그인을 요청하지 말고", "멈춘 까닭").doesNotContain(LOGIN_DONE);
    }


    @Test
    @DisplayName("맡긴 일의 간편인증 카드를 다 했어요로 닫으면 지금 화면을 다시 읽고 이어 가라는 간편인증 글로 같은 하위 작업을 다시 실행한다")
    void simpleAuthResumesWithItsOwnText() {
        AgentExecution origin = originTurn();
        String mark = held("간편인증작업");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "SIMPLE_AUTH", null, null);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "간편인증을 기다리며 멈춘다");

        assertThat(buttons.close(dad, origin.conversationId(), handoff, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "같은 하위 작업이 다시 실행해 끝난다");
        assertThat(subtaskRuns(running).get(1).input()).isEqualTo(HandoffNeed.SIMPLE_AUTH.done()).contains("지금 화면을 다시 읽고");
    }


    @Test
    @DisplayName("승인을 기다리며 멈춘 하위 작업은 승인이 실행되면 그 결과로 이어 가고, 그 결과는 비서의 자동 turn 원천에 없다")
    void approvalResultResumesWithoutAutoTurn() {
        AgentExecution origin = originTurn();
        String mark = held("승인작업");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID approval = insertAction(running.currentExecutionId(), origin.conversationId(), "PENDING", null, null, null);

        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "승인을 기다리며 멈춘다");

        jdbc.update("UPDATE connector_action SET status = 'SUCCEEDED', decided_at = ?, executed_at = ? WHERE public_id = ?",
            Timestamp.from(Instant.now()), Timestamp.from(Instant.now()), bytes(approval));
        assertThat(resultSource.undelivered(origin.conversationId())).extracting(AutoTurnResult::key).doesNotContain(approval.toString());
        events.publishEvent(new ConnectorActionChanged(origin.conversationId(), approval));

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "승인 결과로 이어 가 끝난다");
        assertThat(subtaskRuns(running)).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT result_delivered_at FROM connector_action WHERE public_id = ?", Timestamp.class,
            bytes(approval))).as("다시 실행 입력에 넣은 결과는 전했다고 적는다").isNotNull();
    }


    @Test
    @DisplayName("승인이 거절되면 다시 시도하지 말고 마무리하라는 글로 이어 간다")
    void rejectedApprovalResumesWithWrapUp() {
        AgentExecution origin = originTurn();
        String mark = held("거절작업");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID approval = insertAction(running.currentExecutionId(), origin.conversationId(), "PENDING", null, null, null);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "승인을 기다리며 멈춘다");

        jdbc.update("UPDATE connector_action SET status = 'REJECTED', decided_at = ? WHERE public_id = ?", Timestamp.from(Instant.now()),
            bytes(approval));
        events.publishEvent(new ConnectorActionChanged(origin.conversationId(), approval));

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "거절 글로 이어 가 끝난다");
        assertThat(subtaskRuns(running).get(1).input()).contains("거절했다").contains("다시 시도하지 말고");
    }


    @Test
    @DisplayName("1분 훑기는 사건을 놓친 멈춘 줄을 다시 실행한다")
    void sweepResumesPausedWhoseEventWasMissed() {
        AgentExecution origin = originTurn();
        String mark = held("놓친사건");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(handoff));
        scheduler.sweepOnce();

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "훑기가 다시 실행해 끝난다");
    }


    @Test
    @DisplayName("approval_resume 은 하위 작업 실행이면 같은 하위 작업의 기다림만, 대화 turn 이면 하위 작업 밖의 기다림만 고른다")
    void approvalResumeStaysInScope() {
        AgentExecution origin = originTurn();
        String mark = held("범위");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID mine = insertWaiting(running.currentExecutionId(), origin.conversationId());
        UUID chats = insertWaiting(origin.id(), origin.conversationId());

        // 테스트에는 남긴 탭이 있던 브라우저가 없어 고른 줄을 끝낸다. 끝난 줄이 고른 줄이다.
        approvalResumes.resume(dad, origin.conversationId(), running.id(), null, false);
        assertThat(status(mine)).isEqualTo("FAILED");
        assertThat(status(chats)).isEqualTo("WAITING");

        approvalResumes.resume(dad, origin.conversationId(), null, null, false);
        assertThat(status(chats)).isEqualTo("FAILED");
        release(mark);
    }


    @Test
    @DisplayName("멈춘 하위 작업은 자리를 비워 기다리던 다른 하위 작업이 시작하고 끝난다")
    void pausedFreesSlot() {
        AgentExecution origin = originTurn();
        String first = held("앞자리");
        Long workId = create(origin, step(first), step("뒷자리"));
        DelegatedSubtask running = runningRow(workId);
        assertThat(row(workId, 1).status()).isEqualTo(SubtaskStatus.WAITING);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);

        release(first);

        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "자리가 비어 뒤 줄이 끝난다");
        assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.PAUSED);
        assertThat(row(workId, 0).workFinishedAt()).isNull();
        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(handoff));
        events.publishEvent(new ConnectorActionChanged(origin.conversationId(), handoff));
        eventually(() -> row(workId, 0).workFinishedAt() != null, "멈춘 줄도 이어 가 일이 마무리된다");
    }


    @Test
    @DisplayName("넘기기와 승인을 함께 기다리면 둘 다 끝나야 다시 실행하고, 두 결과를 한 입력으로 넘긴다")
    void waitsForBothHandoffAndApproval() {
        AgentExecution origin = originTurn();
        String mark = held("둘다");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID handoff = insertAction(running.currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        UUID approval = insertAction(running.currentExecutionId(), origin.conversationId(), "PENDING", null, null, null);
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "멈춘다");

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(handoff));
        events.publishEvent(new ConnectorActionChanged(origin.conversationId(), handoff));
        scheduler.sweepOnce();
        assertThat(row(workId, 0).status()).as("승인이 남아 멈춘 채다").isEqualTo(SubtaskStatus.PAUSED);

        jdbc.update("UPDATE connector_action SET status = 'REJECTED', decided_at = ? WHERE public_id = ?", Timestamp.from(Instant.now()),
            bytes(approval));
        events.publishEvent(new ConnectorActionChanged(origin.conversationId(), approval));

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "둘 다 끝나 이어 간다");
        assertThat(subtaskRuns(running).get(1).input()).contains(LOGIN_DONE).contains("거절했다");
    }


    @Test
    @DisplayName("이어 간 실행이 approval_resume 으로 기다림을 풀지 못하면 같은 글로 되풀이하지 않고 멈춘다")
    void unresolvedWaitingApprovalDoesNotLoop() {
        AgentExecution origin = originTurn();
        String mark = held("되풀이");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        insertWaiting(running.currentExecutionId(), origin.conversationId());

        release(mark);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "한 번 이어 간 뒤 멈춘다");
        List<HermesRunCommand> runs = subtaskRuns(running);
        assertThat(runs).hasSize(2);
        assertThat(runs.get(1).input()).contains("approval_resume");
        scheduler.sweepOnce();
        assertThat(subtaskRuns(running)).as("훑기도 다시 실행하지 않는다").hasSize(2);
        jdbc.update("UPDATE connector_action SET status = 'FAILED' WHERE status = 'WAITING'");
        events.publishEvent(new ConnectorActionChanged(origin.conversationId(), UUID.randomUUID()));
        scheduler.sweepOnce();
        eventually(() -> row(workId, 0).status().terminal(), "수명이 끝낸 승인으로 마무리한다");
    }


    @Test
    @DisplayName("승인한 실행이 결제를 넘기면 멈추고, 사람이 결제를 마치면 승인 결과와 결제를 마쳤다는 글을 함께 넘긴다")
    void paymentHandoffOnApprovalPassesBothResults() {
        AgentExecution origin = originTurn();
        String mark = held("결제넘기기");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID approval = insertAction(running.currentExecutionId(), origin.conversationId(), "SUCCEEDED", "PAYMENT", null, null);
        jdbc.update("UPDATE connector_action SET executed_at = ? WHERE public_id = ?", Timestamp.from(Instant.now()), bytes(approval));
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "결제를 기다리며 멈춘다");

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(approval));
        events.publishEvent(new ConnectorActionChanged(origin.conversationId(), approval));

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "이어 가 끝난다");
        assertThat(subtaskRuns(running).get(1).input()).contains("결제를 마쳤어요");
    }


    @Test
    @DisplayName("수명이 끝나 실패한 사람 기다림은 넘기기가 열린 채여도 실패 결과로 이어 가 마무리한다")
    void staleWaitingWithOpenHandoffResumes() {
        AgentExecution origin = originTurn();
        String mark = held("수명끝");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID waiting = insertAction(running.currentExecutionId(), origin.conversationId(), "WAITING", "LOGIN", null, null);
        jdbc.update("UPDATE connector_action SET waiting_since = ?, resume_step = 'product', executed_at = ? WHERE public_id = ?",
            Timestamp.from(Instant.now()), Timestamp.from(Instant.now()), bytes(waiting));
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "로그인을 기다리며 멈춘다");

        // 일정의 endStale 처럼 승인만 실패로 끝내고 넘기기는 열어 둔다
        jdbc.update("UPDATE connector_action SET status = 'FAILED', executed_at = ? WHERE public_id = ?", Timestamp.from(Instant.now()),
            bytes(waiting));
        events.publishEvent(new ConnectorActionChanged(origin.conversationId(), waiting));

        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "실패 결과로 이어 가 끝난다");
        assertThat(subtaskRuns(running).get(1).input())
            .contains("같은 동작을 새 승인으로 바로 다시 시도하지 않는다", "다른 방법이나 다시 할지를 사람이 정해야 하면 ask_user 로 묻는다");
    }


    @Test
    @DisplayName("연결 없이도 이어 갈 수 있다고 보고하면 연결 카드가 할 일에서 사라지고 하위 작업이 멈추지 않으며 뒤 단계도 이어진다")
    void unneededConnectionDoesNotPause() {
        AgentExecution origin = originTurn();
        String mark = held("연결없이작업");
        Long workId = create(origin, step(mark), step("연결뒤단계", 0));
        DelegatedSubtask running = runningRow(workId);
        UUID connection = insertAction(running.currentExecutionId(), origin.conversationId(), null, "CONNECTION", null, null);
        assertThat(waits.of(running.id(), null).human()).isTrue();

        assertThat(views.recordReport(dad.id(), running.currentExecutionId(), summaryOnly("연결 없이 마쳤어요"), true).kind())
            .isEqualTo(ReportOutcome.Kind.SAVED);

        assertThat(outcome(connection)).isEqualTo("NOT_NEEDED");
        assertThat(handoffs.open(dad, origin.conversationId())).as("사용자가 할 일로 남지 않는다").isEmpty();
        release(mark);
        eventually(() -> row(workId, 1).status() == SubtaskStatus.SUCCEEDED, "뒤 단계까지 끝난다");
        assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.SUCCEEDED);
        assertThat(subtaskRuns(running)).as("같은 일을 다시 실행하지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("다시 맡긴 실행이 연결이 필요 없다고 보고하면 보고는 저장하지 않고 그 실행이 띄운 연결 카드만 닫으며, 맡긴 하위 작업의 카드와 로그인 카드는 그대로다")
    void grandchildClosesOnlyItsOwnUnneededConnection() {
        AgentExecution origin = originTurn();
        String mark = held("다시맡긴작업");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        AgentExecution grandchild = grandchildOf(running, origin.conversationId());
        UUID own = insertAction(grandchild.id(), origin.conversationId(), null, "CONNECTION", null, null);
        UUID login = insertAction(grandchild.id(), origin.conversationId(), null, "LOGIN", null, null);
        UUID parents = insertAction(running.currentExecutionId(), origin.conversationId(), null, "CONNECTION", null, null);

        assertThat(views.recordReport(dad.id(), grandchild.id(), summaryOnly("말이 없는 보고"), false).kind())
            .isEqualTo(ReportOutcome.Kind.NOT_SUBTASK);
        assertThat(outcome(own)).as("말이 없으면 닫지 않는다").isNull();

        assertThat(views.recordReport(dad.id(), grandchild.id(), summaryOnly("연결 없이 찾았어요"), true).kind())
            .isEqualTo(ReportOutcome.Kind.CONNECTION_CLOSED);

        assertThat(outcome(own)).isEqualTo("NOT_NEEDED");
        assertThat(outcome(login)).as("로그인 카드는 닫지 않는다").isNull();
        assertThat(outcome(parents)).as("맡긴 하위 작업이 띄운 카드는 닫지 않는다").isNull();
        assertThat(views.report(row(workId, 0))).as("다시 맡긴 실행의 보고는 저장하지 않는다").isEmpty();
        assertThat(views.recordReport(dad.id(), grandchild.id(), summaryOnly("한 번 더"), true).kind())
            .as("닫을 카드가 없으면 거절한다").isEqualTo(ReportOutcome.Kind.NOT_SUBTASK);
        finishHandoffs(origin.conversationId(), List.of(login, parents));
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', finished_at = ? WHERE id = ?", Timestamp.from(Instant.now()), grandchild.id());
        release(mark);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "하위 작업이 끝난다");
    }


    @Test
    @DisplayName("필요 없는 연결 카드를 닫으려고 읽은 뒤 그 카드가 로그인 카드로 바뀌었으면 닫지 않는다")
    void connectionSwitchedToLoginIsNotClosed() {
        AgentExecution origin = originTurn();
        UUID card = insertAction(origin.id(), origin.conversationId(), null, "CONNECTION", null, null);
        ConnectorAction read = connectorHandoffs.findByPublicId(card).orElseThrow();
        jdbc.update("UPDATE connector_action SET handoff_need = 'LOGIN' WHERE public_id = ?", bytes(card));

        assertThat(handoffs.closeUnneededConnection(read)).isFalse();

        assertThat(outcome(card)).as("사람이 할 로그인은 남는다").isNull();
        finishHandoffs(origin.conversationId(), List.of(card));
    }


    @Test
    @DisplayName("맡긴 하위 작업이 결과를 기다리지 않고 먼저 끝나도, 다시 맡긴 실행이 연결이 필요 없다고 보고하면 일이 멈추지 않고 끝난다")
    void grandchildReportAfterParentRunEndsDoesNotPause() {
        AgentExecution origin = originTurn();
        String mark = held("먼저끝난작업");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        AgentExecution grandchild = grandchildOf(running, origin.conversationId());
        UUID connection = insertAction(grandchild.id(), origin.conversationId(), null, "CONNECTION", null, null);
        release(mark);
        eventually(() -> executions.findById(running.currentExecutionId()).orElseThrow().status() == ExecutionStatus.SUCCEEDED,
            "맡긴 하위 작업의 실행이 먼저 끝난다");
        assertThat(row(workId, 0).status()).as("다시 맡긴 실행이 도는 동안은 끝나지 않는다").isEqualTo(SubtaskStatus.RUNNING);

        assertThat(views.recordReport(dad.id(), grandchild.id(), summaryOnly("연결 없이 찾았어요"), true).kind())
            .isEqualTo(ReportOutcome.Kind.CONNECTION_CLOSED);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', finished_at = ? WHERE id = ?", Timestamp.from(Instant.now()), grandchild.id());
        scheduler.sweepOnce();

        assertThat(outcome(connection)).isEqualTo("NOT_NEEDED");
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "멈추지 않고 끝난다");
        assertThat(subtaskRuns(running)).as("같은 일을 다시 실행하지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("연결에 대한 말이 없는 보고면 실행이 성공해도 연결 카드를 기다리며 멈추고 카드가 남는다")
    void neededConnectionStillPauses() {
        AgentExecution origin = originTurn();
        String mark = held("연결필요작업");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        UUID connection = insertAction(running.currentExecutionId(), origin.conversationId(), null, "CONNECTION", null, null);
        assertThat(views.recordReport(dad.id(), running.currentExecutionId(), summaryOnly("연결을 기다려요")).kind()).isEqualTo(ReportOutcome.Kind.SAVED);

        release(mark);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "연결을 기다리며 멈춘다");
        assertThat(outcome(connection)).isNull();
        assertThat(handoffs.open(dad, origin.conversationId())).hasSize(1);
        finishHandoffs(origin.conversationId(), List.of(connection));
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "연결 카드가 닫히면 이어 가 끝난다");
    }


    @Test
    @DisplayName("연결이 필요 없다는 보고는 로그인과 결제 카드, 승인 줄에 걸린 연결 카드를 닫지 않아 하위 작업이 그대로 멈춘다")
    void unneededConnectionKeepsOtherHandoffs() {
        AgentExecution origin = originTurn();
        String mark = held("다른카드작업");
        Long workId = create(origin, step(mark));
        DelegatedSubtask running = runningRow(workId);
        Long run = running.currentExecutionId();
        List<UUID> kept = List.of(insertAction(run, origin.conversationId(), null, "LOGIN", null, null),
            insertAction(run, origin.conversationId(), null, "PAYMENT", null, null),
            insertAction(run, origin.conversationId(), "WAITING", "CONNECTION", null, null));

        views.recordReport(dad.id(), run, summaryOnly("연결은 필요 없어요"), true);
        release(mark);

        eventually(() -> row(workId, 0).status() == SubtaskStatus.PAUSED, "남은 카드를 기다리며 멈춘다");
        assertThat(kept).allSatisfy(id -> assertThat(outcome(id)).isNull());
        jdbc.update("UPDATE connector_action SET status = 'REJECTED' WHERE public_id = ?", bytes(kept.getLast()));
        finishHandoffs(origin.conversationId(), kept);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED, "카드가 모두 닫히면 이어 가 끝난다");
    }


    /** 카드가 닫힌 모양으로 적고 그 사건을 낸다. */
    private void finishHandoffs(Long conversationId, List<UUID> cards) {
        cards.forEach(card -> jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?",
            Timestamp.from(Instant.now()), bytes(card)));
        cards.forEach(card -> events.publishEvent(new ConnectorActionChanged(conversationId, card)));
    }


    /** 하위 작업이 다시 맡긴 도는 실행이다. */
    private AgentExecution grandchildOf(DelegatedSubtask subtask, Long conversationId) {
        AgentExecution grandchild = McpCallSigner.running(executions, dad.id(), conversationId, worker.hermesProfile(), "fos-" + UUID.randomUUID());
        jdbc.update("UPDATE agent_execution SET subtask_id = ?, parent_execution_id = ? WHERE id = ?", subtask.id(), subtask.currentExecutionId(),
            grandchild.id());
        return grandchild;
    }


    private String outcome(UUID actionId) {
        return jdbc.queryForObject("SELECT handoff_outcome FROM connector_action WHERE public_id = ?", String.class, bytes(actionId));
    }


    /** 하위 작업이 시작해 실행 줄이 붙을 때까지 기다린 줄이다. */
    private DelegatedSubtask runningRow(Long workId) {
        eventually(() -> row(workId, 0).currentExecutionId() != null, "하위 작업의 실행 줄이 붙는다");
        return row(workId, 0);
    }


    /** 그 하위 작업의 session 으로 대역 Hermes 에 간 실행이다. */
    private List<HermesRunCommand> subtaskRuns(DelegatedSubtask subtask) {
        return stub().received().stream().filter(command -> subtask.runtimeSessionId().equals(command.sessionId())).toList();
    }


    private String status(UUID actionId) {
        return jdbc.queryForObject("SELECT status FROM connector_action WHERE public_id = ?", String.class, bytes(actionId));
    }


    private UUID insertWaiting(Long executionId, Long conversationId) {
        UUID id = insertAction(executionId, conversationId, "WAITING", "LOGIN", Instant.now(), "DONE");
        jdbc.update("UPDATE connector_action SET waiting_since = ?, resume_step = 'product', executed_at = ? WHERE public_id = ?",
            Timestamp.from(Instant.now()), Timestamp.from(Instant.now()), bytes(id));
        return id;
    }


    private static SubtaskReport summaryOnly(String summary) {
        return new SubtaskReport(null, null, summary, List.of(), null, null, null, null);
    }
}
