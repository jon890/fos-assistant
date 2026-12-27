package com.bifos.assistant.user.infra.projection;

import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.infra.repository.PurchaseReachRepository;

/** 사이트와 거기서 이른 구매 단계다. {@link PurchaseReachRepository#findOfGroup} 이 별칭으로 채우는 projection 이다. */
public interface SiteStageRow {

    String getSite();


    PurchaseStage getStage();
}
