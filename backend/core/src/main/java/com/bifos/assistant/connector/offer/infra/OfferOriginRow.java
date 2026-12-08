package com.bifos.assistant.connector.offer.infra;

/** 카드의 주인과 카드를 띄운 실행이다. {@link ProductOfferRepository#findOwnerAndOriginByPublicId} 의 줄이다. */
public interface OfferOriginRow {

    Long getUserId();


    Long getOriginExecutionId();
}
