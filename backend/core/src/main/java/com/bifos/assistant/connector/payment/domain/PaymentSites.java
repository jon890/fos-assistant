package com.bifos.assistant.connector.payment.domain;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 마지막 선택으로 결제를 낸 사이트와 그 내역을 읽은 사이트다. 내역에서 찾은 결제를 구매 단계 기록에 남길 사이트를 정한다
 * (docs/features/connectors/purchase-site-reach/design.md 의 「단계를 남기는 자리」). 결제가 들어갔는지는 여기서 정하지 않는다.
 *
 * @param attempts 시도마다 낸 사이트(등록 도메인). 시도와 순서와 길이가 같고, 정하지 못한 자리는 빈 글이다
 * @param read 그 내역 읽기에서 비서가 연 사이트. 서버가 도구 호출에 적은 값이다. 모르면 비어 있다
 */
public record PaymentSites(List<String> attempts, Set<String> read) {

    public static final PaymentSites NONE = new PaymentSites(List.of(), Set.of());


    public PaymentSites {
        attempts = List.copyOf(attempts);
        read = Set.copyOf(read);
    }


    /** 그 내역 읽기에서 시도한 사이트를 모두 열었는가. 정하지 못한 사이트가 있으면 열었는지 알 수 없어 거짓이다. */
    public boolean allRead() {
        return read.containsAll(attempts);
    }


    /**
     * 판정 모델이 어느 시도의 주문인지 가렸는가. 모델이 고른 번호는 바꾸지 않고, 가리지 못한 답을 어느 선택의 주문이라고 말하지 않게 하는 데만 쓴다. 모델이 사이트를 비웠거나
     * 고른 시도의 사이트와 다르게 적었으면 가리지 못한 것이다. 시도의 사이트가 여럿이면 그 줄을 읽은 사이트도 같아야 한다.
     *
     * @param order 판정 모델이 고른 시도의 번호(1부터). 고르지 못했으면 null
     * @param judged 판정 모델이 고른 사이트. 가리지 못했으면 null
     * @param line 비서가 그 줄을 읽었다고 적은 사이트. 적지 않았으면 null
     */
    public boolean identified(Integer order, String judged, String line) {
        return judged != null && order != null && order >= 1 && order <= attempts.size() && judged.equals(attempts.get(order - 1))
            && (Set.copyOf(attempts).size() == 1 || judged.equals(line));
    }


    /**
     * 찾은 결제를 낸 시도의 자리(0부터)다. 가릴 수 없으면 빈 값이고 그때는 실제 결제를 기록하지 않는다.
     *
     * <p>시도가 모두 한 사이트면 그 사이트다. 여럿이면 판정 모델이 고른 사이트가 모델이 고른 시도의 사이트와 같을 때만 받는다. 주문 내역에서 찾았으면 그 읽기에서 연
     * 사이트여야 하고, 연 사이트를 모르면 받지 않는다. 읽은 사이트가 하나뿐이어도 판정이 고르지 않았으면 받지 않는다. 한 사이트의 주문 내역에 다른 쇼핑몰의 주문이
     * 함께 보일 수 있기 때문이다.
     *
     * @param result 서버가 받아들인 대조 결과
     * @param order 판정 모델이 고른 시도의 번호(1부터). 고르지 못했으면 null
     * @param judged 판정 모델이 고른 사이트. 가리지 못했으면 null
     */
    public Optional<Integer> paidAttempt(PaymentOrderMatch.Result result, Integer order, String judged) {
        if (attempts.contains("")) {
            return Optional.empty();
        }
        if (Set.copyOf(attempts).size() == 1) {
            return Optional.of(attempts.size() - 1);
        }
        boolean agreed = judged != null && order != null && order >= 1 && order <= attempts.size() && judged.equals(attempts.get(order - 1));
        return agreed && (result != PaymentOrderMatch.Result.FOUND || read.contains(judged)) ? Optional.of(order - 1) : Optional.empty();
    }
}
