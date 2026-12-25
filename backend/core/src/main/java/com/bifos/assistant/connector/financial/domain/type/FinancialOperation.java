package com.bifos.assistant.connector.financial.domain.type;

/** 금융 실행의 동작이다. 상수 이름이 summary 의 {@code operation} 칸과 의도 키에 그대로 들어가므로 바꾸지 않는다. */
public enum FinancialOperation {
    CREATE,
    MODIFY,
    CANCEL
}
