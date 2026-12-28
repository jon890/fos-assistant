package com.bifos.assistant.followup.application.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 결제 할 일을 닫은 뒤 서버가 아는 구매의 사실이다. 결제가 됐는지는 담지 않는다. 그것은 서버도 모른다.
 *
 * @param product 닫은 할 일에 딸린 구매의 상품 이름. 주문서에서 읽지 못했으면 null
 * @param site 그 구매의 가게 이름. 읽지 못했으면 null
 * @param request 그 구매를 맡긴 사용자의 메시지. 긴 글은 앞부분만 준다. 비서가 대화의 어느 부탁을 닫은 것인지 이 글로 안다. 읽지 못했으면 null
 * @param work 그 구매를 맡은 일의 이름. 결과를 정리하는 마무리 답이 남아 아직 진행 중으로 보일 때만 준다. 맡긴 일이 아니거나 이미 끝났거나 이름을 읽지 못했으면 null
 * @param ended 할 일과 함께 그 구매도 끝났는가. 사람이 결제 화면이나 새 승인 카드를 쥐고 있으면 거짓이다
 * @param others 그 구매 말고 아직 끝나지 않은 그 사용자의 구매
 */
public record ClosedPayment(@Nullable String product, @Nullable String site, @Nullable String request, @Nullable String work, boolean ended, List<OpenPurchase> others) {

    public ClosedPayment {
        others = List.copyOf(others);
    }


    /** 상품과 부탁한 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ClosedPayment[ended=" + ended + ", others=" + others.size() + "]";
    }


    /**
     * 끝나지 않은 다른 구매 하나다.
     *
     * @param title 일이나 상품의 이름. 읽지 못했으면 null
     */
    public record OpenPurchase(@Nullable String title) {
    }
}
