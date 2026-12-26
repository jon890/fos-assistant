package com.bifos.assistant.mcp.tool.payment.application.dto;

import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffs;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * 비서가 읽은 내역의 보고다.
 *
 * @param lookupId 서버가 준 내역 읽기 번호. 없으면 대화의 "다시 찾기" 다
 * @param readable 지시한 내역을 모두 읽었는가
 * @param read 두 내역을 따로 읽은 표시. 지시가 적어 달라고 하지 않았으면 없다
 */
public record PaymentOrdersReport(@Nullable UUID lookupId, boolean readable, List<PaymentHandoffs.Line> orders, @Nullable Read read) {

    public PaymentOrdersReport {
        orders = List.copyOf(orders);
    }


    /** 내역마다 읽었는지다. */
    public record Read(boolean orders, boolean payments) {
    }
}
