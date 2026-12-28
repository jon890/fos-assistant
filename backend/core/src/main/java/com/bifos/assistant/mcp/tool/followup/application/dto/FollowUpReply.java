package com.bifos.assistant.mcp.tool.followup.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 할 일을 끝냈거나 확인 카드로 사람에게 넘긴 결과다.
 *
 * @param link 끝낸 할 일을 볼 화면. 카드를 띄웠으면 없다
 * @param closedPurchase 닫은 결제 할 일에 딸린 구매. 결제 할 일이 아니거나 사실을 읽지 못했으면 없다
 * @param otherOpenPurchases 그 구매 말고 끝나지 않은 구매. 남은 것이 없으면 빈 목록이고, 사실을 읽지 못했으면 없다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FollowUpReply(FollowUpReplyStatus status, String message, @JsonProperty("follow_up") FollowUpItem followUp, @Nullable String link,
    @JsonProperty("closed_purchase") @Nullable ClosedPurchase closedPurchase,
    @JsonProperty("other_open_purchases") @Nullable List<OpenPurchase> otherOpenPurchases) {

    public FollowUpReply(FollowUpReplyStatus status, String message, FollowUpItem followUp, @Nullable String link) {
        this(status, message, followUp, link, null, null);
    }


    /** @param ended 할 일과 함께 끝났으면 참, 사람이 결제 화면이나 승인 카드를 쥐고 있어 남았으면 거짓 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ClosedPurchase(@Nullable String product, @Nullable String site, boolean ended) {
    }

    /** @param title 일이나 상품의 이름. 읽지 못했으면 "이름을 읽지 못한 구매" 다 */
    public record OpenPurchase(String title) {
    }
}
