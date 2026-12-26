package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.offer.application.LastChoiceOffers;
import com.bifos.assistant.connector.offer.application.ProductOffers;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.mcp.application.port.PurchaseCandidates;
import com.bifos.assistant.orchestration.delegation.application.DelegationRuns;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 고르기 카드와 질문 카드가 함께 열린 하위 작업이 카드에서 고르면 이어 가고, 남은 질문의 답을 잃지 않는지 본다(docs/features/agent/delegated-ask/design.md 의
 * 「고르기 카드와 겹친 질문」, 스펙 REQ9).
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.user-execution.max-running=5", "assistant.delegation.max-running-subtasks=2"})
class DelegatedAskPickTest extends SubtaskTestSupport {

    private static final String UNANSWERED = "아래 질문에는 아직 답하지 않았다";
    private static final String PURCHASE_CONFIRMED = "이 구매의 결제 확인은 카드의 마지막 선택으로 끝났다";
    private static final String ASKED_AFTER_PURCHASE = "답을 받기 전에는 이 구매의 주문도 제출하지 않는다";
    private static final String REPLACED = "아래 질문은 뒤에 새 질문을 올려 답을 받지 못한 채 닫혔다";
    private static final AskContent DESTINATION = question("배송지", "배송지가 다른데 이대로 결제할까요?", "네");
    private static final String ANSWERED = "사람이 질문 카드에 답했다";
    private static final AskContent PROCEED = question("회차", "이 회차로 진행할까요?", "진행");
    private static final AskContent COMPANION = question("동승자", "동승자 이름은 무엇인가요?", "김하나");

    @Autowired
    DelegatedAskOpening askOpening;
    @Autowired
    DelegatedAsks asks;

    @Autowired
    DelegatedAskRepository askRows;

    @Autowired
    DelegatedAskAnswers answers;

    @Autowired
    PurchaseCandidates candidates;

    @Autowired
    ProductOffers offers;

    @Autowired
    LastChoiceOffers lastChoices;

    @Autowired
    SubtaskWaits waits;

    @Autowired
    WorkViews works;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    DelegationRuns delegationRuns;

    private AgentExecution origin;
    private Long workId;


    @AfterEach
    void deleteCards() {
        jdbc.update("DELETE FROM notification WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM product_offer WHERE user_id = ?", dad.id());
    }


