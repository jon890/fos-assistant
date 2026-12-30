package com.bifos.assistant.followup.application.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 결제 할 일을 닫은 뒤 서버가 아는 구매의 사실이다. 결제가 됐는지는 담지 않는다. 그것은 서버도 모른다.
 *
 * @param product 닫은 할 일에 딸린 구매의 상품 이름. 주문서에서 읽지 못했으면 null
 * @param site 그 구매의 가게 이름. 읽지 못했으면 null
 * @param request 그 구매를 맡긴 사용자의 메시지. 비서가 대화의 어느 부탁을 닫은 것인지 이 글로 안다. 읽지 못했으면 null
 * @param work 그 구매를 맡은 일. 아직 끝나지 않았을 때만 준다. 함께 부탁한 다른 상품을 이어 갈 수 있다
 * @param ended 할 일과 함께 그 구매도 끝났는가. 사람이 결제 화면이나 새 승인 카드를 쥐고 있거나, 묶음을 끝내는 처리가 실패했으면 거짓이다
 * @param workPayments 같은 부탁에서 끝난 다른 결제
 * @param others 그 구매 말고 아직 끝나지 않은 그 사용자의 구매
 * @param openWorks 아직 끝나지 않은 다른 일 가운데 구매가 더 있는지 기록으로 알 수 없는 것
 * @param readAll 다른 구매를 기록에서 빠짐없이 찾아봤는가. 읽지 못한 결제가 있거나 비서가 대화에서 직접 하던 결제라 함께 부탁한 것을 모르면 거짓이다
 */
public record ClosedPayment(@Nullable String product, @Nullable String site, @Nullable Request request, @Nullable ClosedWork work, boolean ended,
    List<WorkPayment> workPayments, List<OpenPurchase> others, List<OpenWork> openWorks, boolean readAll) {

    public ClosedPayment {
        workPayments = List.copyOf(workPayments);
        others = List.copyOf(others);
        openWorks = List.copyOf(openWorks);
    }


    /** 그 구매를 맡은 일 말고는 진행 중이거나 기다리는 구매가 없는가. 기록만으로 알 수 없으면 거짓이다. */
    public boolean nothingElseActive() {
        return others.isEmpty() && openWorks.isEmpty() && readAll;
    }


    /**
     * 그 일에 다른 상품이 남았는지 비서가 부탁을 보고 답할 수 있는가. 부탁을 다 주지 못했거나 이름을 읽지 못한 결제가 있으면 이미 산 것을 남았다고 할 수 있어 거짓이다.
     */
    public boolean requestTells() {
        return readAll && product != null && request != null && request.whole() && workPayments.stream().allMatch(payment -> payment.product() != null)
            && others.stream().allMatch(other -> other.title() != null);
    }


    /** 상품과 부탁한 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ClosedPayment[ended=" + ended + ", workPayments=" + workPayments.size() + ", others=" + others.size() + "]";
    }


    /** @param whole 글 전체인가. 길어서 앞부분만 줬으면 거짓이다 */
    public record Request(String text, boolean whole) {

        /** 부탁한 글을 로그에 남기지 않는다. */
        @Override
        public String toString() {
            return "Request[whole=" + whole + "]";
        }
    }

    /** @param name 닫은 구매를 맡은 일의 이름. 읽지 못했으면 null */
    public record ClosedWork(@Nullable String name) {
    }

    /** @param product 상품 이름. 읽지 못했으면 null */
    public record WorkPayment(@Nullable String product, PaymentState state) {
    }

    /** 끝난 결제의 상태다. */
    public enum PaymentState {
        /** 결제를 확인했다. */
        CONFIRMED,
        /** 결과를 모른 채 끝났다. */
        UNKNOWN,
        /** 사용자가 닫았다. 결제됐는지는 모른다. */
        CLOSED
    }

    /** @param title 일의 이름. 읽지 못했으면 null */
    public record OpenWork(@Nullable String title) {
    }

    /**
     * 끝나지 않은 다른 구매 하나다.
     *
     * @param title 일이나 상품의 이름. 읽지 못했으면 null
     */
    public record OpenPurchase(@Nullable String title) {
    }
}
