package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.approval.application.dto.FinancialPrepareStage;
import com.bifos.assistant.hermes.application.dto.ConnectorErrorDetail;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;

/** 금융 준비를 거절한 단계를 담은 거절이다. 오류 코드와 메시지는 {@link ConnectorFinancialProducer#rejected()} 와 같다. */
final class FinancialPrepareRejected extends ApiException {
    private final transient FinancialPrepareStage stage;
    /** 준비 도구가 선언된 코드로 거절했을 때 그 코드와 복구 어휘다. 그 밖의 거절은 null 이다. */
    private final transient ConnectorErrorDetail declared;


    FinancialPrepareRejected(FinancialPrepareStage stage) {
        this(stage, null);
    }


    FinancialPrepareRejected(FinancialPrepareStage stage, ConnectorErrorDetail declared) {
        super(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "financial preparation unavailable");
        this.stage = stage;
        this.declared = declared;
    }


    FinancialPrepareStage stage() {
        return stage;
    }


    Optional<ConnectorErrorDetail> declared() {
        return Optional.ofNullable(declared);
    }
}
