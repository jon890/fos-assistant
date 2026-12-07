package com.bifos.assistant.connector.financial.application.dto;

import com.bifos.assistant.connector.financial.application.ConnectorExecutionSnapshot;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 타입과 키를 검증한 보호 선언이다. 선언이 있다는 이유만으로 금융 호출을 허용하지 않는다.
 *
 * @param kinds 도구가 받는 summary 종류. 선언하지 않은 도구는 일반 주문이다
 * @param consentArgs 참으로 보낼 때 카드에 경고를 표시해야 하는 인자 이름
 */
public record ConnectorExecutionGuardContract(
    String protocol,
    String prepareTool,
    List<ScopeField> scopeFields,
    Map<String, String> operations,
    Map<String, String> kinds,
    List<String> consentArgs) {
    public ConnectorExecutionGuardContract {
        scopeFields = List.copyOf(scopeFields);
        operations = Map.copyOf(operations);
        kinds = Map.copyOf(kinds);
        consentArgs = List.copyOf(consentArgs);
    }


    /** 검증 분기는 prepare 가 낸 summary 가 아니라 이 값이 정한다. */
    public String kind(String tool) {
        return kinds.getOrDefault(tool, ConnectorExecutionSnapshot.ORDER);
    }


    /** 주문서 준비 선언인가. 그 선언의 실행 도구는 모두 위험도 {@code PURCHASE} 이고 scope 가 없다(ADR-20261113 / purchase-checkout). */
    public boolean checkout() {
        return kinds.containsValue(ConnectorExecutionSnapshot.CHECKOUT);
    }


    /** 최종 승인으로만 여는 결제 도구다. 보호 선언은 하나만 허용한다. */
    public Optional<String> paymentTool() {
        return kinds.entrySet().stream()
            .filter(entry -> ConnectorExecutionSnapshot.PAYMENT.equals(entry.getValue()))
            .map(Map.Entry::getKey)
            .findFirst();
    }


    public record ScopeField(String arg, String field) {
    }
}
