package com.bifos.assistant.mcp.tool.followup.application.dto;

import com.bifos.assistant.followup.application.dto.ClosedPayment;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 할 일을 끝냈거나 확인 카드로 사람에게 넘긴 결과다.
 *
 * @param link 끝낸 할 일을 볼 화면. 카드를 띄웠으면 없다
 * @param closedPurchase 닫은 결제 할 일에 딸린 구매. 결제 할 일이 아니거나 사실을 읽지 못했으면 없다
 * @param workPayments 그 구매를 맡은 일의 다른 결제 가운데 끝난 것. 없으면 뺀다
 * @param otherOpenPurchases 그 구매 말고 끝나지 않은 구매. 남은 것이 없으면 빈 목록이고, 사실을 읽지 못했으면 없다
 * @param otherOpenWorks 구매가 들었는지 모르는 끝나지 않은 다른 일. 없으면 뺀다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FollowUpReply(FollowUpReplyStatus status, String message, @JsonProperty("follow_up") FollowUpItem followUp, @Nullable String link,
    @JsonProperty("closed_purchase") @Nullable ClosedPurchase closedPurchase,
    @JsonProperty("work_payments") @Nullable List<WorkPayment> workPayments,
    @JsonProperty("other_open_purchases") @Nullable List<OpenPurchase> otherOpenPurchases,
    @JsonProperty("other_open_works") @Nullable List<OpenWork> otherOpenWorks) {

    public FollowUpReply(FollowUpReplyStatus status, String message, FollowUpItem followUp, @Nullable String link) {
        this(status, message, followUp, link, null, null, null, null);
    }


    /**
     * @param request 그 구매를 맡긴 사용자의 메시지
     * @param work 그 구매를 맡은 일의 이름. 아직 끝나지 않았을 때만 준다. 이름은 {@code agent_status} 의 {@code name} 과 같다
     * @param closed 할 일과 함께 닫혀 더 진행하지 않으면 참, 아직 닫히지 않았으면 거짓. 결제가 됐다는 뜻이 아니다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ClosedPurchase(@Nullable String product, @Nullable String site, @Nullable String request, @Nullable String work, boolean closed) {

        /** 상품과 부탁한 글을 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "ClosedPurchase[closed=" + closed + "]";
        }
    }

    /** @param product 상품의 이름. 읽지 못했으면 "이름을 읽지 못한 구매" 다 */
    public record WorkPayment(String product, ClosedPayment.PaymentState state) {
    }

    /** @param title 일의 이름. 읽지 못했으면 "이름을 읽지 못한 일" 이다 */
    public record OpenWork(String title) {
    }

    /** @param title 일이나 상품의 이름. 읽지 못했으면 "이름을 읽지 못한 구매" 다 */
    public record OpenPurchase(String title) {
    }
}
