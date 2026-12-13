package com.bifos.assistant.connector.payment.application;

import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * 결제 넘기기의 화면 판단과 그 뒤 전이를 요청 밖에서 돌린다. 배포가 서버를 끝낼 때 진행 중인 판단을 20초까지 기다린다(무중단 배포의 「끊길 일」).
 *
 * <p>bean 으로 내지 않고 안에 둔다. {@code Executor} bean 이 생기면 Spring Boot 의 기본 작업 실행기가 물러난다.
 */
@Component
public class PaymentJudgeExecutor {

    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();


    public PaymentJudgeExecutor() {
        executor.setThreadNamePrefix("payment-judge-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(50);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.initialize();
    }


    public void submit(Runnable task) {
        executor.execute(task);
    }


    /** 지금 도는 판단 수다. 끊길 일 세기에 쓴다. */
    public int active() {
        return executor.getActiveCount();
    }


    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
