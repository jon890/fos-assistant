package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.handoff.application.HandoffLoginTurns;
import com.bifos.assistant.connector.payment.application.dto.PaymentJudgeSeat;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 결제 화면을 판단하는 동안 카드를 띄운 일의 브라우저 차례 자리를 지킨다(docs/features/browser/browser-lock/design.md 의 「카드를 닫기 전의 표시」). 사람이 결제를
 * 마치면 카드는 바로 닫히고 판단은 다른 스레드에서 돈다. 그 사이 자리를 놓으면 기다리던 다른 일이 브라우저를 받아 주문 내역 읽기가 밀린다.
 */
@Component
@RequiredArgsConstructor
class PaymentJudgeSeats {

    private final HandoffLoginTurns turns;
    private final PaymentJudgeExecutor executor;
    /** 묶음마다 맡긴 판단이 끝날 때 놓을 자리다. 판단이 끝나면 칸을 지운다. */
    private final Map<Long, Queue<PaymentJudgeSeat>> judging = new ConcurrentHashMap<>();


    /** 카드를 닫기 전에 그 카드를 띄운 일의 자리를 붙잡는다. 줄에 없는 일이면 비었다. */
    Optional<PaymentJudgeSeat> hold(Long userId, Long originExecutionId) {
        return turns.hold(userId, originExecutionId).map(hold -> new PaymentJudgeSeat(userId, hold));
    }


    void release(PaymentJudgeSeat seat) {
        turns.release(seat.userId(), seat.hold());
    }


    /**
     * 판단을 맡기고, 판단 뒤의 처리까지 끝나면 자리를 놓는다. 판단이 예외로 끝나거나 실행기가 받지 않아도 놓는다.
     *
     * @param held 판단이 끝날 때까지 지킬 자리. 카드를 닫지 않는 판단이면 비었다
     */
    void submit(Long rootId, Optional<PaymentJudgeSeat> held, Runnable judge) {
        Queue<PaymentJudgeSeat> seats = new ConcurrentLinkedQueue<>();
        held.ifPresent(seats::add);
        judging.put(rootId, seats);
        boolean accepted = false;
        try {
            accepted = executor.submit(() -> {
                try {
                    judge.run();
                } finally {
                    ended(rootId, seats);
                }
            });
        } finally {
            if (!accepted) {
                ended(rootId, seats);
            }
        }
    }


    /**
     * 카드를 열 때 시작한 판단이 아직 돌면 그 판단이 끝날 때 자리를 놓게 한다. 마침은 도는 판단이 이어받아 처리하므로 새 판단을 맡기지 않는다.
     *
     * @return 도는 판단에 맡겼으면 참. 거짓이면 부른 쪽이 놓는다
     */
    boolean join(Long rootId, PaymentJudgeSeat seat) {
        return judging.computeIfPresent(rootId, (id, seats) -> {
            seats.add(seat);
            return seats;
        }) != null;
    }


    private void ended(Long rootId, Queue<PaymentJudgeSeat> seats) {
        // 같은 묶음의 다음 판단이 이미 자기 칸을 넣었으면 그 칸은 남긴다
        judging.computeIfPresent(rootId, (id, current) -> current == seats ? null : current);
        for (PaymentJudgeSeat seat = seats.poll(); seat != null; seat = seats.poll()) {
            release(seat);
        }
    }
}
