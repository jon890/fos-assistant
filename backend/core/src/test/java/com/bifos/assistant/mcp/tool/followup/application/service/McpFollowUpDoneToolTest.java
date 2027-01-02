package com.bifos.assistant.mcp.tool.followup.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.dto.ClosedPayment.ClosedWork;
import com.bifos.assistant.followup.application.dto.ClosedPayment.OpenPurchase;
import com.bifos.assistant.followup.application.dto.ClosedPayment.OpenWork;
import com.bifos.assistant.followup.application.dto.ClosedPayment.PaymentState;
import com.bifos.assistant.followup.application.dto.ClosedPayment.Request;
import com.bifos.assistant.followup.application.dto.ClosedPayment.WorkPayment;
import com.bifos.assistant.followup.application.dto.ClosedPayment;
import com.bifos.assistant.followup.application.dto.FollowUpFinish;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.followup.application.FollowUpRights;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpDoneArguments;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpRight;
import com.bifos.assistant.mcp.tool.followup.application.support.FollowUpReplies;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결제 할 일을 닫은 도구의 답이 그 구매와 남은 구매를 사실대로 알리는지 본다. */
class McpFollowUpDoneToolTest {
    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");


    @Test
    @DisplayName("구매를 맡은 일이 끝나지 않았으면 남은 구매가 없다고 단정하지 않고, 사용자의 부탁을 보고 답하게 한다")
    void letsAssistantReadRequest() {
        String reply = reply(new ClosedPayment("물티슈", "샘물장터", new Request("라벤더 물티슈를 따로 새로 사 줘", true), new ClosedWork("물티슈 구매"), true, List.of(), List.of(), List.of(), true));

        assertThat(reply).contains("\"closed_purchase\":{\"product\":\"물티슈\",\"site\":\"샘물장터\",\"request\":\"라벤더 물티슈를 따로 새로 사 줘\",\"work\":\"물티슈 구매\",\"closed\":true}", "\"other_open_purchases\":[]",
            "할 일과 함께 닫혀 비서가 더 진행하지 않는다", "진행 중으로 보이는 것만으로 구매가 남았다고 하지 않는다", "이 일 말고는", "request 와 그 대화에서 함께 부탁한 것을 보고 답한다",
            "무엇을 부탁했는지 알 수 없으면 더 있는지 모른다고 답한다").doesNotContain("다른 구매는 없다", "정리하", "work_payments\":");
    }


    @Test
    @DisplayName("같은 일에 이미 확인된 다른 결제가 있으면 그 이름과 상태를 주고 남은 구매로 말하지 않게 한다")
    void tellsPaidInSameWork() {
        String reply = reply(new ClosedPayment("물티슈", null, new Request("물티슈와 세제를 사 줘", true), new ClosedWork("두 건 구매"), true,
            List.of(new WorkPayment("세제", PaymentState.CONFIRMED)), List.of(), List.of(), true));

        assertThat(reply).contains("\"work_payments\":[{\"product\":\"세제\",\"state\":\"CONFIRMED\"}]", "이 결제들을 남은 구매라고 하거나 다시 사자고 하지 않는다", "request 와 그 대화에서");
    }


    @Test
    @DisplayName("부탁이 잘렸거나 읽지 못했거나 같은 일의 결제 이름을 읽지 못했으면 더 있는지 모른다고 하고, 부탁을 보고 없다고 하게 하지 않는다")
    void tellsUnknownWithoutWholeRequest() {
        var work = new ClosedWork(null);
        for (ClosedPayment payment : List.of(new ClosedPayment("물티슈", null, new Request("물티슈와…", false), work, true, List.of(), List.of(), List.of(), true),
            new ClosedPayment("물티슈", null, null, work, true, List.of(), List.of(), List.of(), true),
            new ClosedPayment("물티슈", null, new Request("둘 다 사 줘", true), work, true, List.of(new WorkPayment(null, PaymentState.UNKNOWN)), List.of(), List.of(), true))) {
            assertThat(reply(payment)).contains("없다고 하지 않고 모른다고 답한다", "\"work\":\"이름을 읽지 못한 일\"").doesNotContain("남은 구매는 없다", "다른 구매는 없다");
        }
    }


