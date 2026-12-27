package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.quality.application.dto.DeployCheckView;
import com.bifos.assistant.quality.domain.FeatureResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.FeatureStatus;
import com.bifos.assistant.quality.domain.type.QualityFeature;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.user.application.SignInPolicy;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

/** 건너뛴 기능이 있는 배포 뒤 확인의 전체 상태를 본다. */
class DeployCheckRunsFinishTest {

    private final EvalRunStore repository = mock(EvalRunStore.class);
    private final QualityRunSlot slot = mock(QualityRunSlot.class);
    private final DeployCheckRuns runs = new DeployCheckRuns(repository, slot, mock(TransactionTemplate.class), mock(AppUserRepository.class), mock(NotificationService.class),
        mock(SignInPolicy.class), Clock.systemUTC());


    @Test
    @DisplayName("나머지 기능이 통과했으면 건너뛴 기능이 있어도 확인은 통과다")
    void skippedFeatureDoesNotFailTheCheck() {
        assertThat(finish(result(QualityFeature.SEARCH, FeatureStatus.PASSED, null), skipped()).status()).isEqualTo(QualityRunStatus.PASSED);
    }


    @Test
    @DisplayName("모든 기능을 건너뛰었으면 확인은 실패다")
    void onlySkippedIsNotAPass() {
        assertThat(finish(skipped()).status()).isEqualTo(QualityRunStatus.FAILED);
    }


    @Test
    @DisplayName("실패한 기능이 모두 환경 오류면 건너뛴 기능이 있어도 환경 오류로 보인다")
    void skippedFeatureDoesNotHideEnvironmentError() {
        QualityRun run = finish(result(QualityFeature.SEARCH, FeatureStatus.FAILED, "ENVIRONMENT"), skipped());

        assertThat(run.status()).isEqualTo(QualityRunStatus.FAILED);
        assertThat(DeployCheckView.of(run).environmentError()).isTrue();
    }


    @Test
    @DisplayName("알림을 적는 사이 다른 쪽이 닫은 확인은 덮어쓰지 않는다")
    void keepsRunClosedMeanwhile() {
        QualityRun read = QualityRun.start(1L, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.ADMIN, Clock.systemUTC().instant());
        QualityRun closed = QualityRun.start(1L, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.ADMIN, Clock.systemUTC().instant());
        closed.finish(QualityRunStatus.FAILED, Clock.systemUTC().instant());
        read.record(result(QualityFeature.SEARCH, FeatureStatus.PASSED, null), 0);
        when(repository.findById(any())).thenReturn(Optional.of(read), Optional.of(closed));
        when(slot.underLock(any())).thenAnswer(call -> call.<Supplier<?>>getArgument(0).get());

        assertThat(runs.finish(1L)).isSameAs(closed);

        verify(repository, never()).save(any());
    }


    private QualityRun finish(FeatureResult... results) {
        QualityRun run = QualityRun.start(1L, QualityRunKind.DEPLOY_CHECK, QualityRunTrigger.ADMIN, Clock.systemUTC().instant());
        for (FeatureResult result : results) {
            run.record(result, 0);
        }
        when(repository.findById(any())).thenReturn(Optional.of(run));
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        when(slot.underLock(any())).thenAnswer(call -> call.<Supplier<?>>getArgument(0).get());
        return runs.finish(1L);
    }


    private static FeatureResult skipped() {
        return result(QualityFeature.IMAGE, FeatureStatus.SKIPPED, "IMAGE_USES_OTHER_PROVIDER");
    }


    private static FeatureResult result(QualityFeature feature, FeatureStatus status, String reason) {
        return new FeatureResult(feature, status, reason, 0, null, List.of());
    }
}
