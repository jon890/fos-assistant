package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.work.application.WorkPlanDrafts;
import com.bifos.assistant.orchestration.work.application.dto.PlanDraft;
import com.bifos.assistant.orchestration.work.application.dto.PlanStep;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.tree.application.PurchaseRequests;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BackendIntegrationTest
class PurchaseRequestsTest extends SubtaskTestSupport {
    @Autowired
    WorkPlanDrafts drafts;
    @Autowired
    PurchaseRequests requests;
    @Autowired
    PurchaseOrigins origins;


    @AfterEach
    void closePlans() {
        jdbc.update("UPDATE delegated_subtask SET status = 'UNSTARTED', work_finished_at = CURRENT_TIMESTAMP WHERE status = 'PLANNED'");
    }


    @Test
    @DisplayName("전환 전 방식으로 받은 질문에는 구매 권한을 주지 않는다")
    void legacyCannotRegister() {
        var original = originTurn();
        jdbc.update("UPDATE agent_execution SET last_choice = FALSE WHERE id = ?", original.id());
        var legacy = executions.findById(original.id()).orElseThrow();

        assertThat(requests.usesChoice(legacy)).isFalse();
        assertThat(plan(legacy, null, PurchaseScope.BUY).purchaseScope()).isNull();
    }


    @Test
    @DisplayName("원래 질문의 첫 구매 범위만 등록하고, 줄인 범위를 계획을 고쳐 다시 늘리려 하면 거절해 줄인 범위를 그대로 둔다")
    void cannotExpand() {
        var next = choice();
        var saved = plan(next, null, PurchaseScope.BUY);
        assertThat(saved.purchaseQuestionId()).isNotNull().isEqualTo(next.questionMessageId());
        assertThat(saved.purchaseScope()).isEqualTo(PurchaseScope.BUY);
        assertThat(plan(next, null, PurchaseScope.BUY).purchaseScope()).isNull();
        assertThat(plan(next, saved.workId(), PurchaseScope.PREPARE).purchaseScope()).isEqualTo(PurchaseScope.PREPARE);
        assertThat(save(next, saved.workId(), PurchaseScope.BUY).refusal()).as("줄인 범위를 다시 늘리는 고침").isEqualTo(Refusal.PURCHASE_NOT_REPLACEABLE);
        assertThat(row(saved.workId(), 0).purchaseScope()).as("거절한 뒤에도 줄인 범위 그대로다").isEqualTo(PurchaseScope.PREPARE);
        assertThat(plan(next, saved.workId(), null).purchaseScope()).isEqualTo(PurchaseScope.LOOKUP);
    }


    @Test
    @DisplayName("예약과 먼저 살펴보기처럼 사람이 없는 실행은 질문이 연결돼 있어도 구매 범위를 얻지 못한다")
    void unattendedCannotRegister() {
        var origin = choice();
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", origin.id());
        var unattended = executions.findById(origin.id()).orElseThrow();
        assertThat(unattended.questionMessageId()).isNotNull();
        assertThat(unattended.unattended()).isTrue();

        var registered = store.locked(dad.id(), now -> requests.register(dad.id(), unattended.conversationId(), unattended.id()));

        assertThat(registered).isEmpty();
        assertThat(executions.findById(origin.id()).orElseThrow().purchaseRegistered()).isFalse();
    }


    @Test
    @DisplayName("남의 대화나 다른 대화의 이름으로는 그 질문의 구매를 등록하지 못한다")
    void othersCannotRegister() {
        var origin = choice();
        var other = users.save(AppUser.of("purchase-other-" + UUID.randomUUID() + "@example.com", "other", 1L, UserRole.MEMBER));

        assertThat(register(other.id(), origin.conversationId(), origin.id())).as("다른 사용자").isEmpty();
        assertThat(register(dad.id(), origin.conversationId() + 1, origin.id())).as("다른 대화").isEmpty();

        assertThat(registered(origin)).isFalse();
        assertThat(register(dad.id(), origin.conversationId(), origin.id())).as("거절한 뒤에도 본인의 질문은 등록된다").contains(origin.questionMessageId());
    }


    @Test
    @DisplayName("다시 시도한 실행과 하위 실행, 같은 질문의 뒤 실행은 구매를 등록하지 못한다")
    void laterExecutionsCannotRegister() {
        var first = choice();
        var retried = choice();
        jdbc.update("UPDATE agent_execution SET retry_of_execution_id = ? WHERE id = ?", first.id(), retried.id());
        var child = choice();
        jdbc.update("UPDATE agent_execution SET parent_execution_id = ? WHERE id = ?", first.id(), child.id());
        var again = choice();
        jdbc.update("UPDATE agent_execution SET question_message_id = ?, conversation_id = ? WHERE id = ?", first.questionMessageId(), first.conversationId(), again.id());

        assertThat(register(retried)).as("다시 시도한 실행").isEmpty();
        assertThat(register(child)).as("하위 실행").isEmpty();
        assertThat(register(executions.findById(again.id()).orElseThrow())).as("같은 질문의 뒤 실행").isEmpty();

        assertThat(List.of(retried, child, again)).noneMatch(this::registered);
    }


