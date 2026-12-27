package com.bifos.assistant.deploy.application;

import com.bifos.assistant.deploy.application.port.InterruptibleWork;
import com.bifos.assistant.deploy.config.DeployIntakeProperties;
import com.bifos.assistant.deploy.domain.entity.DeployPause;
import com.bifos.assistant.deploy.infra.repository.DeployPauseRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** 통합 검사가 끝날 때 받지 않기 줄과 메모리 사본을 비운다. 남으면 다음 검사의 요청을 모두 거절한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DeployIntakeTestSupport {

    public static void reset(ApplicationContext context) {
        // 받지 않기를 쓰지 않는 작은 검사 문맥에는 이 빈들이 없다.
        DeployIntake intake = context.getBeanProvider(DeployIntake.class).getIfAvailable();
        JdbcTemplate jdbc = context.getBeanProvider(JdbcTemplate.class).getIfAvailable();
        if (intake == null || jdbc == null) {
            return;
        }
        jdbc.update("DELETE FROM deploy_pause");
        forget(intake);
    }


    /**
     * 앞 검사들이 남긴 도는 실행 줄과 진행 중인 확인을 끝난 것으로 닫는다. 끊길 일은 설치 전체를 세므로, 남은 줄이 있으면 받지 않기 검사가
     * 끊길 일 없음을 볼 수 없다. 한 검사 JVM 안의 검사는 차례로 돌아 지금 도는 다른 검사의 줄을 건드리지 않는다.
     */
    public static void settleLeftoverWork(JdbcTemplate jdbc) {
        jdbc.update("UPDATE agent_execution SET status = 'FAILED' WHERE status = 'RUNNING'");
        jdbc.update("UPDATE quality_run SET status = 'FAILED' WHERE status = 'RUNNING'");
    }


    /** 받지 않기 줄이 없는 저장소로 만든 실제 판정이다. Spring 없이 서비스를 직접 만드는 단위 검사가 쓴다. */
    @SuppressWarnings("unchecked")
    public static DeployIntake receiving() {
        DeployPauseRepository pauses = Mockito.mock(DeployPauseRepository.class);
        Mockito.when(pauses.findByOpenSlot(DeployPause.OPEN)).thenReturn(Optional.empty());
        ObjectProvider<InterruptibleWork> works = Mockito.mock(ObjectProvider.class);
        return new DeployIntake(
            pauses,
            works,
            new DeployIntakeProperties(null, Duration.ofMinutes(3), Duration.ofMinutes(15)),
            Mockito.mock(DeployAdminNotice.class),
            Mockito.mock(ApplicationEventPublisher.class),
            Mockito.mock(PlatformTransactionManager.class),
            Clock.systemUTC());
    }


    /** 서버가 다시 뜬 것처럼 메모리 사본만 버린다. */
    public static void forget(DeployIntake intake) {
        intake.forget();
    }
}
