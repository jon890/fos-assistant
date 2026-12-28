package com.bifos.assistant.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.crypto.config.DataEncryptionProperties;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.crypto.domain.entity.ServerSecret;
import com.bifos.assistant.crypto.domain.entity.UserDataKey;
import com.bifos.assistant.crypto.infra.repository.ServerSecretRepository;
import com.bifos.assistant.crypto.infra.repository.UserDataKeyRepository;
import com.bifos.assistant.quality.application.EvalService;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.QualityModelCall;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.auth.AuthProperties;
import com.bifos.assistant.subscription.application.support.ProviderCredentialStore;
import com.bifos.assistant.subscription.infra.ProviderCredentialsCodec;
import com.bifos.assistant.subscription.infra.repository.ProviderCredentialRepository;
import com.bifos.assistant.shared.auth.ControlPlaneJwtFilter;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.application.PersonAccessService;
import com.bifos.assistant.user.config.FirstAdminProperties;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.infra.repository.PurchaseReachRepository;
import com.bifos.assistant.user.presentation.MeController;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.Type;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/** 공통 코드를 다른 Gradle 모듈로 옮겨도 기동이 빈, 엔티티, 설정을 찾는지 본다. 어느 하나가 빠져도 컴파일은 통과한다. */
@BackendIntegrationTest
class CommonModulesWiringTest {

    @Autowired
    ApplicationContext context;
    @Autowired
    EntityManagerFactory entityManagerFactory;


    @Test
    @DisplayName("shared 와 user 와 core 와 quality 는 서로 다른 모듈의 산출물에서 읽히고, crypto 는 shared 모듈에 있다")
    void loadsFromSeparateModules() {
        assertThat(List.of(moduleOf(ControlPlaneJwtFilter.class), moduleOf(DataKeyService.class), moduleOf(AppUser.class),
            moduleOf(Agent.class), moduleOf(QualityRun.class)))
                .containsExactly("shared", "shared", "user", "core", "quality");
    }


    @Test
    @DisplayName("개인 구독 토큰의 저장 값과 쿼리는 user 모듈에서 읽고, 저장 빈을 등록한다")
    void loadsCredentialStorageFromUser() {
        assertThat(List.of(moduleOf(ProviderCredentialStore.class), moduleOf(ProviderCredentialRepository.class),
            moduleOf(ProviderCredentialsCodec.class)))
                .containsExactly("user", "user", "user");
        assertThat(context.getBeanNamesForType(ProviderCredentialStore.class)).isNotEmpty();
        assertThat(context.getBeanNamesForType(ProviderCredentialRepository.class)).isNotEmpty();
    }


    @Test
    @DisplayName("shared 와 crypto 와 user 와 quality 의 빈과 저장소를 하나씩 등록한다")
    void registersBeans() {
        for (Class<?> type : List.of(ControlPlaneJwtFilter.class, GlobalExceptionHandler.class, BackgroundTasks.class, DataKeyService.class,
            ServerSecrets.class, UserDataKeyRepository.class, ServerSecretRepository.class, PersonAccessService.class, MeController.class,
            AppUserRepository.class, PurchaseReachRepository.class, EvalService.class, EvalRunStore.class)) {
            assertThat(context.getBeanNamesForType(type)).as(type.getSimpleName()).isNotEmpty();
        }
    }


    @Test
    @DisplayName("crypto 와 user 와 quality 의 엔티티를 영속 모델에서 찾는다")
    void findsEntities() {
        assertThat(entityManagerFactory.getMetamodel().getEntities()).<Class<?>>extracting(Type::getJavaType)
            .contains(UserDataKey.class, ServerSecret.class, AppUser.class, AllowedPerson.class, InstallationSetting.class, QualityModelCall.class);
    }


    @Test
    @DisplayName("shared 와 crypto 와 user 와 quality 의 설정을 설정 파일의 값으로 읽는다")
    void bindsProperties() {
        var environment = context.getEnvironment();
        assertThat(context.getBean(AuthProperties.class).jwtSecret())
            .isNotBlank().isEqualTo(environment.getProperty("assistant.auth.jwt-secret"));
        assertThat(context.getBean(DataEncryptionProperties.class).kekFile())
            .isNotBlank().isEqualTo(environment.getProperty("assistant.data-encryption.kek-file"));
        assertThat(context.getBeanNamesForType(ServiceTimeProperties.class)).hasSize(1);
        assertThat(context.getBeanNamesForType(FirstAdminProperties.class)).hasSize(1);
        assertThat(context.getBeanNamesForType(QualityProperties.class)).hasSize(1);
        assertThat(context.getBean("qualityPropertiesLive", LiveProperties.class).current()).isSameAs(context.getBean(QualityProperties.class));
    }


    /** 산출물 경로 {@code <모듈>/build/...} 에서 모듈 이름을 꺼낸다. */
    private static String moduleOf(Class<?> type) {
        String location = type.getProtectionDomain().getCodeSource().getLocation().getPath();
        String module = location.substring(0, location.lastIndexOf("/build/"));
        return module.substring(module.lastIndexOf('/') + 1);
    }
}