    @Test
    @DisplayName("구매를 맡은 일이 이미 끝났으면 진행 중이거나 기다리는 다른 구매가 없다고만 하고, 함께 부탁한 상품을 샀다고 읽히지 않게 한다")
    void tellsNothingActive() {
        assertThat(reply(new ClosedPayment("물티슈", null, new Request("물티슈와 세제를 사 줘", true), null, true, List.of(), List.of(), List.of(), true)))
            .contains("진행 중이거나 기다리는 다른 구매는 없다", "샀다는 뜻은 아니다").doesNotContain("남은 구매는 없다", "이 일이 이어 갈 수 있다");
    }


    @Test
    @DisplayName("다른 구매가 남아 있으면 그 이름을 주고 그대로 남아 있다고 알린다")
    void tellsOtherPurchaseLeft() {
        String reply = reply(new ClosedPayment("물티슈", "샘물장터", null, null, true, List.of(), List.of(new OpenPurchase("세제 구매"), new OpenPurchase(null)), List.of(), true));

        assertThat(reply).contains("\"other_open_purchases\":[{\"title\":\"세제 구매\"},{\"title\":\"이름을 읽지 못한 구매\"}]", "닫지 않아 그대로 남아 있다", "답에 그 이름도 알린다")
            .doesNotContain("다른 구매는 없다");
    }


    @Test
    @DisplayName("구매가 아직 닫히지 않았으면 닫혔다고 하지 않고 까닭을 짐작해 말하지 않는다")
    void tellsPurchaseStillOpen() {
        assertThat(reply(new ClosedPayment("물티슈", null, null, new ClosedWork("물티슈 구매"), false, List.of(), List.of(), List.of(), true)))
            .contains("\"closed\":false", "아직 닫히지 않았다").doesNotContain("함께 닫혀", "열어 두어");
    }


    @Test
    @DisplayName("구매 범위 없이 맡긴 다른 일이 남았으면 그 이름과 구매가 있는지 모른다는 사실을 준다")
    void tellsUnknownForOpenWork() {
        String reply = reply(new ClosedPayment("물티슈", null, null, null, true, List.of(), List.of(), List.of(new OpenWork("요금 두 건 내기"), new OpenWork(null)), true));

        assertThat(reply).contains("\"other_open_works\":[{\"title\":\"요금 두 건 내기\"},{\"title\":\"이름을 읽지 못한 일\"}]", "구매가 있는지는 서버 기록으로 알 수 없다",
            "그 일의 이름만 보고 남은 구매로 안내하지 않는다")
            .doesNotContain("다른 구매는 없다", "other_open_purchases");
    }


    @Test
    @DisplayName("닫은 구매나 열려 있는 다른 구매의 이름을 읽지 못하면 부탁에서 어느 상품이 남았는지 단정하지 않는다")
    void unnamedPurchasePreventsInferringRemainingProducts() {
        var work = new ClosedWork("두 건 구매");
        var request = new Request("물티슈와 세제를 사 줘", true);
        for (ClosedPayment payment : List.of(
            new ClosedPayment(null, null, request, work, true, List.of(), List.of(), List.of(), true),
            new ClosedPayment("물티슈", null, request, work, true, List.of(), List.of(new OpenPurchase(null)), List.of(), true))) {
            assertThat(reply(payment)).contains("없다고 하지 않고 모른다고 답한다").doesNotContain("그 상품의 이름과 함께 알린다");
        }
    }


    @Test
    @DisplayName("같은 일의 부탁이 온전해도 다른 결제를 읽지 못하면 이미 산 상품을 남은 구매로 안내하지 않는다")
    void unreadPaymentPreventsInferringRemainingProducts() {
        String reply = reply(new ClosedPayment("물티슈", null, new Request("물티슈와 세제를 사 줘", true), new ClosedWork("두 건 구매"), true,
            List.of(), List.of(), List.of(), false));

        assertThat(reply).contains("없다고 하지 않고 모른다고 답한다").doesNotContain("그 상품의 이름과 함께 알린다", "남은 구매는 없다");
    }


    @Test
    @DisplayName("다른 결제 하나를 읽지 못했으면 읽은 구매는 그대로 주고, 더 있는지는 모른다고 알린다")
    void tellsUnknownForUnreadPayment() {
        String none = reply(new ClosedPayment("물티슈", null, null, null, true, List.of(), List.of(), List.of(), false));
        String some = reply(new ClosedPayment("물티슈", null, null, null, true, List.of(), List.of(new OpenPurchase("세제 구매")), List.of(), false));

        assertThat(none).contains("이것 말고 남은 구매가 더 있는지는 서버 기록으로 알 수 없다").doesNotContain("다른 구매는 없다", "other_open_purchases");
        assertThat(some).contains("\"title\":\"세제 구매\"", "이것 말고 남은 구매가 더 있는지는 서버 기록으로 알 수 없다").doesNotContain("다른 구매는 없다");
    }


