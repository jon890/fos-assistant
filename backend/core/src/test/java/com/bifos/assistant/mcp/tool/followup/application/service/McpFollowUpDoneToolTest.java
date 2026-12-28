package com.bifos.assistant.mcp.tool.followup.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.dto.ClosedPayment.OpenPurchase;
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
    @DisplayName("닫은 결제 할 일의 구매가 함께 끝났고 남은 구매가 없으면 도구 답이 둘을 모두 알린다")
    void tellsEndedPurchaseAndNothingLeft() {
        String reply = reply(new ClosedPayment("물티슈", "샘물장터", "라벤더 물티슈를 따로 새로 사 줘", "물티슈 구매", true, List.of()));

        assertThat(reply).contains("\"closed_purchase\":{\"product\":\"물티슈\",\"site\":\"샘물장터\",\"request\":\"라벤더 물티슈를 따로 새로 사 줘\",\"work\":\"물티슈 구매\",\"closed\":true}", "\"other_open_purchases\":[]",
            "할 일과 함께 닫혀 비서가 더 진행하지 않는다", "이 구매를 맡긴 사용자의 메시지다", "정리하는 동안 진행 중으로 보이고, 따로 맡긴 구매가 아니다", "남은 것은 없다");
    }


    @Test
    @DisplayName("다른 구매가 남아 있으면 그 이름을 주고 그대로 남아 있다고 알린다")
    void tellsOtherPurchaseLeft() {
        String reply = reply(new ClosedPayment("물티슈", "샘물장터", null, null, true, List.of(new OpenPurchase("세제 구매"), new OpenPurchase(null))));

        assertThat(reply).contains("\"other_open_purchases\":[{\"title\":\"세제 구매\"},{\"title\":\"이름을 읽지 못한 구매\"}]", "닫지 않아 그대로 남아 있다")
            .doesNotContain("남은 것은 없다", "정리하는 동안");
    }


    @Test
    @DisplayName("사람이 결제 화면을 열어 두어 구매가 끝나지 않았으면 끝났다고 하지 않는다")
    void tellsPurchaseStillOpen() {
        assertThat(reply(new ClosedPayment("물티슈", null, null, "물티슈 구매", false, List.of()))).contains("\"closed\":false", "아직 닫히지 않았다").doesNotContain("함께 닫혀", "정리하는 동안");
    }


    @Test
    @DisplayName("구매의 사실을 읽지 못했으면 끝났다거나 남은 구매가 없다고 하지 않고 할 일을 닫았다고만 알린다")
    void saysNothingAboutUnreadPurchase() {
        assertThat(reply(null)).contains("할 일을 닫았고").doesNotContain("closed_purchase", "other_open_purchases", "남은 것은 없다");
    }


    private static String reply(ClosedPayment payment) {
        var rights = mock(FollowUpRights.class);
        when(rights.rightOf(any(), any())).thenReturn(new FollowUpRight(FollowUpRight.Run.DIRECT, null));
        var requests = mock(FollowUpAgentRequests.class);
        var closed = new FollowUpSnapshot(UUID.randomUUID(), 1L, null, "물티슈 결제 마치기", null, false, FollowUpStatus.DROPPED, false, null, NOW, NOW, NOW,
            NOW, false, false, false, null, null);
        when(requests.finish(any(), anyString())).thenReturn(new FollowUpFinish(FollowUpFinish.Status.CLOSED, List.of(closed), payment));
        var time = mock(ServiceTimeProperties.class);
        when(time.zone()).thenReturn(ZoneId.of("Asia/Seoul"));
        var tool = new McpFollowUpDoneTool(rights, requests, mock(FollowUpConfirmCards.class), mock(BrowserToolSites.class), mock(FollowUpChatStarts.class),
            new FollowUpReplies(time), time);
        return tool.call(mock(McpCaller.class, RETURNS_DEEP_STUBS), new FollowUpDoneArguments(closed.publicId().toString(), null, null, null, "닫아 줘")).text();
    }
}
