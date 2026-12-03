package com.bifos.assistant.deploy.application;

import com.bifos.assistant.deploy.application.port.InterruptibleWork;
import com.bifos.assistant.deploy.config.DeployIntakeProperties;
import com.bifos.assistant.deploy.domain.DeployPause;
import com.bifos.assistant.deploy.infra.DeployPauseRepository;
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
        context.getBean(JdbcTemplate.class).update("DELETE FROM deploy_pause");
        forget(context.getBean(DeployIntake.class));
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