    @Test
    @DisplayName("구매의 사실을 읽지 못했으면 끝났다거나 남은 구매가 없다고 하지 않고 할 일을 닫았다고만 알린다")
    void saysNothingAboutUnreadPurchase() {
        assertThat(reply(null)).contains("할 일을 닫았고").doesNotContain("closed_purchase", "other_open_purchases", "다른 구매는 없다");
    }


    @Test
    @DisplayName("구매를 맡은 일이 끝났어도 앞 결제가 조건인 구매는 보류하고 독립 주문은 계속하도록 안내한다")
    void keepsPurchaseConditionsAfterWorkEnds() {
        var request = new Request("물티슈 결제가 확인되면 세제를 사고 휴지는 따로 사 줘", true);
        String result = reply(new ClosedPayment("물티슈", null, request, null, true, List.of(), List.of(new OpenPurchase("휴지")), List.of(), true));

        assertPurchaseConditions(result);
        assertThat(result).contains("휴지", "닫지 않아 그대로 남아 있다").doesNotContain("이 일이 이어 갈 수 있다");
    }


    @Test
    @DisplayName("결제 정보를 읽지 못해도 닫은 구매의 재시도를 금지하고 다른 구매의 선행 조건을 안내한다")
    void keepsPurchaseConditionsWithoutPaymentDetails() {
        assertPurchaseConditions(reply(null));
    }


    @Test
    @DisplayName("구매가 진행 중이면 원래 부탁을 읽었을 때와 읽지 못했을 때 모두 선행 조건을 한 번만 안내한다")
    void tellsPurchaseConditionsOnceForOpenWork() {
        var work = new ClosedWork("두 건 구매");
        var request = new Request("물티슈 결제가 확인되면 세제도 사 줘", true);

        assertPurchaseConditions(reply(new ClosedPayment("물티슈", null, request, work, true, List.of(), List.of(), List.of(), true)));
        assertPurchaseConditions(reply(new ClosedPayment("물티슈", null, null, work, true, List.of(), List.of(), List.of(), true)));
    }


    private static void assertPurchaseConditions(String result) {
        assertThat(result).contains("이 결제를 다시 하거나 새로 맡기지 않는다")
            .containsOnlyOnce("다른 상품에 선행 조건(예: 앞 결제 완료 확인)이 있으면 조건이 충족됐거나 사용자가 명시적으로 바꾼 경우에만 이어 간다")
            .containsOnlyOnce("할 일 닫기는 결제 완료가 아니며, 충족 여부를 모르면 보류하고 조회나 위임도 시작하지 않는다")
            .containsOnlyOnce("조건 없이 따로 부탁한 구매는 기존대로 처리한다");
    }


    private static String reply(ClosedPayment payment) {
        var rights = mock(FollowUpRights.class);
        when(rights.rightOf(any(), any())).thenReturn(new FollowUpRight(FollowUpRight.Run.DIRECT, null));
        var requests = mock(FollowUpAgentRequests.class);
        var closed = new FollowUpSnapshot(UUID.randomUUID(), 1L, null, "물티슈 결제 마치기", null, false, FollowUpStatus.DROPPED, false, null, NOW, NOW, NOW,
            NOW, false, false, false, null, null);
        when(requests.finish(any(), anyString(), any(), eq(FollowUpFinish.Source.DIRECT))).thenReturn(new FollowUpFinish(FollowUpFinish.Status.CLOSED, List.of(closed), payment));
        var time = mock(ServiceTimeProperties.class);
        when(time.zone()).thenReturn(ZoneId.of("Asia/Seoul"));
        var tool = new McpFollowUpDoneTool(rights, mock(TurnQuestions.class), requests, mock(FollowUpConfirmCards.class), mock(BrowserToolSites.class),
            mock(FollowUpChatStarts.class), new FollowUpReplies(time), time);
        return tool.call(mock(McpCaller.class, RETURNS_DEEP_STUBS), new FollowUpDoneArguments(closed.publicId().toString(), null, null, null, "닫아 줘")).text();
    }
}
