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


    /**
     * 플러그인 상태를 읽지 못한 일시 장애인가. 대시보드 호출이 던진 예외와, 그 호출을 감싼 연결 상태 단계의 거절이다. 연결 상태 단계는 상태가
     * 꺼졌을 때도 같은 거절이라 가르지 못한다. 그때도 기다림을 두면 수명이 끝낸다.
     */
    static boolean temporary(RuntimeException ex) {
        if (ex instanceof FinancialPrepareRejected rejected) {
            return rejected.stage() == FinancialPrepareStage.CONNECTOR_STATE;
        }
        return !(ex instanceof ApiException);
    }
}
