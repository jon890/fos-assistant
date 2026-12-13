package com.bifos.assistant.connector.offer.application;

import com.bifos.assistant.connector.financial.application.dto.PurchasePaymentEvidence;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 결제 묶음의 다시 누르기가 주문서를 다시 준비할 때 부르는 입구다. 준비 규칙은 {@link CheckoutDrafts} 가 갖는다. */
@Service
@RequiredArgsConstructor
public class CheckoutRepreparation {
    private final CheckoutDrafts drafts;


    /** 트랜잭션 밖에서 부른다. 처음 승인과 같은 포인트 방식과 카드로 만든 새 증거다. 준비하지 못하면 빈 값이다. */
    public Optional<PurchasePaymentEvidence> reprepare(Long userId, Long productOfferId, PurchasePaymentEvidence approved) {
        return drafts.reprepare(userId, productOfferId, approved);
    }
}