    @Test
    @DisplayName("후보 카드와 겹친 질문이 함께 열려 멈춘 일은 후보를 고르면 이어 가고, 이어 가는 실행이 고른 것과 답 없는 질문을 함께 받는다")
    void picksWhileOverlappingQuestionIsOpen() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long askId = open(line, PROCEED);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "고르기를 기다려 멈춘다");

        pick(offer);

        eventually(() -> runs(line).size() == 2, "질문에 답하지 않아도 고른 것으로 이어 간다");
        assertThat(runs(line).get(1).input()).contains("lookupId", offer.toString(), UNANSWERED, "이 회차로 진행할까요?").doesNotContain(ANSWERED);
        assertThat(asks.stateOf(askId)).as("답을 받을 수 있게 열어 둔다").contains(AskState.OPEN);
        stop(line);
    }


    @Test
    @DisplayName("질문을 올린 실행이 끝나기 전에 후보를 고르면 멈추지 않고 바로 이어 간다")
    void picksBeforeRunEnds() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        open(line, PROCEED);
        pick(offer);

        release("1");

        eventually(() -> runs(line).size() == 2, "실행이 끝나면 고른 것으로 이어 간다");
        assertThat(runs(line).get(1).input()).contains("lookupId", UNANSWERED);
        stop(line);
    }


    @Test
    @DisplayName("후보를 고르지 않으면 카드와 관계없는 질문에 답해도 고르기를 기다려 멈춰 있고, 고른 뒤 그 답도 함께 넘어간다")
    void waitsForPick() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long askId = open(line, COMPANION);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");

        answer(askId, "김하나");
        scheduler.sweepOnce();
        assertThat(status()).isEqualTo(SubtaskStatus.PAUSED);
        assertThat(runs(line)).hasSize(1);

        pick(offer);
        eventually(() -> runs(line).size() == 2, "고르면 이어 간다");
        assertThat(runs(line).get(1).input()).contains("lookupId", ANSWERED, "동승자: 김하나").doesNotContain(UNANSWERED);
        stop(line);
    }


    @Test
    @DisplayName("후보를 골라 이어 가는 동안 답한 관계없는 질문은 잃지 않고 그 실행이 끝난 뒤 다음 실행이 받는다")
    void keepsAnswerGivenAfterPick() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long askId = open(line, COMPANION);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        pick(offer);
        eventually(() -> runs(line).size() == 2, "이어 간다");

        answer(askId, "김하나");
        release("2");

        eventually(() -> runs(line).size() == 3, "답을 받아 다시 이어 간다");
        assertThat(runs(line).get(2).input()).contains(ANSWERED, "동승자: 김하나").doesNotContain(UNANSWERED);
        assertThat(unread()).isZero();
        stop(line);
    }


    @Test
    @DisplayName("이어 가는 실행의 입력을 만든 뒤 실행 줄이 생기기 전에 받은 답도 다음 실행이 받는다")
    void keepsAnswerGivenWhileStarting() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long askId = open(line, COMPANION);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        pick(offer);
        eventually(() -> runs(line).size() == 2 && !askId.equals(row(workId, 0).currentExecutionId()), "이어 간다");
        Instant started = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow().startedAt();
        answer(askId, "김하나");
        jdbc.update("UPDATE agent_execution SET ask_answered_at = ? WHERE id = ?", Timestamp.from(started.minusMillis(5)), askId);

        int carried = transactions.execute(status -> askRows.carryAnswers(line.id(), line.runtimeSessionId(), started.minusMillis(10), Instant.now()));
        int earlier = transactions.execute(status -> askRows.carryAnswers(line.id(), "다른 session", started.minusMillis(10), Instant.now()));
        release("2");

        assertThat(carried).isEqualTo(1);
        assertThat(earlier).as("다른 session 의 답은 건드리지 않는다").isZero();
        eventually(() -> runs(line).size() == 3, "답을 받아 다시 이어 간다");
        assertThat(runs(line).get(2).input()).contains("동승자: 김하나");
        stop(line);
    }


    @Test
    @DisplayName("이어 가는 실행이 질문을 다시 올리면 앞 질문은 닫히고 새 질문 하나만 남아 그 답을 기다린다")
    void askingAgainReplacesEarlierQuestion() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long first = open(line, COMPANION);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        pick(offer);
        eventually(() -> runs(line).size() == 2 && !first.equals(row(workId, 0).currentExecutionId()), "이어 간다");
        endPick(offer);

        Long second = open(line, COMPANION);

        assertThat(asks.stateOf(first)).contains(AskState.CLOSED);
        assertThat(asks.stateOf(second)).contains(AskState.OPEN);
        assertThat(asks.views(List.of(first, second), works.of(dad.id(), origin.conversationId()))).extracting(view -> view.askId()).containsExactly(second);
        assertThat(unread()).as("새 질문의 알림만 남는다").isEqualTo(1);
        assertThatThrownBy(() -> answer(first, "김하나"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ASK_CLOSED));
        release("2");
        eventually(() -> status() == SubtaskStatus.PAUSED, "새 질문의 답을 기다려 멈춘다");
        answer(second, "김하나");
        eventually(() -> runs(line).size() == 3, "답으로 이어 간다");
        assertThat(runs(line).get(2).input()).contains("동승자: 김하나").doesNotContain(UNANSWERED);
        stop(line);
    }


    @Test
    @DisplayName("이어 가는 실행이 관계없는 다른 질문만 올려 앞 질문이 닫히면, 다음 실행이 답을 받지 못한 채 닫힌 앞 질문을 함께 받는다")
    void tellsQuestionClosedByDifferentQuestion() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long first = open(line, COMPANION);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        pick(offer);
        eventually(() -> runs(line).size() == 2 && !first.equals(row(workId, 0).currentExecutionId()), "이어 간다");
        assertThat(runs(line).get(1).input()).doesNotContain(REPLACED);
        endPick(offer);
        Long second = open(line, DESTINATION);
        release("2");
        eventually(() -> status() == SubtaskStatus.PAUSED, "새 질문의 답을 기다려 멈춘다");

        answer(second, "네");

        eventually(() -> runs(line).size() == 3, "답으로 이어 간다");
        assertThat(runs(line).get(2).input())
            .contains("배송지: 네", REPLACED, "동승자 이름은 무엇인가요?", "답하지 않은 것을 허락으로 보지 않는다", "답을 받기 전에는 하지 않는다")
            .doesNotContain(UNANSWERED, "- 배송지:");
        stop(line);
    }


    @Test
    @DisplayName("같은 질문을 다시 올린 뒤 질문에 답하지 않고 카드에서만 고르면, 열린 질문과 닫힌 앞 질문을 함께 받고, 다시 올려야 멈춰 그 답을 기다린다")
    void followsOpenQuestionOverClosedOne() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long first = open(line, COMPANION);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        pick(offer);
        eventually(() -> runs(line).size() == 2 && !first.equals(row(workId, 0).currentExecutionId()), "이어 간다");
        endPick(offer);
        UUID next = showCandidates(row(workId, 0));
        Long second = open(line, COMPANION);
        release("2");
        eventually(() -> status() == SubtaskStatus.PAUSED, "새 카드와 질문으로 멈춘다");

        pick(next);

        eventually(() -> runs(line).size() == 3, "고르면 이어 간다");
        assertThat(runs(line).get(2).input())
            .contains(UNANSWERED, REPLACED, "이 질문은 따로 묻지 않고 열린 질문의 안내를 따른다", "서버가 그 답을 기다려 멈추지는 않는다",
                "묻지 않고 끝내면 답을 기다리지 않고 일이 끝난다");
        assertThat(asks.stateOf(second)).contains(AskState.OPEN);
        endPick(next);
        Long third = open(line, COMPANION);
        release("3");
        eventually(() -> status() == SubtaskStatus.PAUSED, "다시 올린 질문의 답을 기다려 멈춘다");
        assertThat(asks.stateOf(second)).contains(AskState.CLOSED);
        answer(third, "김하나");
        eventually(() -> runs(line).size() == 4, "답으로 이어 간다");
        assertThat(runs(line).get(3).input()).contains("동승자: 김하나");
        stop(line);
    }


    @Test
    @DisplayName("구매를 누른 뒤 물은 배송지 질문을 다른 질문이 닫아도, 다음 실행에 배송지 답을 받기 전에는 제출하지 말라고 알린다")
    void closedQuestionKeepsPurchaseGuard() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        choosePurchase(line, offer);
        Long first = open(line, DESTINATION);
        release("1");
        eventually(() -> runs(line).size() == 2 && !first.equals(row(workId, 0).currentExecutionId()), "마지막 선택으로 이어 간다");
        markPurchase();
        Long second = open(line, COMPANION);
        release("2");
        eventually(() -> status() == SubtaskStatus.PAUSED, "새 질문의 답을 기다려 멈춘다");
        markPurchase();

        answer(second, "김하나");

        eventually(() -> runs(line).size() == 3, "답으로 이어 간다");
        assertThat(runs(line).get(2).input())
            .contains("동승자: 김하나", REPLACED, ASKED_AFTER_PURCHASE, "배송지가 다른데 이대로 결제할까요?")
            .doesNotContain(PURCHASE_CONFIRMED);
        stop(line);
    }


    @Test
    @DisplayName("고른 뒤 질문을 다시 올리지 않고 일이 끝나면 지나온 질문이 다시 막지 않고, 카드와 알림에서 빠지며 늦은 답은 거절한다")
    void finishesWithoutAnswer() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long askId = open(line, PROCEED);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        pick(offer);
        eventually(() -> runs(line).size() == 2, "이어 간다");
        endPick(offer);

        release("2");

        eventually(() -> status() == SubtaskStatus.SUCCEEDED, "답 없는 질문이 다시 막지 않고 끝난다");
        assertThat(runs(line)).hasSize(2);
        assertThat(asks.views(List.of(askId), works.of(dad.id(), origin.conversationId()))).isEmpty();
        assertThat(unread()).isZero();
        assertThatThrownBy(() -> answer(askId, "진행"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ASK_CLOSED));
    }


    @ParameterizedTest
    @ValueSource(strings = {"이 금액으로 결제할까요?", "가족에게 메일을 보낼까요?", "예전 예약을 지울까요?"})
    @DisplayName("결제, 보내기, 지우기를 확인하는 질문은 후보를 골라도 답함이나 승인이 되지 않고, 이어 가는 실행에 답 전에는 하지 말라고 알린다")
    void pickDoesNotApproveConfirmation(String text) {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long askId = open(line, question("확인", text, "네"));
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");

        pick(offer);
        eventually(() -> runs(line).size() == 2, "이어 간다");

        assertThat(runs(line).get(1).input())
            .contains(text, "아직 답이 필요한 질문은 같은 호출의 questions 에 함께 넣는다", "답하지 않은 것을 허락으로 보지 않는다", "답을 받기 전에는 하지 않는다", "구매 승인은 카드의 마지막 선택만 받는다")
            .doesNotContain(ANSWERED, "확인: 네", PURCHASE_CONFIRMED);
        assertThat(asks.stateOf(askId)).contains(AskState.OPEN);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agent_execution WHERE id = ? AND ask_answered_at IS NULL", Long.class, askId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE user_id = ? AND status IS NOT NULL", Long.class, dad.id()))
            .as("승인 줄이 생기지 않는다").isZero();
        stop(line);
    }


    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("오른 금액을 수락한 뒤 전송하지 못했거나 인증이 만료돼 서버가 다시 준비시키면, 답 없는 확인 질문이 계속 막고 답한 뒤에 이어 간다")
    void serverResumeKeepsQuestionBlocking(boolean expired) {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        choosePurchase(line, offer);
        AgentExecution caller = executions.findById(line.currentExecutionId()).orElseThrow();
        lastChoices.compare(caller, offer, 4, new LastChoice.Price(19900, 19900));
        offers.confirmPrice(dad, offer, 5, true);
        Long root = submitted(line, offer);
        transactions.executeWithoutResult(status -> {
            if (expired) {
                lastChoices.recover(dad.id(), offer, root, Instant.now(), Instant.now().plusSeconds(600), null);
            } else {
                lastChoices.prepareAgain(dad.id(), offer, root, Instant.now(), false);
            }
        });
        Long askId = open(line, question("확인", "가족에게 메일을 보낼까요?", "네"));

        release("1");

        eventually(() -> status() == SubtaskStatus.PAUSED, "사람이 누르지 않았으므로 질문을 기다려 멈춘다");
        scheduler.sweepOnce();
        assertThat(status()).isEqualTo(SubtaskStatus.PAUSED);
        assertThat(runs(line)).hasSize(1);
        answer(askId, "네");
        eventually(() -> runs(line).size() == 2, "답하면 이어 간다");
        assertThat(runs(line).get(1).input()).contains("사람이 마지막 선택을 마쳤다", "확인: 네").doesNotContain(UNANSWERED);
        stop(line);
    }


    @Test
    @DisplayName("마지막 선택을 마쳐 이어 가는 실행에는 이 구매의 결제 확인이 끝났다고 알리고, 보내기와 지우기, 다른 결제는 답을 기다리게 한다")
    void separatesFinishedPurchaseFromOtherConfirmations() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        open(line, question("확인", "가족에게 메일을 보낼까요?", "네"));
        choosePurchase(line, offer);

        release("1");

        eventually(() -> runs(line).size() == 2, "마지막 선택으로 이어 간다");
        assertThat(runs(line).get(1).input())
            .contains("사람이 마지막 선택을 마쳤다", UNANSWERED, PURCHASE_CONFIRMED, "다른 결제는 답을 받기 전에 하지 않는다", "구매 승인은 카드의 마지막 선택만 받는다")
            .doesNotContain("결제, 보내기, 지우기", ASKED_AFTER_PURCHASE);
        stop(line);
    }


    @Test
    @DisplayName("구매를 누른 뒤 오른 금액과 함께 배송지를 물었는데 금액만 수락하면, 결제 확인이 끝났다고 하지 않고 배송지 답을 받기 전에는 제출하지 말라고 알린다")
    void acceptedPriceDoesNotSettleLaterQuestion() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        choosePurchase(line, offer);
        release("1");
        eventually(() -> runs(line).size() == 2 && !line.currentExecutionId().equals(row(workId, 0).currentExecutionId()), "마지막 선택으로 이어 간다");
        markPurchase();
        AgentExecution caller = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
        lastChoices.compare(caller, offer, 4, new LastChoice.Price(19900, 19900));
        Long askId = open(line, DESTINATION);
        release("2");
        eventually(() -> status() == SubtaskStatus.PAUSED, "금액과 배송지를 기다려 멈춘다");

        offers.confirmPrice(dad, offer, 5, true);

        eventually(() -> runs(line).size() == 3, "금액을 수락해 이어 간다");
        assertThat(runs(line).get(2).input())
            .contains("사람이 마지막 선택을 마쳤다", "19900", UNANSWERED, ASKED_AFTER_PURCHASE, "배송지가 다른데 이대로 결제할까요?")
            .doesNotContain(PURCHASE_CONFIRMED, ANSWERED);
        assertThat(asks.stateOf(askId)).contains(AskState.OPEN);
        stop(line);
    }


    @ParameterizedTest(name = "확인 카드를 띄운 실행이 도는 동안 거절={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("오른 금액을 거절하면 이어 가는 비서에게 결제하지 않고 마치며 다시 묻지 말라고 알리고, 그 실행이 끝나면 더 이어 가지 않는다")
    void declinedPriceEndsPurchase(boolean whileRunning) {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        choosePurchase(line, offer);
        release("1");
        eventually(() -> runs(line).size() == 2 && !line.currentExecutionId().equals(row(workId, 0).currentExecutionId()), "마지막 선택으로 이어 간다");
        markPurchase();
        AgentExecution caller = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
        lastChoices.compare(caller, offer, 4, new LastChoice.Price(19900, 19900));
        answerRaisedPrice(offer, false, whileRunning);

        eventually(() -> runs(line).size() == 3, "거절을 전하려고 이어 간다");
        assertThat(runs(line).get(2).input())
            .contains("사용자가 오른 금액으로 결제하지 않기로 했다. 결제하지 않고 이 구매를 마친다. 같은 금액으로 살지 다시 묻지 않는다.")
            .doesNotContain("멈춘 단계부터 이어서 한다", "사람이 마지막 선택을 마쳤다");
        release("3");
        eventually(() -> status() == SubtaskStatus.SUCCEEDED, "구매를 마친다");
        scheduler.sweepOnce();
        assertThat(runs(line)).hasSize(3);
    }


    @ParameterizedTest(name = "확인 카드를 띄운 실행이 도는 동안 수락={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("오른 금액을 수락하면 확인 카드를 띄운 실행이 끝났든 도는 중이든 수락한 금액으로 한 번만 이어 간다")
    void acceptedPriceResumesOnce(boolean whileRunning) {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        choosePurchase(line, offer);
        release("1");
        eventually(() -> runs(line).size() == 2 && !line.currentExecutionId().equals(row(workId, 0).currentExecutionId()), "마지막 선택으로 이어 간다");
        markPurchase();
        AgentExecution caller = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
        lastChoices.compare(caller, offer, 4, new LastChoice.Price(19900, 19900));
        answerRaisedPrice(offer, true, whileRunning);

        eventually(() -> runs(line).size() == 3, "수락을 전하려고 이어 간다");
        assertThat(runs(line).get(2).input()).contains("사람이 마지막 선택을 마쳤다", "19900").doesNotContain("결제하지 않기로 했다");
        release("3");
        eventually(() -> status() == SubtaskStatus.SUCCEEDED, "구매를 마친다");
        scheduler.sweepOnce();
        assertThat(runs(line)).hasSize(3);
    }


    /** 확인 카드를 띄운 두 번째 실행이 끝나기 앞이나 뒤에 사람이 답한다. */
    private void answerRaisedPrice(UUID offer, boolean accept, boolean whileRunning) {
        if (whileRunning) {
            offers.confirmPrice(dad, offer, 5, accept);
            release("2");
            return;
        }
        release("2");
        eventually(() -> status() == SubtaskStatus.PAUSED, "오른 금액의 확인을 기다려 멈춘다");
        offers.confirmPrice(dad, offer, 5, accept);
    }


    @Test
    @DisplayName("조건을 보고한 실행이 도는 동안 구매를 누르고 그 실행이 뒤이어 질문을 올리면, 결제 확인이 끝났다고 하지 않고 답을 받기 전에는 제출하지 말라고 알린다")
    void purchaseDoesNotSettleQuestionAskedAfterIt() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        choosePurchase(line, offer);
        open(line, DESTINATION);

        release("1");

        eventually(() -> runs(line).size() == 2, "마지막 선택으로 이어 간다");
        assertThat(runs(line).get(1).input())
            .contains("사람이 마지막 선택을 마쳤다", UNANSWERED, ASKED_AFTER_PURCHASE, "배송지가 다른데 이대로 결제할까요?")
            .doesNotContain(PURCHASE_CONFIRMED);
        stop(line);
    }


    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("구매를 누른 뒤 로그인 때문에 한 번 더 이어 가면, 누르기 전 질문은 결제 확인이 끝났다고 알리고 닫힌 결제의 카드면 그렇게 알리지 않는다")
    void keepsPurchaseSettledAfterLogin(boolean closed) {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        open(line, question("결제", "이대로 결제할까요?", "네"));
        choosePurchase(line, offer);
        release("1");
        eventually(() -> runs(line).size() == 2 && !line.currentExecutionId().equals(row(workId, 0).currentExecutionId()), "마지막 선택으로 이어 간다");
        UUID login = insertAction(row(workId, 0).currentExecutionId(), origin.conversationId(), null, "LOGIN", null, null);
        release("2");
        eventually(() -> status() == SubtaskStatus.PAUSED, "로그인을 기다려 멈춘다");
        if (closed) {
            submitted(line, offer);
        }

        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?", Timestamp.from(Instant.now()), bytes(login));
        scheduler.sweepOnce();

        eventually(() -> runs(line).size() == 3, "로그인을 마쳐 이어 간다");
        String input = runs(line).get(2).input();
        assertThat(input).contains(UNANSWERED, "이대로 결제할까요?").doesNotContain("사람이 마지막 선택을 마쳤다", ASKED_AFTER_PURCHASE);
        if (closed) {
            assertThat(input).doesNotContain(PURCHASE_CONFIRMED);
        } else {
            assertThat(input).contains(PURCHASE_CONFIRMED);
        }
        stop(line);
    }


    @Test
    @DisplayName("질문을 다시 올린 실행이 실패하면 앞 질문이 다시 열려 답할 질문이 하나 남고, 읽은 알림은 되살리지 않으며 그 답을 다음 실행이 받는다")
    void failedRepeatReopensEarlierQuestion() {
        failing.add("2");
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long first = open(line, COMPANION);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        pick(offer);
        eventually(() -> runs(line).size() == 2 && !first.equals(row(workId, 0).currentExecutionId()), "이어 간다");
        endPick(offer);
        Long second = open(line, COMPANION);
        assertThat(asks.stateOf(first)).as("도는 동안은 새 질문이 대신한다").contains(AskState.CLOSED);

        release("2");

        eventually(() -> runs(line).size() == 3, "실패한 실행을 다시 한다");
        assertThat(asks.stateOf(first)).contains(AskState.OPEN);
        assertThat(asks.stateOf(second)).contains(AskState.CLOSED);
        assertThat(asks.waiting(dad.id(), origin.conversationId())).extracting(ask -> ask.askId()).containsExactly(first);
        assertThat(asks.views(List.of(first, second), works.of(dad.id(), origin.conversationId())))
            .filteredOn(view -> view.state() == AskState.OPEN).extracting(view -> view.askId()).containsExactly(first);
        assertThat(askRows.existsOpenSince(dad.id(), Instant.EPOCH)).isTrue();
        assertThat(askRows.hasOpenForBrowser(dad.id(), line.id(), origin.id(), Instant.EPOCH)).isTrue();
        assertThat(unread()).as("사용자가 읽은 알림과 구분하지 못하므로 되살리지 않는다").isZero();
        jdbc.update("UPDATE agent_execution SET ask_notified_at = NULL WHERE id IN (?, ?)", first, second);
        assertThat(askRows.pendingNotices(dad.id())).as("아직 알리지 않았으면 앞 질문만 미룬 알림에 든다").containsExactly(first);

        answer(first, "김하나");
        assertThatThrownBy(() -> answer(second, "김하나"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ASK_CLOSED));
        release("3");
        eventually(() -> runs(line).size() == 4, "답을 받아 이어 간다");
        assertThat(runs(line).get(3).input()).contains(ANSWERED, "동승자: 김하나");
        stop(line);
    }


    @Test
    @DisplayName("질문을 다시 올린 실행과 다시 한 실행이 거듭 실패해 일이 끝나면, 앞 질문까지 모두 닫히고 읽지 않은 알림이 남지 않는다")
    void closesAllQuestionsWhenRetryFailsToo() {
        failing.addAll(List.of("2", "3"));
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long first = open(line, COMPANION);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        pick(offer);
        eventually(() -> runs(line).size() == 2 && !first.equals(row(workId, 0).currentExecutionId()), "이어 간다");
        endPick(offer);
        Long second = open(line, COMPANION);
        release("2");
        eventually(() -> runs(line).size() == 3 && !second.equals(row(workId, 0).currentExecutionId()), "다시 한다");
        Long third = open(line, COMPANION);
        assertThat(asks.stateOf(first)).as("다시 한 실행의 새 질문이 대신한다").contains(AskState.CLOSED);

        release("3");

        eventually(() -> status() == SubtaskStatus.FAILED, "상한까지 실패해 끝난다");
        assertThat(List.of(first, second, third)).allSatisfy(id -> assertThat(asks.stateOf(id)).contains(AskState.CLOSED));
        assertThat(asks.waiting(dad.id(), origin.conversationId())).isEmpty();
        assertThat(unread()).isZero();
        assertThatThrownBy(() -> answer(first, "김하나"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ASK_CLOSED));
    }


    @Test
    @DisplayName("이미 답한 앞 질문은 질문을 다시 올린 실행이 실패해도 다시 열리지 않고, 그 답을 다음 실행이 받는다")
    void answeredQuestionStaysAnsweredWhenRepeatFails() {
        failing.add("2");
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long first = open(line, COMPANION);
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        pick(offer);
        eventually(() -> runs(line).size() == 2 && !first.equals(row(workId, 0).currentExecutionId()), "이어 간다");
        endPick(offer);
        answer(first, "김하나");
        Long second = open(line, PROCEED);

        release("2");

        eventually(() -> runs(line).size() == 3, "다시 한다");
        assertThat(asks.stateOf(first)).contains(AskState.ANSWERED);
        assertThat(asks.stateOf(second)).contains(AskState.CLOSED);
        assertThat(asks.waiting(dad.id(), origin.conversationId())).isEmpty();
        assertThat(runs(line).get(2).input()).contains(ANSWERED, "동승자: 김하나").doesNotContain(UNANSWERED);
        assertThat(unread()).isZero();
        stop(line);
    }


    @Test
    @DisplayName("후보를 골랐지만 맡을 에이전트를 쓸 수 없어 실행을 시작하지 못하고 끝나면, 닫힌 질문의 알림도 읽음이 된다")
    void resolvesNoticeWhenRunCannotStart() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long askId = open(line, COMPANION);
        pick(offer);
        assertThat(unread()).isEqualTo(1);
        jdbc.update("UPDATE agent SET enabled = FALSE WHERE id = ?", worker.id());

        release("1");

        eventually(() -> status() == SubtaskStatus.FAILED, "실행을 시작하지 못하고 끝난다");
        assertThat(runs(line)).hasSize(1);
        assertThat(asks.stateOf(askId)).contains(AskState.CLOSED);
        assertThat(unread()).isZero();
    }


    @Test
    @DisplayName("후보를 골라 지나온 질문은 열려 있어도 줄이 답을 기다리는 것으로 세지 않고, 이어 간 실행이 새로 올린 질문은 센다")
    void passedQuestionIsNotAsking() {
        DelegatedSubtask line = startPurchase();
        UUID offer = showCandidates(line);
        Long first = open(line, COMPANION);
        assertThat(asks.asking(List.of(row(workId, 0)))).as("도는 실행이 올린 질문").isTrue();
        release("1");
        eventually(() -> status() == SubtaskStatus.PAUSED, "멈춘다");
        assertThat(asks.asking(List.of(row(workId, 0)))).as("멈춰 답을 기다리는 질문").isTrue();

        pick(offer);
        eventually(() -> runs(line).size() == 2 && !first.equals(row(workId, 0).currentExecutionId()), "이어 간다");

        assertThat(asks.stateOf(first)).contains(AskState.OPEN);
        assertThat(asks.asking(List.of(row(workId, 0)))).as("지나온 질문").isFalse();
        assertThat(waitingLine()).as("지나온 질문의 이름은 기다리는 것으로 알리지 않는다").doesNotContain("동승자");
        open(line, PROCEED);
        assertThat(asks.asking(List.of(row(workId, 0)))).as("새로 올린 질문").isTrue();
        assertThat(waitingLine()).contains("회차").doesNotContain("동승자");
        stop(line);
    }


    private static AskContent question(String title, String text, String option) {
        return AskContent.of(List.of(new AskContent.Question(title, text, "이어 가려면 정해야 해요", false,
            List.of(new AskContent.Option(option, null, null, true), new AskContent.Option("다른 답", null, null, false)), "먼저 골라 두었어요")));
    }


    /** 구매를 맡은 하위 작업 하나를 시작한다. 그 session 의 n 번째 실행은 표지 n 의 문이 열릴 때 끝난다. */
    private DelegatedSubtask startPurchase() {
        origin = originTurn();
        List.of("1", "2", "3", "4").forEach(this::held);
        AtomicInteger turn = new AtomicInteger();
        stub().willAnswer(command -> {
            if (command.input().contains(RESULT_ANSWER)) {
                return result(command.sessionId(), "completed", "답");
            }
            String mark = String.valueOf(turn.incrementAndGet());
            await(gates.get(mark));
            return result(command.sessionId(), failing.contains(mark) ? "failed" : "completed", "답");
        });
        workId = create(origin, step("공연 예매"));
        eventually(() -> row(workId, 0).currentExecutionId() != null, "실행 줄이 붙는다");
        return row(workId, 0);
    }


    /** 이 일을 사람이 결제까지 맡긴 구매로 둔다. 실행 줄은 끝날 때 다시 저장되므로 카드를 쓰기 전마다 부른다. */
    private void markPurchase() {
        jdbc.update("UPDATE agent_execution SET last_choice = TRUE, purchase_registered = TRUE, question_message_id = ? WHERE user_id = ?",
            origin.questionMessageId(), dad.id());
        jdbc.update("UPDATE delegated_subtask SET purchase_question_id = ?, purchase_scope = ? WHERE work_id = ?", origin.questionMessageId(),
            PurchaseScope.BUY.name(), workId);
    }


    private UUID showCandidates(DelegatedSubtask line) {
        markPurchase();
        String shown = candidates.receive(executions.findById(line.currentExecutionId()).orElseThrow(), JsonMapper.shared().readTree("""
            {"candidates":[{"id":"cup","title":"컵","store":"가게","url":"https://example.com/cup","priceKrw":18900,"available":true,"options":[]}]}
            """));
        assertThat(shown).contains("고르기와 진행 확인은 이 카드가 받는다", "ask_user 로 또 묻지 않는다");
        return offers.list(dad, origin.conversationId()).getFirst().offerId();
    }


    private void pick(UUID offer) {
        markPurchase();
        offers.preview(dad, offer, 1, new LastChoice.Selection("cup", List.of(), 1, 0, null));
    }


    /** 후보를 고르고 비서가 조건을 보고한 뒤 사람이 결제까지 맡기는 마지막 선택을 마친다. 카드의 개정은 4 가 된다. */
    private void choosePurchase(DelegatedSubtask line, UUID offer) {
        pick(offer);
        String input = waits.of(line.id(), Instant.EPOCH).inputs().getFirst();
        var report = (ObjectNode)JsonMapper.shared().readTree("""
            {"shippingKrw":0,"discountKrw":0,"orderSubtotalKrw":18900,"orderTotalKrw":18900,"destination":"집","quantity":1,"options":[],
             "pointsSupported":false,"cardsSupported":true,"ready":true,"cards":[{"issuer":"가족카드","lastFour":"1234"}],
             "combinations":[{"pointsKrw":0,"discountKrw":0,"orderTotalKrw":18900}]}
            """);
        report.put("offerId", offer.toString()).put("revision", 2)
            .put("lookupId", JsonMapper.shared().readTree(input.substring(input.indexOf('{'), input.lastIndexOf('}') + 1)).path("lookupId").asString());
        assertThat(candidates.report(executions.findById(line.currentExecutionId()).orElseThrow(), report)).contains("조건을 카드에 표시했다");
        UUID card = offers.list(dad, origin.conversationId()).getFirst().lastChoice().conditions().cards().getFirst().id();
        offers.commitChoice(dad, offer, 3, new LastChoice.Selection("cup", List.of(), 1, 0, card), ChoiceIntent.BUY);
    }


    /** 고른 카드로 한 번 제출한 것처럼 시도 기록을 붙인다. */
    private Long submitted(DelegatedSubtask line, UUID offer) {
        UUID action = insertAction(line.currentExecutionId(), origin.conversationId(), null, null, null, null);
        Long id = jdbc.queryForObject("SELECT id FROM connector_action WHERE public_id = ?", Long.class, bytes(action));
        jdbc.update("UPDATE product_offer SET action_id = ? WHERE public_id = ?", id, bytes(offer));
        return id;
    }


    /** 고른 뒤의 조회가 끝나 카드가 더 기다릴 것이 없는 때로 둔다. */
    private void endPick(UUID offer) {
        jdbc.update("DELETE FROM product_offer WHERE public_id = ?", bytes(offer));
    }


    private Long open(DelegatedSubtask line, AskContent content) {
        Long executionId = row(workId, 0).currentExecutionId();
        assertThat(line.id()).isEqualTo(row(workId, 0).id());
        assertThat(Boolean.TRUE.equals(transactions.execute(status -> askOpening.open(executionId, content)))).isTrue();
        return executionId;
    }


    private void answer(Long askId, String choice) {
        answers.answer(dad.id(), origin.conversationId(), workId, askId, List.of(List.of(choice)));
    }


    /** 비서가 일 상태를 볼 때 받는, 그 줄이 답을 기다리는 질문의 이름이다. */
    private String waitingLine() {
        return String.valueOf(works.open(dad.id(), origin.conversationId()).getFirst().getFirst());
    }


    private SubtaskStatus status() {
        return row(workId, 0).status();
    }


    /**
     * 문에 붙잡혀 도는 실행과 함께 줄을 그만둔다. 그만두기는 도는 실행이 끝나기를 기다리는데 대역은 문이 열려야 답한다. 그래서 중지 표시가 켜진 것을 본 뒤 문을 열어
     * 중지를 받은 Hermes 처럼 끝낸다. 표시보다 먼저 열면 그 실행이 그만두기 전에 끝나 버린다.
     */
    private void stop(DelegatedSubtask line) {
        AgentExecution running = executions.findById(row(workId, 0).currentExecutionId()).orElseThrow();
        CompletableFuture<Void> opened = CompletableFuture.runAsync(() -> {
            eventually(() -> delegationRuns.stopping(running), "도는 실행에 중지 표시가 켜진다");
            gates.values().forEach(CountDownLatch::countDown);
        });

        assertThat(scheduler.stopSubtask(dad.id(), origin.conversationId(), workId, line.id())).isEqualTo(SubtaskStopResult.STOPPED);

        opened.join();
        eventually(() -> executions.findById(running.id()).orElseThrow().status() == ExecutionStatus.CANCELLED, "그만둔 실행이 취소로 끝난다");
        assertThat(status()).isEqualTo(SubtaskStatus.STOPPED);
    }


    private long unread() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = 'DELEGATED_QUESTION' AND read_at IS NULL",
            Long.class, dad.id());
    }


    private List<HermesRunCommand> runs(DelegatedSubtask line) {
        return stub().received().stream().filter(command -> line.runtimeSessionId().equals(command.sessionId())).toList();
    }
}