    @Test
    @DisplayName("사용자의 질문 없이 결과나 알림만 받아 도는 실행은 구매를 등록하지 못한다")
    void turnWithoutQuestionCannotRegister() {
        var origin = choice();
        jdbc.update("UPDATE agent_execution SET question_message_id = NULL WHERE id = ?", origin.id());

        assertThat(register(origin)).isEmpty();
        assertThat(registered(origin)).isFalse();
    }


    @Test
    @DisplayName("비서가 쓴 제안 글을 사용자가 눌러 보낸 질문은 서버가 글을 가리지 않고 한 번 등록하며, 결제 승인은 만들지 않는다")
    void proposalQuestionRegistersOnceWithoutPayment() {
        var origin = choice();
        String text = "메일에 온 할인 상품을 사 줘";
        var part = new SentParts.Part(1L, text.length(), Instant.now(), null, ResumeRef.proposal(UUID.randomUUID()));
        var question = messages.saveAndFlush(ChatMessage.fromUser(origin.conversationId(), dad.id(), text, Instant.now()).withSentParts(new SentParts(List.of(part))));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), origin.id());
        Integer before = approvals();

        assertThat(register(origin)).contains(question.id());
        assertThat(register(origin)).as("한 질문에 한 번").isEmpty();
        assertThat(approvals()).as("등록만으로는 승인이나 결제가 생기지 않는다").isEqualTo(before);
    }


    @Test
    @DisplayName("구매로 등록한 일과 그 결과를 받은 답, 그 사이에 움직인 구매만 구매로 보고, 같은 접수 방식의 일반 질문은 구매로 보지 않는다")
    void findsRegisteredPurchaseOnly() {
        var plain = choice();
        assertThat(requests.usesChoice(plain)).isTrue();
        assertThat(origins.registered(plain)).as("일반 질문").isFalse();
        assertThat(origins.received(plain)).isFalse();

        var buying = choice();
        var task = plan(buying, null, PurchaseScope.BUY);
        assertThat(origins.registered(buying)).as("구매를 등록한 질문").isTrue();
        assertThat(origins.registered(plain)).as("다른 질문의 등록은 옮기지 않는다").isFalse();

        var answer = choice();
        jdbc.update("UPDATE agent_execution SET subtask_id = ?, result_received_by_execution_id = ?, result_delivered_at = CURRENT_TIMESTAMP WHERE id = ?",
            task.id(), answer.id(), plain.id());
        assertThat(origins.received(answer)).as("구매 결과를 받은 답").isTrue();
        assertThat(origins.received(buying)).isFalse();

        var moved = row(task.workId(), 0).updatedAt();
        assertThat(origins.workedBetween(answer, moved.minusSeconds(1), moved.plusSeconds(1))).isTrue();
        assertThat(origins.workedBetween(answer, moved.plusSeconds(1), moved.plusSeconds(2))).as("브라우저를 켜기 전의 구매").isFalse();
        assertThat(origins.workedBetween(answer, moved.minusSeconds(2), moved.minusSeconds(1))).as("서버가 다시 뜬 뒤의 구매").isFalse();
    }


    private Optional<Long> register(AgentExecution origin) {
        return register(dad.id(), origin.conversationId(), origin.id());
    }


    private Optional<Long> register(Long userId, Long conversationId, Long originId) {
        return store.locked(userId, now -> requests.register(userId, conversationId, originId));
    }


    private boolean registered(AgentExecution execution) {
        return executions.findById(execution.id()).orElseThrow().purchaseRegistered();
    }


    private Integer approvals() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM connector_action", Integer.class);
    }


    private AgentExecution choice() {
        var origin = originTurn();
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE WHERE id = ?", origin.id());
        return executions.findById(origin.id()).orElseThrow();
    }


    private DelegatedSubtask plan(AgentExecution origin, Long workId, PurchaseScope scope) {
        var saved = save(origin, workId, scope);
        assertThat(saved.accepted()).as("%s", saved).isTrue();
        return row(saved.workId(), 0);
    }


    private WorkCreated save(AgentExecution origin, Long workId, PurchaseScope scope) {
        var step = new PlanStep("shop", "쇼핑", "상품을 찾는다", WORKER, "컵을 찾는다", List.of(), scope);
        return drafts.save(dad, origin, "plan-" + UUID.randomUUID(), new PlanDraft(List.of(step), List.of(), List.of(), workId, null));
    }
}
