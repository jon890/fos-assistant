package com.bifos.assistant.connector.payment.application;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * 결제 넘기기의 화면 판단과 그 뒤 전이를 요청 밖에서 돌린다. 배포가 서버를 끝낼 때 진행 중인 판단을 20초까지 기다린다(무중단 배포의 「끊길 일」).
 *
 * <p>bean 으로 내지 않고 안에 둔다. {@code Executor} bean 이 생기면 Spring Boot 의 기본 작업 실행기가 물러난다.
 */
@Slf4j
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


    /**
     * 판단을 맡긴다. 종료 단계이거나 대기열이 가득 차 받지 않으면 상태를 그대로 둔다. 남은 확인은 시간 제한이나 기동 정리가 닫는다.
     *
     * @return 맡았는가. 거짓이면 그 일은 돌지 않는다
     */
    public boolean submit(Runnable task) {
        try {
            executor.execute(task);
            return true;
        } catch (TaskRejectedException ex) {
            log.warn("종료 중이거나 대기열이 가득 차 결제 판단을 시작하지 않았다");
            return false;
        }
    }


    /** 도는 판단과 차례를 기다리는 판단의 수다. 끊길 일 세기({@link PaymentInterruptibleWork})가 쓴다. */
    public int inFlight() {
        return executor.getActiveCount() + executor.getThreadPoolExecutor().getQueue().size();
    }


    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
