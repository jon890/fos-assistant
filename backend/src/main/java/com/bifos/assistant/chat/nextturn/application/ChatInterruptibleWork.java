package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.deploy.application.port.InterruptibleWork;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 대화로 전하려고 기다리는 위임 결과와 승인 결과를 끊길 일로 센다(무중단 배포 스펙 REQ3).
 *
 * <p>도는 turn 은 결과를 다시 전하는 turn 까지 {@code usage} 의 turn 자리와 실행 줄이 센다. 그래서 {@code DELIVERING} 묶음은 따로 세지 않는다.
 * 기동 정리가 닫지 못한 묶음이 남으면 배포가 늘 접히기 때문이다.
 */
@Component
@RequiredArgsConstructor
class ChatInterruptibleWork implements InterruptibleWork {
    private final DelegationWakeService wake;


    @Override
    public Map<String, Integer> count() {
        return Map.of("UNDELIVERED_RESULTS", wake.deliverableCount());
    }
}
