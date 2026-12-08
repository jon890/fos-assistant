package com.bifos.assistant.connector.offer.infra;

import com.bifos.assistant.connector.offer.domain.ProductOffer;

/** 하위 작업이 띄운 카드 한 장과 그 하위 작업 번호다. {@link ProductOfferRepository#findOfSubtasks} 의 줄이다. */
public interface SubtaskOfferRow {

    ProductOffer getOffer();


    Long getSubtaskId();
}
