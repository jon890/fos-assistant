package com.bifos.assistant.orchestration.subtask.application.port;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import java.util.Optional;

/** 결과를 전할 때 같은 하위 작업의 카드에 기록한 후보 금액을 읽는다. 결제 판정이나 승인을 하지 않는다. */
public interface PurchaseComparisonReceipts {

    Optional<String> of(DelegatedSubtask task);
}
