package com.bifos.assistant.connector.payment.domain;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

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


    /**
     * 찾은 결제를 낸 시도의 자리(0부터)다. 가릴 수 없으면 빈 값이고 그때는 실제 결제를 기록하지 않는다.
     *
     * <p>시도가 모두 한 사이트면 그 사이트다. 주문 내역에서 찾았고 그 읽기에서 연 사이트가 시도한 사이트 가운데 하나뿐이면 그 사이트다. 한 사이트의 주문 내역에는 그
     * 사이트의 주문만 보이기 때문이다. 결제 내역은 여러 사이트의 결제가 함께 보일 수 있어 이렇게 좁히지 않는다. 그래도 여럿이면 판정 모델이 고른 사이트를 쓰되 시도한
     * 사이트(주문 내역이면 그 읽기에서 연 사이트)일 때만 받는다.
     *
     * @param result 서버가 받아들인 대조 결과
     * @param judged 판정 모델이 고른 사이트. 가리지 못했으면 null
     */
    public Optional<Integer> paidAttempt(PaymentOrderMatch.Result result, String judged) {
        if (attempts.contains("")) {
            return Optional.empty();
        }
        Set<String> candidates = new TreeSet<>(attempts);
        if (result == PaymentOrderMatch.Result.FOUND && candidates.stream().anyMatch(read::contains)) {
            candidates.retainAll(read);
        }
        if (candidates.size() == 1) {
            return Optional.of(attempts.lastIndexOf(candidates.iterator().next()));
        }
        return judged != null && candidates.contains(judged) ? Optional.of(attempts.lastIndexOf(judged)) : Optional.empty();
    }
}
