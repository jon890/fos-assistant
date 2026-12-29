package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskReplies;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAsks;
import com.bifos.assistant.orchestration.subtask.domain.OrderDoubt.Answer;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import com.bifos.assistant.testsupport.PaymentReports;
import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.ObjectNode;

/** 내역의 주문이 이번 주문인지 애매할 때 사용자의 답이 새 카드와 결제에 미치는 영향을 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class DoubtfulOrderAnswerTest extends ChoiceSubmissionTest {
    @Autowired
    private DelegatedAsks asks;
    @Autowired
    private DelegatedAskReplies replies;


    @Test
    @DisplayName("사용자가 카드에서 모두 다른 주문이라고 고르면 새 카드를 열고, 그 카드를 승인한 뒤에 한 번 결제한다")
    void otherOrderPaysAfterNewApproval() {
        doubtful(line("one", 18900L));

        picksDoubt(Answer.OTHER);
        assertThat(screenNext()).contains("다른 주문이라고 골랐다", "새 카드를 열어 승인받는다");
        assertThat(pay()).as("답은 결제 승인이 아니다").isFalse();
        approvesAgain();

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(2);
    }


    @ParameterizedTest(name = "답={0}")
    @EnumSource(value = Answer.class, names = {"SAME", "UNSURE"})
    @DisplayName("사용자가 이번 주문이 있다고 하거나 모르겠다고 고르면 새 카드를 열지 않고 결제하지 않는다")
    void otherAnswersDoNotPay(Answer answer) {
        doubtful(line("one", 18900L));

        picksDoubt(answer);

        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 만들지 않았다", answer == Answer.SAME ? "이미 주문됐다고 알리고" : "주문 내역을 직접 봐 달라고");
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest
    @EnumSource(Answer.class)
    @DisplayName("이번 주문이 있다고 하거나 모르겠다고 고른 구매는 자동으로 다시 시키지 않고, 다른 주문이라고 고른 구매는 막지 않는다")
    void endedAnswersAreNotRetried(Answer answer) {
        doubtful(line("one", 18900L));
        assertThat(waits.noRetryReason(subtaskId, clock.instant())).as("답하기 전").isEmpty();

        picksDoubt(answer);

        assertThat(waits.noRetryReason(subtaskId, clock.instant()).isPresent()).isEqualTo(answer != Answer.OTHER);
    }


    @ParameterizedTest
    @EnumSource(Answer.class)
    @DisplayName("모르겠다고 골라 끝난 구매의 결과에만 주문 내역을 직접 확인해야 한다는 사실을 더하고, 다른 답의 결과 글은 답하기 전과 똑같다")
    void unsureAnswerIsToldInResult(Answer answer) {
        doubtful(line("one", 18900L));
        var before = resultFacts();

        picksDoubt(answer);

        if (answer != Answer.UNSURE) {
            assertThat(resultFacts()).isEqualTo(before);
            return;
        }
        assertThat(resultFacts()).allSatisfy(fact -> assertThat(fact).contains("모르겠다고 답했고", "새로 결제하지 않았다", "확인하지 못했다", "주문 내역을 직접 열어")
            .doesNotContain("결제되지 않았", "중복"));
    }


    /** 하위 작업이 실패했을 때와 끝났을 때 결과 답이 받는 결제의 사실이다. */
    private List<String> resultFacts() {
        return Stream.of(waits.failureResultReason(subtaskId, Instant.EPOCH), waits.paymentFacts(subtaskId, Instant.EPOCH)).map(fact -> fact.orElse("")).toList();
    }


    @Test
    @DisplayName("아직 답하지 않았으면 비서가 다른 주문이라고 밝혀도 새 카드를 열지 않는다")
    void unansweredDoesNotOpenCard() {
        doubtful(line("one", 18900L));
        var listing = (ObjectNode)cupListing();
        listing.put("differentOrder", true);

        assertThat(candidates.receive(caller, listing)).contains("새 카드를 만들지 않았다", "orderCheckId");
        assertThat(asksDoubt().error()).isFalse();
        assertThat(candidates.receive(caller, listing)).contains("새 카드를 만들지 않았다");
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest
    @ValueSource(strings = {"그건 다른 거야", "모두 다른 주문이에요"})
    @DisplayName("선택지를 고르지 않고 글로 답하면 새 카드를 열지 않고 다시 묻게 하며, 다시 물어 고르면 연다")
    void typedAnswerIsAskedAgain(String text) {
        doubtful(line("one", 18900L));
        asksDoubt();
        askAnswers.answer(user.id(), conversationId(), subtaskId, caller.id(), List.of(List.of(text)));
        continuesAfterAnswer();

        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 만들지 않았다", "한 번 더 물어 고르게 한다");

        picksDoubt(Answer.OTHER);
        approvesAgain();
        assertThat(pay()).as(refusal).isTrue();
    }


    static Stream<List<List<Integer>>> wrongSelections() {
        return Stream.of(List.of(List.of()), List.of(List.of(-1)), List.of(List.of(3)), List.of(List.of(0, 1)), List.of(List.of(0)), List.of(List.of(1), List.of()));
    }


    @ParameterizedTest
    @MethodSource("wrongSelections")
    @DisplayName("주문 질문의 선택 번호가 없거나 범위 밖이거나 여러 개이거나 문구와 다르면 주문을 진행하지 않는다")
    void invalidSelectionIsAskedAgain(List<List<Integer>> selected) {
        doubtful(line("one", 18900L));
        asksDoubt();
        askAnswers.answer(user.id(), conversationId(), subtaskId, caller.id(), List.of(List.of(Answer.OTHER.label())), selected);
        continuesAfterAnswer();

        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 만들지 않았다", "한 번 더 물어 고르게 한다");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("비서가 선택지의 이름으로 답을 대신 넘기면 사용자가 고른 것으로 보지 않는다")
    void relayedAnswerIsNotPicked() {
        doubtful(line("one", 18900L));
        asksDoubt();
        var row = asks.find(subtaskId, caller.id()).orElseThrow();
        replies.answer(user.id(), row, asks.content(row).orElseThrow().answered(List.of(List.of(Answer.OTHER.label()))), RunOrigin.INHERITED);
        continuesAfterAnswer();

        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 만들지 않았다");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("질문에는 비서가 쓴 글 대신 내역에서 읽은 주문과 서버의 선택지가 보이고, 미리 고른 것은 모르겠다는 답이다")
    void questionShowsReadOrders() {
        doubtful(line("one", 18900L), line("two", 5000L));
        asksDoubt();

        var question = asks.content(asks.find(subtaskId, caller.id()).orElseThrow()).orElseThrow().questions().getFirst();

        assertThat(question.text()).contains("이번 주문이 있나요", "컵, 18,900원", "컵, 5,000원");
        assertThat(question.options()).extracting("label").containsExactly("이번 주문이 있어요", "모두 다른 주문이에요", "모르겠어요");
        assertThat(question.options()).filteredOn("recommended", true).extracting("label").containsExactly("모르겠어요");
    }


    @Test
    @DisplayName("받은 번호가 아닌 번호로 물으면 질문을 올리지 않고 고칠 칸을 알린다")
    void refusesOtherCheckId() {
        doubtful(line("one", 18900L));

        assertThat(asksDoubt(UUID.randomUUID()).toString()).contains("orderCheckId");
        assertThat(asks.find(subtaskId, caller.id())).isEmpty();
    }


    @Test
    @DisplayName("답한 뒤에 앞 결제 화면을 다시 열었으면 내역을 다시 확인하고, 다른 주문이라고 고른 줄만 있으면 결제한다")
    void reopenedScreenChecksAgain() {
        var other = line("one", 18900L);
        doubtful(other);
        picksDoubt(Answer.OTHER);
        approvesAgain();
        openedAndClosed();

        assertThat(pay()).as("다시 연 뒤").isFalse();
        assertThat(checked(true, List.of(other))).contains("이 주문이 없다");
        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("다시 확인한 내역에 답할 때 없던 주문이 보이면 결제하지 않고 그 주문만 다시 묻는다")
    void newOrderIsAskedAgain() {
        var other = line("one", 18900L);
        doubtful(other);
        picksDoubt(Answer.OTHER);
        approvesAgain();
        openedAndClosed();
        assertThat(pay()).isFalse();

        assertThat(checked(true, List.of(other, line("two", 18900L)))).contains("ask_user 로 한 번 묻는다");

        assertThat(submissions.doubtfulOrders(caller).orElseThrow().orders()).hasSize(1);
        assertThat(candidates.receive(caller, cupListing())).as("앞의 답은 통하지 않는다").contains("새 카드를 만들지 않았다");
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("다른 주문이라고 고른 줄과 번호, 금액, 시각이 같은 줄이 하나 더 보이면, 고른 수만큼만 빼고 남은 줄을 다시 묻는다")
    void sameLookingLineIsAskedAgain() {
        var other = line("one", 18900L);
        doubtful(other);
        picksDoubt(Answer.OTHER);
        approvesAgain();
        openedAndClosed();
        assertThat(pay()).isFalse();

        assertThat(checked(true, List.of(other, other))).contains("ask_user 로 한 번 묻는다");
        assertThat(submissions.doubtfulOrders(caller).orElseThrow().orders()).hasSize(1);
        picksDoubt(Answer.OTHER);
        approvesAgain();
        openedAndClosed();
        assertThat(pay()).isFalse();
        assertThat(checked(true, List.of(other, other))).as("두 줄을 모두 답한 뒤").contains("이 주문이 없다");

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("주문이 많아 질문에 다 적지 못했으면, 다른 주문이라고 골라 새로 승인해도 내역을 다시 확인한 뒤에만 결제한다")
    void partialQuestionChecksAgain() {
        var many = IntStream.range(0, 20).mapToObj(index -> line("order-" + index, 18900L)).toArray(PaymentHandoffs.Line[]::new);
        doubtful(many);
        assertThat(submissions.doubtfulOrders(caller).orElseThrow().orders()).isNotEmpty().hasSizeLessThan(many.length);
        picksDoubt(Answer.OTHER);
        approvesAgain();

        assertThat(pay()).isFalse();
        assertThat(checked(true, List.of(many))).contains("ask_user 로 한 번 묻는다");
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("읽은 주문을 모두 묻고 답을 받을 때까지 내역을 다시 확인하고, 그 뒤에 한 번만 결제한다")
    void checksAgainUntilEveryOrderIsAnswered() {
        approvedOnTab();
        plainReturned(HandoffNeed.LOGIN);
        assertThat(pay()).isFalse();
        var many = IntStream.range(0, 20).mapToObj(index -> line("order-" + index, 18900L)).toList();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        clock.advance(Duration.ofMinutes(1));

        int asked = 0;
        while (asked < many.size()) {
            assertThat(checked(true, many)).contains("ask_user 로 한 번 묻는다");
            asked += submissions.doubtfulOrders(caller).orElseThrow().orders().size();
            picksDoubt(Answer.OTHER);
            approvesAgain();
            clock.advance(Duration.ofMinutes(1));
            if (asked < many.size()) {
                assertThat(pay()).as("%d건을 물은 뒤", asked).isFalse();
            }
        }

        assertThat(clicks).hasValue(0);
        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "질문에 모두 적음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("앞 카드에서 넘긴 화면을 새 카드에서 확인하다 애매해 물었으면, 읽은 주문을 질문에 모두 적고 다른 주문이라는 답을 받은 때만 다시 확인하지 않고 결제한다")
    void answerCoversScreensOfEarlierCard(boolean shown) throws Exception {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        approvedAnew("다시 찾기");
        assertThat(pay()).as("앞 카드의 화면을 확인하기 전").isFalse();
        var orders = IntStream.range(0, shown ? 1 : 20).mapToObj(index -> line("order-" + index, 18900L)).toList();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        clock.advance(Duration.ofMinutes(1));
        assertThat(checked(true, orders)).contains("ask_user 로 한 번 묻는다");
        picksDoubt(Answer.OTHER);
        approvesAgain();

        assertThat(pay()).as(refusal).isEqualTo(shown);
        assertThat(clicks).hasValue(shown ? 1 : 0);
    }


    @Test
    @DisplayName("돌려받은 주문서 때문에 새 카드를 열 수 없는 구매는 내역이 애매해도 이번 주문인지 고르게 묻지 않고, 새 카드도 열지 않는다")
    void keptApprovalAsksNoDoubt() {
        acceptedAfterSheetReturned();
        noneJudged();
        refusal = submissions.checkOrders(caller, null);

        assertThat(checked(true, List.of(seen("컵", 19400L)))).contains("새 카드를 열지 않는다").doesNotContain("orderCheckId");

        assertThat(submissions.doubtfulOrders(caller)).isEmpty();
        assertThat(submissions.maybeOrdered(caller)).isEmpty();
        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 열지 않는다").doesNotContain("를 표시했다");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("애매하다는 기록만 있고 물을 주문이 적혀 있지 않은 카드가 거둬졌으면, 주문이 빈 질문을 하게 하지 않는다")
    void withdrawnCardWithoutOrdersAsksNothing() {
        acceptedAfterSheetReturned();
        noneJudged();
        refusal = submissions.checkOrders(caller, null);
        assertThat(checked(true, List.of(seen("컵", 19400L)))).contains("새 카드를 열지 않는다");

        jdbc.update("update product_offer set status = 'RETRIED' where public_id = ?", id);

        assertThat(submissions.doubtfulOrders(caller)).isEmpty();
        assertThat(submissions.maybeOrdered(caller)).isEmpty();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("이번 주문인지 묻는 동안에는 시간 제한이 결제를 닫지 않고, 늦게 다른 주문이라고 골라도 새 카드를 승인한 뒤 한 번 결제한다")
    void lateAnswerStillPays() {
        doubtful(line("one", 18900L));
        assertThat(asksDoubt().error()).isFalse();
        clock.advance(Duration.ofMinutes(12));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).as("답을 기다리는 동안").isEqualTo(PaymentPhase.REAPPROVING);

        answersDoubt(Answer.OTHER);
        clock.advance(Duration.ofMinutes(5));
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).as("답한 때부터 다시 센다").isEqualTo(PaymentPhase.REAPPROVING);
        approvesAgain();

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(2);
    }


    @Test
    @DisplayName("이번 주문인지 묻는 질문에 카드 기한까지 답하지 않으면 결제하지 않고 결과를 모르는 것으로 닫는다")
    void unansweredClosesAtDeadline() {
        doubtful(line("one", 18900L));
        asksDoubt();
        clock.advance(LastChoice.CHECKOUT_WINDOW);
        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest
    @EnumSource(Answer.class)
    @DisplayName("카드 기한이 지나 앞 결제가 닫힌 뒤에 답하면 새 카드를 열지 않고, 이번 주문이라고 했으면 이미 주문됐다고, 아니면 내역을 확인한 뒤 새로 부탁해 달라고 알리게 한다")
    void answerAfterDeadlineOpensNoCard(Answer answer) {
        doubtful(line("one", 18900L));
        asksDoubt();
        clock.advance(LastChoice.CHECKOUT_WINDOW);
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);

        answersDoubt(answer);

        String reply = candidates.receive(caller, cupListing());
        assertThat(reply).contains("새 카드를 만들지 않았다").doesNotContain("를 표시했다");
        assertThat(submissions.maybeOrdered(caller)).hasValueSatisfying(text -> assertThat(reply).contains(text.substring(text.length() - 20)));
        if (answer == Answer.SAME) {
            assertThat(reply).contains("이미 주문됐다고 알리고").doesNotContain("새로 부탁", "결과를 모른다");
            assertThat(resultFacts()).allSatisfy(fact -> assertThat(fact).contains("「컵」", "비서가 이 결제를 제출한 적이 있고", "이번 주문이라고 답했고", "결제 내역으로 확인한 것은 아니다",
                "이미 주문됐다고 알린다", "다시 사라고 권하거나").doesNotContain("확정하지 못했다", "번 제출했다", "중복"));
        } else {
            assertThat(reply).contains("앞 결제의 결과를 모른다고", "주문 내역을 먼저 직접 확인", "새로 부탁해 달라고").doesNotContain("이미 주문됐다고");
            assertThat(resultFacts()).allSatisfy(fact -> assertThat(fact).contains("이번 결제인지 확정하지 못했다고").doesNotContain("이번 주문이라고 답했고"));
        }
        assertThat(clicks).as("처음 보낸 결제 한 번").hasValue(1);
    }


    @Test
    @DisplayName("두 번 제출한 결제가 닫힌 뒤 이번 주문이라고 답하면, 이미 주문됐다는 글에 제출한 횟수와 중복 결제가 없는지 봐 달라는 말을 함께 넣는다")
    void sameAnswerAfterTwoSubmissionsAsksToCheckDuplicates() {
        choosingAgain();
        approvesAgain();
        assertThat(click(order("컵", 0, 18900, true), true)).as(refusal).isTrue();
        clock.advance(Duration.ofMinutes(31));
        empty(expired());
        doubtfulWhileChoosing(line("one", 18900L));
        asksDoubt();
        clock.advance(LastChoice.CHECKOUT_WINDOW);
        limits.closeOverdue(clock.instant());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(flow().choice().attempts()).hasSize(2);

        answersDoubt(Answer.SAME);

        assertThat(resultFacts()).allSatisfy(fact -> assertThat(fact).contains("「컵」", "결제를 2번 제출했다", "이번 주문이라고 답했고", "결제 내역으로 확인한 것은 아니다", "중복 결제가 없는지 봐 달라고"));
    }


    @ParameterizedTest(name = "결제 뒤 내역={0}")
    @ValueSource(strings = {"고른 주문만", "날짜만 보이던 고른 주문에 시각이 붙음", "고른 주문의 금액이 다르게 적힘", "고른 주문의 번호에 하이픈이 붙음", "고른 주문의 번호가 아예 다르게 적힘", "번호 없는 고른 주문만", "고른 주문의 결제 내역만 다른 번호로",
        "새 주문과 함께", "결제 내역에도 함께", "번호 없는 고른 주문과 새 주문 함께"})
    @DisplayName("첫 결제 뒤의 주문을 다른 주문이라고 골랐으면 새로 결제한 뒤의 확인에서 이번 결제로 보지 않고, 새 주문이 보일 때만 완료로 닫는다")
    void otherOrderIsNotThisPaymentAfterPaying(String history) {
        boolean numberless = history.startsWith("번호 없는");
        choosingAgain();
        var told = line(numberless ? null : "one", 18900L);
        var dayOnly = new PaymentHandoffs.Line("컵", 18900L, 1, null, LocalDate.ofInstant(told.orderedAt(), ZoneId.of("Asia/Seoul")), "ORDERS", "CONFIRMED", "one", List.of(), "ORDER_TOTAL");
        doubtfulWhileChoosing(history.startsWith("날짜만") ? dayOnly : told);
        picksDoubt(Answer.OTHER);
        approvesAgain();
        assertThat(pay()).as(refusal).isTrue();
        int cards = offers.list(user, conversationId()).size();
        clock.advance(Duration.ofMinutes(1));
        var fresh = line("new", 18900L);
        judged("FOUND", history.equals("번호 없는 고른 주문과 새 주문 함께") ? 2 : 1);

        paymentHandoffs.report(user.id(), caller.id(), flow().lookup().lookupId(), PaymentReports.handed(true, switch (history) {
            case "고른 주문의 금액이 다르게 적힘" -> List.of(new PaymentHandoffs.Line("컵", 18000L, 1, told.orderedAt(), null, "ORDERS", "CONFIRMED", "one", List.of(), "ORDER_TOTAL"));
            case "고른 주문의 번호가 아예 다르게 적힘" -> List.of(new PaymentHandoffs.Line("컵", 18900L, 1, told.orderedAt(), null, "ORDERS", "CONFIRMED", "item-77", List.of(), "ORDER_TOTAL"));
            case "고른 주문의 번호에 하이픈이 붙음" -> List.of(line("O-NE", 18900L));
            case "고른 주문의 결제 내역만 다른 번호로" -> List.of(told, paymentLine(told, "paid-1"));
            case "새 주문과 함께", "번호 없는 고른 주문과 새 주문 함께" -> List.of(told, fresh);
            case "결제 내역에도 함께" -> List.of(told, paymentLine(told, "one"), fresh);
            default -> List.of(told);
        }, true, true));

        assertThat(flow().phase()).isEqualTo(history.endsWith("함께") ? PaymentPhase.DONE : PaymentPhase.UNKNOWN);
        neverPaysAgain(cards);
    }


    @ParameterizedTest(name = "만료 뒤 내역={0}")
    @ValueSource(strings = {"고른 주문과 다른 상품", "다른 상품만", "빈 내역"})
    @DisplayName("다른 주문이라고 고른 뒤 새 결제의 인증이 만료됐으면, 내역에 이번 주문이 없다는 판정이 나와도 다시 결제하거나 새 카드를 열지 않고 결과 모름으로 둔다")
    void otherOrderNeverLeadsToPayingAgain(String history) {
        choosingAgain();
        var told = line("one", 18900L);
        doubtfulWhileChoosing(told);
        picksDoubt(Answer.OTHER);
        approvesAgain();
        assertThat(click(order("컵", 0, 18900, true), true)).as(refusal).isTrue();
        int cards = offers.list(user, conversationId()).size();
        clock.advance(Duration.ofMinutes(1));
        UUID lookup = expired();
        var unrelated = new PaymentHandoffs.Line("접시", 5000L, 1, told.orderedAt(), null, "ORDERS", "CONFIRMED", "plate", List.of(), "ORDER_TOTAL");
        judged("NONE", null);

        String reply = paymentHandoffs.report(user.id(), caller.id(), lookup, PaymentReports.handed(true, switch (history) {
            case "고른 주문과 다른 상품" -> List.of(told, unrelated);
            case "다른 상품만" -> List.of(unrelated);
            default -> List.of();
        }, true, true));

        assertThat(reply).contains("다른 주문이라고 고른 주문이 있어", "결제되지 않았다고 전하지 않는다").doesNotContain("금액이 같거나");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        neverPaysAgain(cards);
    }


    @ParameterizedTest(name = "앞 결제가 만료돼 새로 승인함={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("다른 주문이라고 고른 적이 없는 구매는, 내역의 주문에 번호와 시각이 보이지 않아도 전과 같이 완료로 닫는다")
    void purchaseWithoutOtherOrderClosesAsBefore(boolean again) {
        if (again) {
            choosingAgain();
            approvesAgain();
        } else {
            approvedOnTab();
        }
        if (!pay()) {
            assertThat(checked(true, List.of())).contains("이 주문이 없다");
            assertThat(pay()).as(refusal).isTrue();
        }

        foundOrder(new PaymentHandoffs.Line("컵", 18900L, 1, null, null, "ORDERS", "CONFIRMED", null, List.of(), "ORDER_TOTAL"));
    }


    private void neverPaysAgain(int cards) {
        assertThat(clicks).as("처음과 새 승인의 한 번씩").hasValue(2);
        assertThat(pay()).as("다시 결제하지 않는다").isFalse();
        assertThat(offers.list(user, conversationId())).as("새 카드가 저절로 열리지 않는다").hasSize(cards);
    }


    private void judged(String verdict, Integer picked) {
        judgeRuns.answer("{\"verdict\": \"" + verdict + "\", \"matchedLine\": " + picked + ", \"matchedOrder\": " + (picked == null ? null : 1) + ", \"reason\": \"테스트 판정\"}");
    }


    private PaymentHandoffs.Line paymentLine(PaymentHandoffs.Line order, String key) {
        return new PaymentHandoffs.Line("컵", order.amountKrw(), 1, order.orderedAt(), null, "PAYMENTS", "CONFIRMED", key, List.of(), "CHARGE");
    }


    @Test
    @DisplayName("이번 주문이 있다고 답한 뒤 시간 제한이 앞 결제를 닫으면, 확인하지 못했다는 알림 대신 답하신 대로 마쳤다고 알린다")
    void sameAnswerClosesWithMatchingNotice() {
        doubtful(line("one", 18900L));
        picksDoubt(Answer.SAME);

        clock.advance(Duration.ofMinutes(12));
        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
        assertThat(unknownNotices()).isZero();
        assertThat(purchaseMessages.findByConversationIdOrderByIdAsc(conversationId()).getLast().content()).contains("이미 주문됐다고 답하셔서", "결제 내역으로 확인한 것은 아니에요").doesNotContain("중복");
    }


    @Test
    @DisplayName("답한 뒤 새 카드를 열지 않은 채 시간 제한이 지나면 결제하지 않고 결과를 모르는 것으로 닫는다")
    void idleAfterAnswerCloses() {
        doubtful(line("one", 18900L));
        picksDoubt(Answer.OTHER);
        clock.advance(Duration.ofMinutes(11));
        limits.closeOverdue(clock.instant());

        assertThat(flow().phase()).isEqualTo(PaymentPhase.UNKNOWN);
    }


    @Test
    @DisplayName("다른 주문이라고 고른 뒤에도 주문 내역을 확실히 읽었을 때만 주문이 없다고 본다")
    void answeredLinesDoNotReplaceReading() {
        var order = line("one", 18900L);
        var payment = new PaymentHandoffs.Line("컵", 18900L, 1, clock.instant(), null, "PAYMENTS", "CONFIRMED", "paid", List.of(), "CHARGE");
        doubtful(order, payment);
        picksDoubt(Answer.OTHER);
        approvesAgain();
        openedAndClosed();
        assertThat(pay()).isFalse();

        assertThat(checked(true, List.of(payment))).contains("결제하지 않는다").doesNotContain("이 주문이 없다");
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(1);
    }


    /** 첫 결제가 만료돼 새로 고르는 동안 앞 결제 화면을 열었고, 새로 승인한 뒤 확인한 내역이 애매하다. */
    private void doubtful(PaymentHandoffs.Line... lines) {
        choosingAgain();
        doubtfulWhileChoosing(lines);
    }


    private void doubtfulWhileChoosing(PaymentHandoffs.Line... lines) {
        openedAndClosed();
        approvesAgain();
        assertThat(pay()).isFalse();
        judgeRuns.answer("{\"verdict\": \"UNSURE\", \"matchedLine\": null, \"matchedOrder\": null, \"reason\": \"테스트 판정\"}");
        clock.advance(Duration.ofMinutes(1));
        assertThat(checked(true, List.of(lines))).contains("결제하지 않는다", "ask_user 로 한 번 묻는다");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
    }


    private PaymentHandoffs.Line line(String key, long amount) {
        return new PaymentHandoffs.Line("컵", amount, 1, clock.instant(), null, "ORDERS", "CONFIRMED", key, List.of(), "ORDER_TOTAL");
    }
}
