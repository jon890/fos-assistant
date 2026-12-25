package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants.Bound;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 주문서와 선택은 모델이 비교한다. 서버가 보고받은 조건과 시도를 먼저 기록한 호출만 주문을 전송한다. */
public interface PurchaseSubmissions {
    record Order(UUID offerId, long revision, String product, String store, List<String> options, List<String> matchedOptions, int quantity,
        long pointsKrw, String card, String destination, long orderTotalKrw, long chargeKrw, Boolean humanConfirms) {
        public Order {
            options = List.copyOf(options);
            matchedOptions = List.copyOf(matchedOptions);
            if (offerId == null || revision < 1 || product == null || store == null || quantity < 1 || pointsKrw < 0
                || chargeKrw < 0 || orderTotalKrw < chargeKrw) {
                throw new IllegalArgumentException("invalid order");
            }
            pointsKrw = Math.min(pointsKrw, orderTotalKrw);
        }
    }

    record Claim(Long rootId, UUID attempt) {
    }

    final class ConfigurationMismatch extends RuntimeException {
    }

    /** 같은 사용자의 다른 구매가 제출 중이다. 이번 시도는 기록하지 않았다. */
    final class AnotherSubmitting extends RuntimeException {
    }


    /**
     * 제출 직전에 시도를 기록하고 누를 권한을 준다.
     *
     * @return 금액이 올라 사람의 확인을 기다리면 빈 값
     * @throws AnotherSubmitting 같은 사용자의 다른 구매가 제출 중이면
     */
    Optional<Claim> claim(AgentExecution caller, Bound bound, Order order);


    void notSent(AgentExecution caller, Claim claim);


    void sent(AgentExecution caller, Claim claim, String verificationTab);


    /** 그 실행의 범위에서 보낸 결제 제출이 결과를 기다리는가(주문 내역 확인 중 등). 늦게 뜬 결제 인증 화면을 결제로 볼지 정한다. */
    boolean awaitingResult(AgentExecution caller);


    /**
     * 보낸 결제 제출 뒤 늦게 뜨거나 다른 창에 뜬 결제 인증 화면을 그 결제 묶음의 인증 넘기기로 사람에게 넘긴다(사용자 결정 2026-12-15, 2026-12-16 "결제 비밀번호,
     * 키패드, 인증번호만 사람에게 넘긴다").
     *
     * @return 넘겼으면 참. 결과를 기다리는 제출이 없으면 거짓이다
     */
    boolean handVerification(AgentExecution caller, String tab);


    /** 보낸 결제 제출의 결제 창에서 결제 앱으로 요청까지 했다. 사람이 앱에서 승인할 차례로 같은 묶음에 넘긴다. 넘겼으면 참이다. */
    boolean handAppApproval(AgentExecution caller, String tab);


    /** 결제 창에서 요청 단추를 누른 뒤 새로 뜬 창이다. 사람이 그 창에서 이어 갈 차례로 같은 묶음에 넘긴다. 넘겼으면 참이다. */
    boolean handOpenedWindow(AgentExecution caller, String tab);


    /**
     * 요청 단추를 누른 뒤 이 결제의 것인지 확인하지 못한 다른 창이 떴다. 그 창이 아니라 결제 창을 같은 묶음에 넘긴다. 넘겼으면 참이다.
     *
     * @param otherSites 그 다른 창의 등록 도메인. 모르면 빈 글이다
     */
    boolean handBesideWindow(AgentExecution caller, String tab, String otherSites);
}
