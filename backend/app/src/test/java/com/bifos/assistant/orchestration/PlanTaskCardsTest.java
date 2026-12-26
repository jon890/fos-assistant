package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.HistoricalChatMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.FinishedTaskCards;
import com.bifos.assistant.connector.handoff.application.StoppedWorkReads;
import com.bifos.assistant.connector.handoff.application.dto.FinishedTaskCard;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardBundle;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan.Question;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.WorkPlanStarts;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 카드 응답의 일 카드가 시작하지 않은 계획을 상태 {@code PLAN} 과 {@code plan} 칸으로 내고, 완료한 일과 그만둔 일 읽기가 계획 카드를 세지 않는 것을
 * 고정한다(docs/features/agent/plan-preview/design.md 의 「카드 응답」, 「기한」, 「열린 계획」).
 */
@BackendIntegrationTest
class PlanTaskCardsTest extends SubtaskTestSupport {

    @Autowired
    WorkPlanDrafts drafts;

    @Autowired
    WorkPlanStarts starts;

    @Autowired
    WorkDelegations works;

    @Autowired
    DelegatedTaskCards cards;

    @Autowired
    FinishedTaskCards finished;

    @Autowired
    StoppedWorkReads stoppedReads;

    @Autowired
    TestClock clock;


    @BeforeEach
    void fixClock() {
        clock.set(Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }


    /** 남은 계획 줄을 접어 공통 정리가 끝 상태를 기다리다 멈추지 않게 한다. 하위 클래스의 정리가 먼저 돈다. */
    @AfterEach
    void foldLeftPlans() {
        jdbc.update("UPDATE delegated_subtask SET status = 'UNSTARTED', work_finished_at = CURRENT_TIMESTAMP WHERE status = 'PLANNED'");
        clock.reset();
    }


    @Test
    @DisplayName("하위 작업 하나인 계획도 만든 즉시 카드이고, 상태 PLAN 과 단계 순서대로의 이름과 설명, 줄이 아닌 조건 질문을 준다")
    void showsPlanCardRightAway() {
        AgentExecution origin = originTurn();
        Long single = save(origin, "card-1", List.of(step("cart", "[C1]", List.of())), List.of()).workId();
        Long three = save(origin, "card-2", List.of(step("book", "[C3]", List.of("find")), step("find", "[C2]", List.of()),
            step("note", "[C4]", List.of("book"))), List.of(new Question("budget", "예산(1박)", List.of("20만 원까지", "상관없음")))).workId();

        TaskCardView singleCard = card(origin, single);
        TaskCardView threeCard = card(origin, three);

        assertThat(singleCard.state()).as("30초를 기다리지 않는다").isEqualTo(TaskCardState.PLAN);
        assertThat(singleCard.plan().state()).isEqualTo(WorkPlanView.State.PLANNED);
        assertThat(singleCard.plan().expiresAt()).isEqualTo(singleCard.plan().plannedAt().plus(Duration.ofHours(24)));
        assertThat(threeCard.plan().steps()).extracting(WorkPlanView.Step::name).containsExactly("[C2] 이름", "[C3] 이름", "[C4] 이름");
        assertThat(threeCard.plan().steps()).extracting(WorkPlanView.Step::summary).containsExactly("[C2] 를 찾는다", "[C3] 를 찾는다", "[C4] 를 찾는다");
        assertThat(threeCard.plan().steps()).extracting(WorkPlanView.Step::subtaskId)
            .containsExactly(row(three, 0).id(), row(three, 1).id(), row(three, 2).id());
        assertThat(threeCard.plan().questions()).extracting(Question::label).containsExactly("예산(1박)");
        assertThat(threeCard.subtasks()).as("조건 단계는 줄이 아니다").hasSize(3);
        assertThat(threeCard.conditions()).isNull();
        assertThat(threeCard.progress()).isNull();
    }


    @Test
    @DisplayName("자동 시작한 계획의 남은 단계를 고치면 같은 카드에 새 설명을 보이고 끝난 단계의 설명과 실행을 유지한다")
    void refreshesDescriptionsOfRewrittenSteps() {
        AgentExecution origin = originTurn();
        String key = "revise-card";
        String count = held("[집계]");
        String oldCompare = held("[비교]");
        String revisedCompare = "일요일 참석 인원만 정리한다";
        String revisedNotice = "일요일 오전 10시 안내문을 쓴다";
        WorkCreated before = save(origin, key, List.of(step("count", count, List.of()), step("compare", oldCompare, List.of("count")),
            step("notice", "[추천]", List.of("compare"))), List.of());
        Long workId = before.workId();
        Long compareId = before.subtaskIds().get(1);
        Long noticeId = before.subtaskIds().get(2);
        assertThat(starts.automatic(dad, origin.conversationId(), workId, key + ":0")).isTrue();
        release(count);
        eventually(() -> row(workId, 0).status() == SubtaskStatus.SUCCEEDED && submitted(oldCompare), "집계가 끝나고 비교가 시작된다");
        Long completedExecution = row(workId, 0).currentExecutionId();
        held(revisedCompare);

        WorkCreated edited = works.create(dad, origin, "revise-card-edit", List.of(
            new WorkStep("compare", "일요일 집계", WORKER, revisedCompare + "\n지난 집계 값을 쓴다", List.of(), List.of(before.subtaskIds().getFirst()), compareId),
            new WorkStep("notice", "안내문", WORKER, revisedNotice, List.of("compare"), List.of(), noticeId)),
            workId, null, Map.of(WORKER, "첨부 파일 서버 안내\n"));

        assertThat(edited.accepted()).as("결과: %s", edited).isTrue();
        assertThat(edited.workId()).isEqualTo(workId);
        TaskCardView card = card(origin, workId);
        assertThat(card.plan().state()).isEqualTo(WorkPlanView.State.STARTED);
        assertThat(card.plan().steps()).extracting(WorkPlanView.Step::subtaskId).containsExactlyElementsOf(before.subtaskIds());
        assertThat(card.plan().steps()).extracting(WorkPlanView.Step::name).containsExactly(count + " 이름", "일요일 집계", "안내문");
        assertThat(card.plan().steps()).extracting(WorkPlanView.Step::summary)
            .containsExactly(count + " 를 찾는다", revisedCompare, revisedNotice);
        assertThat(row(workId, 0).status()).isEqualTo(SubtaskStatus.SUCCEEDED);
        assertThat(row(workId, 0).currentExecutionId()).isEqualTo(completedExecution);
    }


    @Test
    @DisplayName("24시간이 지나면 훑기 전에도 EXPIRED 이고 훑기 뒤에는 UNSTARTED 로 접힌 계획 카드다")
    void expiresPlanCard() {
        AgentExecution origin = originTurn();
        Long workId = save(origin, "expire-1", List.of(step("a", "[X1]", List.of())), List.of()).workId();

        clock.advance(Duration.ofHours(25));
        TaskCardView expired = card(origin, workId);
        scheduler.sweepOnce();
        TaskCardView folded = card(origin, workId);

        assertThat(expired.state()).isEqualTo(TaskCardState.PLAN);
        assertThat(expired.plan().state()).isEqualTo(WorkPlanView.State.EXPIRED);
        assertThat(folded.state()).isEqualTo(TaskCardState.PLAN);
        assertThat(folded.plan().state()).isEqualTo(WorkPlanView.State.UNSTARTED);
    }


    @Test
    @DisplayName("계획을 만든 답을 다시 만들어도 카드는 계획을 그대로 준다. 읽기 전용으로 그릴지는 화면이 정한다")
    void regeneratedAnswerKeepsPlanCard() {
        AgentExecution origin = originTurn();
        Long workId = save(origin, "regen-1", List.of(step("a", "[R1]", List.of())), List.of()).workId();
        ChatMessage answer = messages.findByConversationIdAndExecutionIdInAndRoleOrderByIdAsc(origin.conversationId(), List.of(origin.id()),
            MessageRole.ASSISTANT).getFirst();
        messages.saveAndFlush(HistoricalChatMessages.regeneratedAnswer(origin.conversationId(), "다시 만든 답", null, answer.id(), clock.instant()));

        TaskCardView card = card(origin, workId);

        assertThat(card.state()).isEqualTo(TaskCardState.PLAN);
        assertThat(card.plan().state()).isEqualTo(WorkPlanView.State.PLANNED);
    }


    @Test
    @DisplayName("열린 계획과 접힌 계획 모두 완료한 일 목록과 그만둔 일 읽기에 들지 않는다")
    void consumersSkipPlanCards() {
        AgentExecution origin = originTurn();
        Long open = save(origin, "skip-1", List.of(step("a", "[K1]", List.of())), List.of()).workId();
        Long folded = save(origin, "skip-2", List.of(step("a", "[K2]", List.of())), List.of()).workId();
        scheduler.stopWork(dad.id(), origin.conversationId(), folded);

        List<FinishedTaskCard> finishedCards = finished.between(dad, clock.instant().minus(Duration.ofDays(1)),
            clock.instant().plus(Duration.ofDays(1)), List.of(origin.conversationId()));
        List<TaskCardBundle> bundles = stoppedReads.bundles(dad, origin.conversationId());

        assertThat(card(origin, folded).plan().state()).isEqualTo(WorkPlanView.State.UNSTARTED);
        assertThat(finishedCards).extracting(FinishedTaskCard::workId).doesNotContain(open, folded);
        assertThat(bundles).extracting(bundle -> bundle.view().workId()).doesNotContain(open, folded);
    }


    private TaskCardView card(AgentExecution origin, Long workId) {
        return cards.cards(dad, origin.conversationId()).cards().stream()
            .filter(card -> workId.equals(card.workId()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("계획 카드가 없다 workId=" + workId));
    }


    private WorkCreated save(AgentExecution origin, String key, List<PlanStep> steps,
        List<Question> questions) {
        WorkCreated created = drafts.save(dad, origin, key, new PlanDraft(steps, questions, List.of(), null, null));
        assertThat(created.accepted()).as("결과: %s", created).isTrue();
        return created;
    }


    private static PlanStep step(String key, String mark, List<String> after) {
        return new PlanStep(key, mark + " 이름", mark + " 를 찾는다", WORKER, mark + " 를 한다", after);
    }
}
