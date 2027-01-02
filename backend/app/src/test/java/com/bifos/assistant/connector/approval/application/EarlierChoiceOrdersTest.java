package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.offer.domain.LastChoice;
import com.bifos.assistant.shared.contract.common.ChoiceIntent;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.orchestration.subtask.domain.OrderDoubt;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 승인을 다시 받은 구매의 주문 확인이 앞 선택까지 보는지와, 답한 질문을 되풀이하지 않는지 본다. 준비 코드는 {@link ChoiceSubmissionTest} 의 것을 쓴다. */
@ExtendWith(OwnCasesOnly.class)
class EarlierChoiceOrdersTest extends ChoiceSubmissionTest {
    private static final String EARLIER_TOO = "사용자가 앞서 다른 가게나 상품을 골랐고";
    private static final String NO_ORDERS = "주문 내역이 없습니다";
    private static final String ASK_BOTH = "지금 고른 가게와 앞서 고른 가게의 주문 내역을 모두 봐 달라고 한다";


    @ParameterizedTest(name = "앞에서 넘긴 화면={0}, 연 가게={1}")
    @CsvSource({"일반 화면, 지금 가게", "일반 화면, 앞 가게", "일반 화면, 없음", "주문서, 지금 가게"})
    @DisplayName("다시 승인할 때 판매처가 앞과 달라졌으면, 앞 선택까지 모든 판매처의 주문 내역을 연 기록이 있을 때만 확인을 마친다")
    void otherShopNeedsBothHistories(String screen, String visited) throws Exception {
        movedToOtherShop(screen);
        assertThat(pay()).as("내역을 확인하기 전").isFalse();
        assertThat(refusal).contains(EARLIER_TOO, "가게: 가게, 사이트: example.com, 상품: 컵").doesNotContain("사이트: example.net");
        if (!"없음".equals(visited)) {
            opened("지금 가게".equals(visited) ? "order.example.net" : "order.example.com");
        }

        assertThat(checked(true, List.of())).contains("앞선 승인을 거뒀다", "앞서 고른 가게의 주문 내역을 모두 봐 달라고").doesNotContain("이 주문이 없다");

        assertThat(pay()).as("거둔 승인").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("다시 승인할 때 판매처가 앞과 달라졌어도, 모든 판매처의 내역에 주문이 없는 것을 확인하면 한 번 결제한다")
    void otherShopPaysOnceAfterBothHistories() throws Exception {
        movedToOtherShop("일반 화면");
        assertThat(pay()).isFalse();
        opened("order.example.com");
        opened("order.example.net");

        assertThat(checkedWith(List.of(), empty("example.com", NO_ORDERS), empty("example.net", NO_ORDERS))).contains("이 주문이 없다");

        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "앞 가게의 근거={0}")
    @ValueSource(strings = {"없음", "사이트를 적지 않음", "지금 가게의 것", "본 글이 빔"})
    @DisplayName("지금 가게에 다른 상품의 줄이 있어도, 앞 가게의 내역이 비었다고 본 근거가 없으면 판정이 없다고 해도 결제하지 않는다")
    void rowOfOneShopDoesNotGroundOther(String ground) throws Exception {
        movedToOtherShop("일반 화면");
        assertThat(pay()).isFalse();
        opened("order.example.com");
        opened("order.example.net");
        noneJudged();
        var grounds = switch (ground) {
            case "없음" -> new PaymentHandoffs.EmptyHistory[0];
            case "사이트를 적지 않음" -> new PaymentHandoffs.EmptyHistory[] {empty(null, NO_ORDERS)};
            case "지금 가게의 것" -> new PaymentHandoffs.EmptyHistory[] {empty("example.net", NO_ORDERS)};
            default -> new PaymentHandoffs.EmptyHistory[] {empty("example.com", " ")};
        };

        assertThat(checkedWith(List.of(otherThing()), grounds)).contains("앞선 승인을 거뒀다", ASK_BOTH, "가게마다 site 를 적은 주문 줄이나")
            .doesNotContain("이 주문이 없다");

        assertThat(pay()).as("거둔 승인").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("지금 가게에 다른 상품의 줄이 있고 앞 가게의 내역이 비었다고 본 근거가 있으면, 그 근거를 판정에 주고 한 번 결제한다")
    void rowAndGroundOfEachShopPays() throws Exception {
        movedToOtherShop("일반 화면");
        assertThat(pay()).isFalse();
        opened("order.example.com");
        opened("order.example.net");
        var asked = new AtomicReference<String>();
        judgeRuns.answer(run -> {
            asked.set(run.input());
            return "{\"verdict\": \"NONE\", \"reason\": \"테스트 판정\"}";
        });

        assertThat(checkedWith(List.of(otherThing()), empty("https://order.example.com/list", NO_ORDERS))).contains("이 주문이 없다");

        assertThat(asked.get()).contains("\"emptyHistories\":[{\"source\":\"ORDERS\",\"seenText\":\"" + NO_ORDERS + "\"").contains("\"site\":\"example.com\"");
        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("다시 승인할 때 판매처가 앞과 달라졌어도, 앞 선택의 주문을 찾으면 그 주문으로 마무리하고 결제하지 않는다")
    void otherShopFindsEarlierOrder() throws Exception {
        movedToOtherShop("일반 화면");
        assertThat(pay()).isFalse();
        opened("order.example.com");
        opened("order.example.net");
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 2, \"matchedSite\": \"example.com\", \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, List.of(seenOn("example.com", 18900L)))).contains("이미 주문됐다고 알린다", "앞서 고른 것이다");

        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(flow().choice().current().store()).as("완료로 남긴 주문").isEqualTo("가게");
        assertThat(reached("example.com")).isEqualTo("PAID");
        assertThat(reached("example.net")).as("사지 않은 가게").isNotEqualTo("PAID");
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("다시 승인할 때 상품이 앞과 달라졌으면 앞 선택의 상품과 금액도 함께 찾고, 그 주문일 수 있는 줄이 있으면 먼저 묻게 한다")
    void otherProductLooksForEarlierOrder() throws Exception {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        var ordered = seen("컵", 18900L);
        approvedAnew("다시 찾기만");
        approves(new Listing("접시", "가게", "example.com", 25000, false));
        assertThat(click(order("접시", 0, 25000, false), false)).isFalse();
        assertThat(refusal).contains(EARLIER_TOO, "상품: 컵").doesNotContain("상품: 접시");
        opened("order.example.com");
        noneJudged();

        assertThat(checked(true, List.of(ordered))).contains("이번 주문이 맞는지 ask_user 로 한 번 묻는다").doesNotContain("이 주문이 없다");

        assertThat(click(order("접시", 0, 25000, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "내역을 엶={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("다시 승인할 때 옵션만 앞과 달라졌으면 비서가 받는 글은 그대로 두고, 앞 선택의 옵션도 함께 찾아 내역을 연 기록이 있을 때만 확인을 마친다")
    void otherOptionLooksForEarlierOrder(boolean visited) throws Exception {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        approvedAnew("다시 찾기만");
        approves(new Listing("컵", "가게", "example.com", 18900, true));
        var order = new Order(id, onlyCard().lastChoice().revision(), "컵", "가게", List.of("빨강"), List.of("색상 빨강"), 1, 0, "가족카드 •••• 1234", "집", 18900, 18900, false);
        assertThat(click(order, false)).isFalse();
        assertThat(refusal).contains("lookupId=").doesNotContain(EARLIER_TOO);
        if (visited) {
            opened("order.example.com");
        }

        var asked = new AtomicReference<String>();
        judgeRuns.answer(run -> {
            asked.set(run.input());
            return "{\"verdict\": \"NONE\", \"reason\": \"테스트 판정\"}";
        });

        String told = checked(true, List.of());

        assertThat(told.contains("이 주문이 없다")).as(told).isEqualTo(visited);
        assertThat(asked.get()).as("판정에 준 주문").contains("\"options\":[\"색상 빨강\"]", "\"options\":[]");
        assertThat(click(order, false)).as(refusal).isEqualTo(visited);
        assertThat(clicks).hasValue(visited ? 1 : 0);
    }


    @ParameterizedTest(name = "모두 엶={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("앞 가게를 확인하지 못했으면 화면을 다시 읽어도 그 가게를 안내하고, 다른 주문이라고 답한 뒤에도 내역을 다시 확인한다")
    void ambiguousOrderAsksAboutEarlierShop(boolean all) throws Exception {
        movedToOtherShop("일반 화면");
        assertThat(pay()).isFalse();
        opened("order.example.net");
        if (all) {
            opened("order.example.com");
        }
        noneJudged();

        var line = seenOn("example.net", 18900L);
        var ordered = new PaymentHandoffs.Line("다른 이름", line.amountKrw(), line.quantity(), line.orderedAt(), null, line.source(), line.status(), line.orderKey(), line.options(),
            line.amountKind(), line.timeZoneShown(), line.site());
        String told = checkedWith(List.of(ordered), empty("example.com", NO_ORDERS));

        assertThat(told).contains("이번 주문이 맞는지 ask_user 로 한 번 묻는다");
        for (String text : List.of(told, screenNext())) {
            assertThat(text.contains(ASK_BOTH)).as(text).isEqualTo(!all);
        }
        assertThat(pay()).as("거둔 승인").isFalse();
        assertThat(clicks).hasValue(0);

        picksDoubt(OrderDoubt.Answer.OTHER);
        approves(new Listing("컵", "옆 가게", "example.net", 18900, false));
        assertThat(pay()).as("모든 가게의 내역을 확인한 경우에만 결제한다").isEqualTo(all);
        if (!all) {
            assertThat(refusal).contains(EARLIER_TOO, "example.com");
        }
        assertThat(clicks).hasValue(all ? 1 : 0);
    }


    @Test
    @DisplayName("판매처와 상품이 같고 새 주문이 보이면 확인 번호만 바꿔 같은 안내로 다시 묻는다")
    void sameItemKeepsQuestion() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        noneJudged();
        var ordered = seen("다른 이름", 18900L);
        String first = checked(true, List.of(ordered));
        String firstNext = screenNext();
        clock.advance(Duration.ofMinutes(1));
        picksDoubt(OrderDoubt.Answer.OTHER);
        approves(new Listing("컵", "가게", "example.com", 19800, false));
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(click(order("컵", 0, 19800, false), false)).isFalse();
        noneJudged();

        String again = checked(true, List.of(seen("다른 이름", 19800L)));
        assertThat(again).isNotEqualTo(first);
        assertThat(withoutNumbers(again)).isEqualTo(withoutNumbers(first));
        assertThat(withoutNumbers(screenNext())).isEqualTo(withoutNumbers(firstNext));
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "새 금액={0}")
    @ValueSource(longs = {18900, 19800})
    @DisplayName("판매처와 상품이 앞과 같으면 금액이 달라도 비서가 받는 확인 지시는 조회 번호와 시각 말고는 글자까지 처음 승인 때와 같다")
    void sameItemKeepsInstruction(long price) throws Exception {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        String first = refusal;
        approvedAnew("다시 찾기만");
        approves(new Listing("컵", "가게", "example.com", price, false));

        assertThat(click(order("컵", 0, price, false), false)).isFalse();

        assertThat(withoutNumbers(refusal)).isEqualTo(withoutNumbers(first)).endsWith("결제와 주문 단추는 누르지 않는다.");
        assertThat(checked(true, List.of())).as("같은 주문이면 전과 같은 기준으로 받는다").contains("이 주문이 없다");
        assertThat(click(order("컵", 0, price, false), false)).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("앞 카드에서 넘긴 화면이 없으면 판매처가 달라졌어도 전과 같이 지금 고른 판매처의 내역만 확인한다")
    void screenOfNewCardDoesNotWidenCheck() throws Exception {
        approvedOnTab();
        approvedAnew("다시 찾기만");
        approves(new Listing("컵", "옆 가게", "example.net", 18900, false));
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);

        assertThat(pay()).isFalse();
        assertThat(refusal).contains("lookupId=").doesNotContain(EARLIER_TOO);
        assertThat(checked(true, List.of())).contains("이 주문이 없다");
        assertThat(pay()).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @Test
    @DisplayName("이번 주문인지 애매한 주문을 묻고 사용자가 다른 주문이라고 답했으면, 금액이 달라진 새 카드를 승인해도 다시 확인하지 않고 한 번에 결제한다")
    void answeredOrderIsNotCheckedAgain() {
        ambiguous();
        clock.advance(Duration.ofMinutes(1));
        picksDoubt(OrderDoubt.Answer.OTHER);
        approves(new Listing("컵", "가게", "example.com", 19800, false));

        assertThat(click(order("컵", 0, 19800, false), false)).as(refusal).isTrue();
        assertThat(clicks).hasValue(1);
    }


    @ParameterizedTest(name = "다른 질문에 답한 때={0}")
    @ValueSource(strings = {"답하지 않음", "확인을 시작하기 전", "확인을 마친 뒤"})
    @DisplayName("애매한 주문의 선택지를 고르지 않으면 다른 질문에 답해도 새 카드를 열거나 결제할 수 없다")
    void unrelatedAnswerDoesNotOpenCard(String when) {
        if ("확인을 시작하기 전".equals(when)) {
            answered(clock.instant());
        }
        ambiguous();
        clock.advance(Duration.ofMinutes(1));
        if ("확인을 마친 뒤".equals(when)) {
            answered(clock.instant());
        }

        assertThat(candidates.receive(caller, cupListing())).contains("새 카드를 만들지 않았다", "orderCheckId");
        assertThat(pay()).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("애매한 주문을 물어 답을 받은 뒤에 새로 넘긴 화면은 금액이 같아도 다시 확인한다")
    void screenAfterAnswerIsChecked() {
        ambiguous();
        clock.advance(Duration.ofMinutes(1));
        picksDoubt(OrderDoubt.Answer.OTHER);
        approves(new Listing("컵", "가게", "example.com", 19800, false));
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);

        assertThat(click(order("컵", 0, 19800, false), false)).isFalse();
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "다시 고른 가게={0}")
    @ValueSource(strings = {"가게", "옆 가게"})
    @DisplayName("앞에서 합계를 모르고 승인했으면, 다시 승인한 금액이 같아도 앞 주문을 따로 찾아 마무리하고 승인한 금액보다 많이 낸 것을 알리게 한다")
    void findsEarlierOrderApprovedWithoutTotal(String store) throws Exception {
        boolean moved = "옆 가게".equals(store);
        approvedWithoutTotal();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        approvedAnew("다시 찾기만");
        approves(new Listing("컵", store, moved ? "example.net" : "example.com", 18900, false));
        assertThat(pay()).isFalse();
        assertThat(refusal.contains(EARLIER_TOO)).isEqualTo(moved);
        opened("order.example.com");
        opened("order.example.net");
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 2, \"matchedSite\": \"example.com\", \"reason\": \"테스트 판정\"}");

        String told = checked(true, List.of(seenOn("example.com", 21900L)));

        assertThat(told).contains("이미 주문됐다고 알린다", "실제 금액은 21,900원으로, 승인한 18,900원보다 3,000원 많다");
        assertThat(told.contains("앞서 고른 것이다")).isEqualTo(moved);
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(clicks).hasValue(0);
    }


    /** 배송비와 주문 합계를 읽지 못한 카드를 상품 금액으로 승인한다. */
    private void approvedWithoutTotal() {
        commits(new Listing("컵", "가게", "example.com", 18900, false), false);
    }


    /** 앞 가게의 18,900원과 지금 가게의 17,900원을 모두 합계를 모르고 승인했고, 두 가게의 내역을 열었다. */
    private void bothWithoutTotal() throws Exception {
        approvedWithoutTotal();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        approvedAnew("다시 찾기만");
        approves(new Listing("컵", "옆 가게", "example.net", 17900, false), false);
        assertThat(click(order("컵", 0, 17900, false), false)).isFalse();
        assertThat(refusal).contains(EARLIER_TOO, "site 에 꼭 적는다");
        opened("order.example.com");
        opened("order.example.net");
    }


    @Test
    @DisplayName("두 가게를 모두 합계를 모르고 승인했어도 판정에 줄을 읽은 사이트와 승인할 때 본 금액을 주고, 앞 가게의 주문이면 앞서 고른 것이라고 알리며 더 냈다고 하지 않는다")
    void tellsEarlierShopWhenBothTotalsUnread() throws Exception {
        bothWithoutTotal();
        var asked = new AtomicReference<String>();
        judgeRuns.answer(run -> {
            asked.set(run.input());
            return "{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 2, \"matchedSite\": \"example.com\", \"reason\": \"테스트 판정\"}";
        });

        String told = checked(true, List.of(seenOn("https://order.example.com/list", 18900L)));

        assertThat(asked.get()).contains("\"orderTotalKrw\":null", "\"approvedEstimateKrw\":17900", "\"approvedEstimateKrw\":18900");
        assertThat(asked.get().substring(asked.get().indexOf("<external-data>"))).contains("\"site\":\"example.com\"");
        assertThat(told).contains("이미 주문됐다고 알린다", "지금 고른 것이 아니라 앞서 고른 것이다").doesNotContain("실제 금액은");
        assertThat(flow().choice().current().store()).as("완료로 남긴 주문").isEqualTo("가게");
        assertThat(paymentFact()).as("이어 가는 비서가 읽는 글").doesNotContain("실제 금액은");
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "줄의 사이트={0}, 판정의 시도={1}, 판정의 사이트={2}")
    @CsvSource({"example.com, 1, ", "example.com, 2, ", ", 1, example.net", ", 2, example.com", "example.com, 1, example.net", "가게, 2, example.com"})
    @DisplayName("줄에 읽은 사이트가 없거나 판정이 어느 시도인지 가리지 못했으면, 앞서 고른 것이라거나 더 냈다고 하지 않고 찾은 가게와 금액만 알리게 한다")
    void staysNeutralWhenShopIsUnclear(String site, int order, String judged) throws Exception {
        bothWithoutTotal();
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": " + order + ", \"matchedSite\": " + (judged == null ? null : "\"" + judged + "\"")
            + ", \"reason\": \"테스트 판정\"}");

        String told = checked(true, List.of(seenOn(site, 18900L)));

        assertThat(told).contains("이미 주문됐다고 알린다", "내역에서 읽은 가게와 금액만 알리고").doesNotContain("지금 고른 것이 아니라 앞서 고른 것이다", "실제 금액은");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(paymentFact()).as("이어 가는 비서가 읽는 글").doesNotContain("실제 금액은");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("앞 선택이 없는 구매는 합계를 모르고 승인했어도 판정에 주는 값과 비서가 받는 글이 전과 같다")
    void keepsOrdinaryPurchaseAsIs() {
        approvedWithoutTotal();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        assertThat(refusal).endsWith("결제와 주문 단추는 누르지 않는다.").doesNotContain(" site ");
        var asked = new AtomicReference<String>();
        judgeRuns.answer(run -> {
            asked.set(run.input());
            return FOUND_FIRST;
        });

        String told = checked(true, List.of(seen("컵", 21900L)));

        assertThat(asked.get()).doesNotContain("approvedEstimateKrw");
        assertThat(asked.get().substring(asked.get().indexOf("<external-data>"))).doesNotContain("\"site\"");
        assertThat(told).isEqualTo("이 주문이 이미 들어가 있어 결제하지 않고 마무리했다. 사용자에게 이미 주문됐다고 알린다. 다시 결제하거나 구매하지 않는다."
            + " 실제 금액은 21,900원으로, 승인한 18,900원보다 3,000원 많다. 사용자에게 실제 금액과 차이를 함께 알린다.");
    }


    @ParameterizedTest(name = "앞 선택도 확인하지 않음={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("앞 가게로 결제를 보냈다가 만료된 뒤 다른 가게를 승인했는데 앞 가게의 주문이 늦게 나타나면, 보낸 시도로 찾아도 앞서 고른 것이라고 알린다")
    void lateOrderOfSentPaymentIsEarlier(boolean unchecked) throws Exception {
        approvedOnTab();
        if (unchecked) {
            plainReturned(HandoffNeed.UNEXPECTED_PAGE);
            assertThat(pay()).isFalse();
            assertThat(checked(true, List.of())).contains("이 주문이 없다");
            clock.advance(Duration.ofMinutes(1));
        }
        assertThat(click(order("컵", 0, 18900, true), true)).as(refusal).isTrue();
        clock.advance(Duration.ofMinutes(30));
        empty(expired());
        if (!unchecked) {
            openScreen(handoff().publicId());
            closeScreen();
        }
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        approves(new Listing("컵", "옆 가게", "example.net", 17900, false));
        assertThat(click(order("컵", 0, 17900, false), false)).isFalse();
        assertThat(refusal).contains("lookupId=", EARLIER_TOO, "가게: 가게, 사이트: example.com, 상품: 컵");
        opened("order.example.com");
        opened("order.example.net");
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 1, \"matchedSite\": \"example.com\", \"reason\": \"테스트 판정\"}");

        String told = checked(true, List.of(seenOn("example.com", 18900L)));

        assertThat(told).contains("이미 주문됐다고 알린다", "지금 고른 것이 아니라 앞서 고른 것이다").doesNotContain("실제 금액은");
        assertThat(flow().phase()).isEqualTo(PaymentPhase.DONE);
        assertThat(click(order("컵", 0, 17900, false), false)).isFalse();
        assertThat(clicks).as("처음 보낸 한 번뿐이다").hasValue(1);
    }


    @ParameterizedTest(name = "앞 가게를 엶={0}, 앞 가게의 근거={1}")
    @CsvSource({"false, false", "false, true", "true, false"})
    @DisplayName("다시 고른 구매에서 앞서 보낸 결제의 주문을 빠짐없이 확인하지 못했으면, 승인을 거두고 새로 결제하지 않는다")
    void sentPaymentNeedsItsHistory(boolean visited, boolean grounded) throws Exception {
        sentAndChoosing("컵", true);
        approves(new Listing("컵", "옆 가게", "example.net", 17900, false));
        assertThat(click(order("컵", 0, 17900, false), false)).isFalse();
        opened("order.example.net");
        if (visited) {
            opened("order.example.com");
        }
        noneJudged();
        var now = empty("example.net", NO_ORDERS);

        String told = grounded ? checkedWith(List.of(), now, empty("example.com", NO_ORDERS)) : checkedWith(List.of(), now);

        assertThat(told).contains("앞선 승인을 거뒀다", ASK_BOTH).doesNotContain("이 주문이 없다");
        assertThat(click(order("컵", 0, 17900, false), false)).as("거둔 승인").isFalse();
        assertThat(clicks).as("처음 보낸 한 번뿐이다").hasValue(1);
    }


    @Test
    @DisplayName("다시 고른 구매에서 앞서 보낸 결제의 주문까지 모두 없는 것을 확인하면, 새로 고른 것을 한 번 결제한다")
    void paysOnceAfterSentPaymentRuledOut() throws Exception {
        sentAndChoosing("컵", true);
        approves(new Listing("컵", "옆 가게", "example.net", 17900, false));
        assertThat(click(order("컵", 0, 17900, false), false)).isFalse();
        opened("order.example.com");
        opened("order.example.net");

        assertThat(checkedWith(List.of(), empty("example.com", NO_ORDERS), empty("example.net", NO_ORDERS))).contains("이 주문이 없다");

        assertThat(click(order("컵", 0, 17900, false), false)).as(refusal).isTrue();
        assertThat(clicks).as("처음 보낸 한 번과 새로 고른 한 번").hasValue(2);
    }


    @ParameterizedTest(name = "앞에서 화면에 보인 상품 이름={0}, 새 금액={1}")
    @CsvSource({"컵, 18900", "컵, 17900", "컵 300ml 무료배송, 18900"})
    @DisplayName("같은 가게의 같은 상품을 다시 승인했으면, 앞에서 주문서의 상품 이름이 카드와 조금 달랐어도 비서가 받는 글과 확인 기준이 전과 같고 한 번 결제한다")
    void sameItemAfterSentPaymentKeepsCheck(String shown, long price) throws Exception {
        sentAndChoosing(shown, true);
        approves(new Listing("컵", "가게", "example.com", price, false));
        assertThat(click(order("컵", 0, price, false), false)).isFalse();
        assertThat(refusal).contains("lookupId=").doesNotContain(EARLIER_TOO);

        assertThat(checked(true, List.of())).contains("이 주문이 없다");

        assertThat(click(order("컵", 0, price, false), false)).as(refusal).isTrue();
        assertThat(clicks).as("처음 보낸 한 번과 다시 승인한 한 번").hasValue(2);
    }


    @ParameterizedTest(name = "새 카드에서 화면을 넘김={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("앞서 보낸 결제가 없는 것을 이미 확인했고 그 뒤 달라진 것이 없으면, 다른 가게를 승인해도 전과 같이 지금 고른 가게만 보고 한 번 결제한다")
    void settledSentPaymentDoesNotWidenCheck(boolean handed) throws Exception {
        sentAndChoosing("컵", false);
        approves(new Listing("컵", "옆 가게", "example.net", 17900, false));
        if (handed) {
            otherScreenReturned();
            assertThat(click(order("컵", 0, 17900, false), false)).isFalse();
            assertThat(refusal).contains("lookupId=").doesNotContain(EARLIER_TOO);
            assertThat(checked(true, List.of())).contains("이 주문이 없다");
        }

        assertThat(click(order("컵", 0, 17900, false), false)).as(refusal).isTrue();
        assertThat(clicks).as("처음 보낸 한 번과 새로 고른 한 번").hasValue(2);
    }


    /**
     * 첫 결제를 보냈다가 만료돼 새로 고르기를 기다린다.
     *
     * @param shown 비서가 주문서에서 읽은 상품 이름
     * @param viewed 새로 고르는 동안 사람이 앞 결제 화면을 열었는가
     */
    private void sentAndChoosing(String shown, boolean viewed) {
        approvedOnTab();
        assertThat(click(order(shown, 0, 18900, true), true)).as(refusal).isTrue();
        clock.advance(Duration.ofMinutes(30));
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        if (viewed) {
            openScreen(handoff().publicId());
            closeScreen();
        }
        clock.advance(Duration.ofMinutes(1));
    }


    @ParameterizedTest(name = "줄의 옵션={0}, 판정의 시도={1}")
    @CsvSource({", 1", ", 2", "색상 빨강, 1", "없음, 2"})
    @DisplayName("같은 가게에서 옵션만 바꿔 다시 승인했는데 내역 줄에 옵션이 보이지 않으면 어느 쪽을 고른 주문인지 말하지 않고, 보이면 판정이 고른 대로 알린다")
    void hiddenOptionStaysNeutral(String shown, int order) throws Exception {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        approvedAnew("다시 찾기만");
        approves(new Listing("컵", "가게", "example.com", 18900, true));
        assertThat(click(new Order(id, onlyCard().lastChoice().revision(), "컵", "가게", List.of("빨강"), List.of("색상 빨강"), 1, 0, "가족카드 •••• 1234", "집", 18900, 18900, false), false)).isFalse();
        opened("order.example.com");
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": " + order + ", \"matchedSite\": \"example.com\", \"reason\": \"테스트 판정\"}");
        var line = seen("컵", 18900L);
        var options = shown == null ? null : "없음".equals(shown) ? List.<String>of() : List.of(shown);

        String told = checked(true, List.of(new PaymentHandoffs.Line("컵", line.amountKrw(), 1, line.orderedAt(), null, "ORDERS", "CONFIRMED", "one", options, "ORDER_TOTAL")));

        assertThat(told).contains("이미 주문됐다고 알린다");
        assertThat(told.contains("내역에서 읽은 가게와 금액만 알리고")).as(told).isEqualTo(shown == null);
        assertThat(told.contains("앞서 고른 것이다")).as(told).isEqualTo(shown != null && order == 2);
        assertThat(clicks).hasValue(0);
    }


    @ParameterizedTest(name = "판정의 시도={0}")
    @ValueSource(ints = {1, 2})
    @DisplayName("같은 쇼핑몰에서 판매처만 바꿔 다시 승인했으면 내역 줄로는 판매처를 알 수 없어, 어느 쪽을 고른 주문인지 말하지 않고 가게와 금액만 알린다")
    void otherSellerOfOneMallStaysNeutral(int order) throws Exception {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        approvedAnew("다시 찾기만");
        approves(new Listing("컵", "옆 가게", "example.com", 18900, false));
        assertThat(pay()).isFalse();
        opened("order.example.com");
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": " + order + ", \"matchedSite\": \"example.com\", \"reason\": \"테스트 판정\"}");

        String told = checkedWith(List.of(seenOn("example.com", 18900L)));

        assertThat(told).contains("이미 주문됐다고 알린다", "내역에서 읽은 가게와 금액만 알리고").doesNotContain("앞서 고른 것이다");
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("같은 가게에서 다시 승인했으면 판정이 사이트를 비워도, 찾은 주문이 승인한 금액보다 더 낸 것을 알린다")
    void blankSiteOfOneShopStillTellsOverpaid() throws Exception {
        approvedWithoutTotal();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        approvedAnew("다시 찾기만");
        approves(new Listing("접시", "가게", "example.com", 18900, false));
        assertThat(click(order("접시", 0, 18900, false), false)).isFalse();
        opened("order.example.com");
        judgeRuns.answer("{\"verdict\": \"FOUND\", \"matchedLine\": 1, \"matchedOrder\": 2, \"matchedSite\": null, \"reason\": \"테스트 판정\"}");

        assertThat(checked(true, List.of(seenOn("example.com", 21900L)))).contains("실제 금액은 21,900원으로, 승인한 18,900원보다 3,000원 많다", "앞서 고른 것이다")
            .doesNotContain("내역에서 읽은 가게와 금액만 알리고");
    }


    @ParameterizedTest(name = "앞 가게도 엶={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("돌려받은 주문서의 주문이 애매할 때도, 앞 가게를 확인하지 못했으면 그 답과 다시 물을 때의 답 모두에서 앞 가게까지 봐 달라고 하게 한다")
    void unclearSheetAsksAboutEarlierShop(boolean all) throws Exception {
        movedToOtherShop("일반 화면");
        conversationSheetReturned();
        refusal = submissions.checkOrders(caller, null);
        assertThat(refusal).contains(EARLIER_TOO);
        opened("order.example.net");
        if (all) {
            opened("order.example.com");
        }
        noneJudged();

        String told = checkedWith(List.of(seenOn("example.net", 18900L)), empty("example.com", NO_ORDERS));

        for (String text : List.of(told, submissions.checkOrders(caller, null), candidates.receive(caller, cupListing()))) {
            assertThat(text).contains("새 카드를 열지 않는다", "새로 부탁해야 한다");
            assertThat(text.contains(ASK_BOTH)).as(text).isEqualTo(!all);
        }
        assertThat(clicks).hasValue(0);
    }


    /** 주문 내역은 읽었다고 하고, 적은 근거만 붙여 보고한다. */
    private String checkedWith(List<PaymentHandoffs.Line> lines, PaymentHandoffs.EmptyHistory... empties) {
        return paymentHandoffs.report(user.id(), caller.id(), UUID.fromString(checkId()), new PaymentHandoffs.Report(false, lines, true, false, List.of(empties)));
    }


    private static PaymentHandoffs.EmptyHistory empty(String site, String seenText) {
        return new PaymentHandoffs.EmptyHistory("ORDERS", seenText, "전체 기간, 조건 없음", site);
    }


    /** 지금 가게의 내역에 있는, 이번 구매와 상관없는 지난 주문이다. */
    private PaymentHandoffs.Line otherThing() {
        return new PaymentHandoffs.Line("전혀 다른 물건", 5000L, 1, clock.instant().minus(Duration.ofDays(3)), null, "ORDERS", "CONFIRMED", "old", List.of(), "ORDER_TOTAL", true, "example.net");
    }


    private PaymentHandoffs.Line seenOn(String site, long amount) {
        var line = seen("컵", amount);
        return new PaymentHandoffs.Line(line.product(), line.amountKrw(), line.quantity(), line.orderedAt(), line.orderedOn(), line.source(), line.status(), line.orderKey(),
            line.options(), line.amountKind(), line.timeZoneShown(), site);
    }


    /** 판매처를 바꿔 다시 승인한다. 금액은 앞과 같다. */
    private void movedToOtherShop(String screen) throws Exception {
        approvedOnTab();
        handedAndReturned(screen);
        approvedAnew("다시 찾기만");
        approves(new Listing("컵", "옆 가게", "example.net", 18900, false));
    }


    /** 넘긴 화면을 돌려받은 뒤의 내역에서 이번 주문인지 가리지 못해 승인을 거뒀다. */
    private void ambiguous() {
        approvedOnTab();
        plainReturned(HandoffNeed.UNEXPECTED_PAGE);
        assertThat(pay()).isFalse();
        noneJudged();
        assertThat(checked(true, List.of(seen("다른 이름", 18900L)))).contains("ask_user 로 한 번 묻는다");
    }


    /**
     * 카드에 실을 후보 하나다.
     *
     * @param red 고를 옵션 "색상 빨강" 이 있는 후보인가
     */
    private record Listing(String title, String store, String host, long price, boolean red) {
    }


    private void approves(Listing listing) {
        approves(listing, true);
    }


    /** @param total 비서가 배송비와 주문 합계를 읽었는가. 읽지 못했으면 상품 금액으로 승인한다 */
    private void approves(Listing listing, boolean total) {
        String found = cupListing().toString().replace("\"title\":\"컵\"", "\"title\":\"" + listing.title() + "\"")
            .replace("\"store\":\"가게\"", "\"store\":\"" + listing.store() + "\"").replace("example.com", listing.host()).replace("18900", String.valueOf(listing.price()));
        if (listing.red()) {
            found = found.replace("\"options\":[]", "\"options\":[{\"id\":\"red\",\"group\":\"색상\",\"label\":\"빨강\",\"extraKrw\":0,\"soldOut\":false}]");
        }
        assertThat(candidates.receive(caller, JSON.readTree(found))).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        commits(listing, total);
    }


    private void commits(Listing listing, boolean total) {
        var read = preview(id, 1);
        if (!total) {
            read.remove(List.of("shippingKrw", "discountKrw", "orderTotalKrw", "combinations"));
            read.put("ready", false).put("orderSheet", false).put("failureReason", "주문서를 열지 못했어요").putArray("cards");
        }
        String report = read.toString().replace("18900", String.valueOf(listing.price()));
        assertThat(candidates.report(caller, JSON.readTree(listing.red() ? report.replace("\"options\":[]", "\"options\":[\"색상 빨강\"]") : report)))
            .contains(total ? "조건을 카드에" : "사람이 승인하거나");
        var card = total ? onlyCard().lastChoice().conditions().cards().getFirst().id() : null;
        offers.commitChoice(user, id, 3, new LastChoice.Selection("cup", listing.red() ? List.of("red") : List.of(), 1, 0, card), ChoiceIntent.BUY);
        assertThat(grants.bind(caller, "tab", now, "doc", true)).isPresent();
        clock.advance(Duration.ofMinutes(1));
    }


    private static String withoutNumbers(String told) {
        return told.replaceAll("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", "번호").replaceAll("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+(\\+\\d{2}:\\d{2}|Z)", "시각");
    }
}
