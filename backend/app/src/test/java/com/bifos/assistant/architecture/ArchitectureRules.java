package com.bifos.assistant.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackages;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleName;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleNameEndingWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.chat.nextturn.config.DelegationWakeProperties;
import com.bifos.assistant.chat.starter.config.StarterProperties;
import com.bifos.assistant.connector.connection.config.ConnectorPolicyProperties;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.usage.execution.config.UserExecutionProperties;
import com.bifos.assistant.usage.pricing.config.PricingProperties;
import com.bifos.assistant.workspace.config.WorkspaceProperties;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.IdClass;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Table;
import java.util.HashSet;
import java.lang.annotation.Annotation;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.BootstrapWith;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.TestPropertySources;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoBeans;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBeans;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

/**
 * backend 의 구조 규칙이다. 규범과 까닭은 docs/code-rules가, 실행 조건은 이 클래스가 갖는다.
 *
 * <p>규칙의 {@code as(...)} 설명이 기준 파일의 열쇠다. 설명을 바꾸면 그 규칙을 다시 얼린다.
 * 기준 파일을 갱신하는 방법은 {@code backend/docs/code-architecture.md} 의 「구조 규칙의 기준 파일」 절에 있다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ArchitectureRules {

    /** rule-1: 까닭과 예외는 docs/code-rules/rule-1.md를 본다. */
    public static final ArchRule AUDITING_LISTENERS_AND_CLOCK = JpaAuditingRules.rule();


    private static void require(JavaClass type, boolean valid, String detail, ConditionEvents events) {
        if (!valid) {
            events.add(SimpleConditionEvent.violated(type, type.getName() + ": " + detail));
        }
    }


    /** Spring 의 {@code Transactional} 을 import 하므로 Jakarta 쪽은 이 상수에서만 전체 이름으로 쓴다. */
    private static final Class<? extends Annotation> JAKARTA_TRANSACTIONAL = jakarta.transaction.Transactional.class; // 전체 이름 허용: Spring 과 Jakarta 의 Transactional 이름이 같다

    /** rule-3: 까닭과 예외는 docs/code-rules/rule-3.md를 본다. */
    public static final ArchRule TOP_LEVEL_PACKAGES_FOLLOW_LAYER_ORDER = classes()
        .that()
        .resideInAPackage("com.bifos.assistant..")
        .should(new TopLevelPackageOrder())
        .as("최상위 패키지는 층 순서의 아래쪽만 쓴다");

    /** rule-3: 까닭과 예외는 docs/code-rules/rule-3.md를 본다. */
    public static final ArchRule SHARED_DOES_NOT_DEPEND_ON_DOMAINS = noClasses()
        .that()
        .resideInAPackage("com.bifos.assistant.shared..")
        .should()
        .dependOnClassesThat(resideInAPackage("com.bifos.assistant.(*)..")
            .and(resideOutsideOfPackage("com.bifos.assistant.shared..")))
        .as("shared 는 다른 최상위 패키지에 의존하지 않는다");

    /** rule-3: 까닭과 예외는 docs/code-rules/rule-3.md를 본다. */
    public static final ArchRule USER_USES_ONLY_SHARED = noClasses()
        .that()
        .resideInAPackage("com.bifos.assistant.user..")
        .should()
        .dependOnClassesThat(resideInAPackage("com.bifos.assistant.(*)..")
            .and(resideOutsideOfPackages("com.bifos.assistant.user..", "com.bifos.assistant.shared..")))
        .as("user 는 shared 밖의 기능에 의존하지 않는다");

    /**
     * 클래스 파일이 user 모듈에 있다.
     *
     * <p>패키지 이름이 {@code user} 가 아닌 저장 클래스도 이 모듈에 둔다. 테스트가 규칙이 그 클래스를 보는지 확인한다.
     */
    static final DescribedPredicate<JavaClass> IN_USER_MODULE = new DescribedPredicate<>("user 모듈에 있다") {
        @Override
        public boolean test(JavaClass type) {
            return type.getSource()
                .map(source -> source.getUri().toString().contains("/user/build/"))
                .orElse(false);
        }
    };

    /**
     * user 와 shared 패키지 밖이고 클래스 파일도 user 모듈에 없다.
     *
     * <p>같은 모듈의 subscription 클래스는 서로 부를 수 있다. 배열은 원소 타입으로 본다. enum 의 {@code values()} 가 자기 타입의 배열을 쓰기
     * 때문이다. JDK 와 Spring 은 assistant 패키지가 아니라 대상이 아니다.
     */
    static final DescribedPredicate<JavaClass> OUTSIDE_USER_MODULE_BOUNDARY = new DescribedPredicate<>("user 모듈 밖이면서 user 와 shared 패키지 밖이다") {
        @Override
        public boolean test(JavaClass type) {
            JavaClass element = type.getBaseComponentType();
            return resideInAPackage("com.bifos.assistant.(*)..").test(element)
                && resideOutsideOfPackages("com.bifos.assistant.user..", "com.bifos.assistant.shared..").test(element)
                && !IN_USER_MODULE.test(element);
        }
    };

    /** rule-3: 까닭과 예외는 docs/code-rules/rule-3.md를 본다. */
    public static final ArchRule USER_MODULE_USES_ONLY_USER_AND_SHARED = noClasses()
        .that(IN_USER_MODULE)
        .should()
        .dependOnClassesThat(OUTSIDE_USER_MODULE_BOUNDARY)
        .as("user 모듈은 user 와 shared 밖의 기능에 의존하지 않는다");

    /** rule-5: 까닭과 예외는 docs/code-rules/rule-5.md를 본다. */
    public static final ArchRule LAYER_DIRECTION = PackageLayoutRules.layerDirection(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-5: 까닭과 예외는 docs/code-rules/rule-5.md를 본다. */
    public static final ArchRule DOMAIN_DOES_NOT_DEPEND_ON_WEB = noClasses()
        .that()
        .resideInAPackage("com.bifos.assistant..domain..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework.web..",
            "org.springframework.http..",
            "jakarta.servlet..",
            "com.bifos.assistant..presentation..")
        .as("domain 은 웹 계층에 의존하지 않는다");

    /** rule-11: 까닭과 예외는 docs/code-rules/rule-11.md를 본다. */
    public static final ArchRule MCP_DOES_NOT_CALL_HERMES = noClasses()
        .that()
        .resideInAPackage("com.bifos.assistant.mcp..")
        .should()
        .dependOnClassesThat(resideInAPackage("com.bifos.assistant.hermes..")
            .and(simpleNameEndingWith("Client")
                .or(simpleName("HermesRunEventStream"))
                .or(simpleName("HermesProfileKeyStore")))
            .or(resideInAPackage("com.bifos.assistant.runtime..")
                .and(simpleName("AgentRuntime").or(simpleName("AgentRuntimes")))))
        .as("mcp 는 Hermes 를 부르는 타입에 의존하지 않는다");

    /** rule-11: 까닭과 예외는 docs/code-rules/rule-11.md를 본다. */
    public static final ArchRule ONLY_HERMES_USES_HERMES_RUN_TYPES = noClasses()
        .that()
        .resideOutsideOfPackage("com.bifos.assistant.hermes..")
        .should()
        .dependOnClassesThat(resideInAPackage("com.bifos.assistant.hermes..")
            .and(simpleName("HermesRunsClient")
                .or(simpleName("HermesAgentRuntime"))
                .or(simpleName("HermesRunEventStream"))
                .or(simpleName("HermesRunCommand"))
                .or(simpleName("HermesRunResult"))
                .or(simpleName("HermesRunLookup"))
                .or(simpleName("HermesRunEvent"))))
        .as("hermes 밖은 Hermes 의 실행 port 와 실행 타입에 의존하지 않는다");

    /** rule-11: 까닭과 예외는 docs/code-rules/rule-11.md를 본다. */
    public static final ArchRule ONLY_ACP_USES_ACP = noClasses()
        .that()
        .resideOutsideOfPackage("com.bifos.assistant.acp..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("com.bifos.assistant.acp..")
        .as("acp 밖은 ACP 구현에 의존하지 않는다");

    /** rule-11: 까닭과 예외는 docs/code-rules/rule-11.md를 본다. */
    public static final ArchRule ONLY_BROWSER_DOCKER_USES_BROWSER_DOCKER = noClasses()
        .that()
        .resideOutsideOfPackage("com.bifos.assistant.browser.docker..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("com.bifos.assistant.browser.docker..")
        .as("browser.docker 밖은 브라우저를 Docker 로 띄우는 구현에 의존하지 않는다");

    /** rule-11: 까닭과 예외는 docs/code-rules/rule-11.md를 본다. */
    public static final ArchRule ONLY_BROWSER_HOSTS_USE_SERVICE_ROUTES = noClasses()
        .that()
        .resideOutsideOfPackages("com.bifos.assistant.browser.service..", "com.bifos.assistant.browser.docker..")
        .should()
        .dependOnClassesThat(resideInAPackage("com.bifos.assistant.browser.service..")
            .and(simpleName("BrowserServiceRoutes")
                .or(simpleName("ServiceRoute"))
                .or(simpleName("BrowserServiceClient"))))
        .as("browser.service 와 브라우저를 띄우는 구현 밖은 브라우저 서비스의 주소와 열쇠에 의존하지 않는다");

    /** rule-11: 까닭과 예외는 docs/code-rules/rule-11.md를 본다. */
    public static final ArchRule ORCHESTRATION_DOES_NOT_CALL_CHAT_SERVICE = noClasses()
        .that()
        .resideInAPackage("com.bifos.assistant.orchestration..")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName("com.bifos.assistant.chat.turn.application.ChatService")
        .as("orchestration 은 ChatService 에 의존하지 않는다");

    /** rule-14: 까닭과 예외는 docs/code-rules/rule-14.md를 본다. */
    public static final ArchRule NO_JACKSON_2_DATABIND = noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("com.fasterxml.jackson.core..", "com.fasterxml.jackson.databind..")
        .as("Jackson 2 의 core 와 databind 에 의존하지 않는다");

    /** rule-15: 까닭과 예외는 docs/code-rules/rule-15.md를 본다. */
    public static final ArchRule CONTROLLERS_HAVE_NO_NESTED_RECORDS = classes()
        .that()
        .areRecords()
        .and()
        .areNestedClasses()
        .should(notEnclosedByController())
        .allowEmptyShould(true)
        .as("컨트롤러 안에 record 를 두지 않는다");

    /** rule-16: 까닭과 예외는 docs/code-rules/rule-16.md를 본다. */
    public static final ArchRule TEST_METHODS_HAVE_DISPLAY_NAME = methods()
        .that()
        .areAnnotatedWith(Test.class)
        .or()
        .areAnnotatedWith(ParameterizedTest.class)
        .should()
        .beAnnotatedWith(DisplayName.class)
        .as("테스트 메서드에는 DisplayName 이 붙는다");

    /**
     * 검사 클래스나 그 중첩 클래스에 붙으면 Spring 이 컨텍스트를 따로 띄우는 주석의 전체 이름이다.
     *
     * <p>슬라이스 주석과 {@code AutoConfigureMockMvc} 는 Boot 4 에서 기능마다 따로 나뉜 모듈에 있고, 이 검사의 클래스패스에 그 모듈이 없다.
     * 클래스를 import 할 수 없어 이름 문자열로 적는다. ArchUnit 은 읽은 바이트코드의 주석 이름으로 견주므로 클래스가 없어도 찾는다.
     */
    private static final List<String> CONTEXT_SPLITTING_CLASS_ANNOTATIONS = List.of(
        MockitoBean.class.getName(),
        MockitoBeans.class.getName(),
        MockitoSpyBean.class.getName(),
        MockitoSpyBeans.class.getName(),
        Import.class.getName(),
        ImportAutoConfiguration.class.getName(),
        TestPropertySource.class.getName(),
        TestPropertySources.class.getName(),
        SpringBootTest.class.getName(),
        ContextConfiguration.class.getName(),
        ActiveProfiles.class.getName(),
        DirtiesContext.class.getName(),
        TestConfiguration.class.getName(),
        TestExecutionListeners.class.getName(),
        BootstrapWith.class.getName(),
        JsonTest.class.getName(),
        "org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest",
        "org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc",
        "org.springframework.boot.webflux.test.autoconfigure.WebFluxTest",
        "org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest",
        "org.springframework.boot.jdbc.test.autoconfigure.JdbcTest",
        "org.springframework.boot.restclient.test.autoconfigure.RestClientTest");

    /** 필드에 붙으면 컨텍스트를 나누는 주석의 전체 이름이다. */
    private static final List<String> CONTEXT_SPLITTING_FIELD_ANNOTATIONS = List.of(MockitoBean.class.getName(), MockitoSpyBean.class.getName(), TestBean.class.getName());

    /** 메서드에 붙으면 컨텍스트를 나누거나 닫는 주석의 전체 이름이다. */
    private static final List<String> CONTEXT_SPLITTING_METHOD_ANNOTATIONS = List.of(DynamicPropertySource.class.getName(), DirtiesContext.class.getName());

    /** rule-16: 까닭과 예외는 docs/code-rules/rule-16.md를 본다. */
    public static final ArchRule TESTS_DO_NOT_SPLIT_CONTEXT = classes()
        .that(resideOutsideOfPackage("com.bifos.assistant.testsupport.."))
        .and(notMysqlTest())
        .should(notDeclareContextSplitting())
        .allowEmptyShould(true)
        .as("검사 클래스는 Spring 컨텍스트를 나누는 선언을 두지 않는다");

    /** rule-5: 까닭과 예외는 docs/code-rules/rule-5.md를 본다. */
    public static final ArchRule TRANSACTIONAL_ONLY_IN_APPLICATION = CompositeArchRule.of(noClasses()
        .that()
        .resideOutsideOfPackage("..application..")
        .should()
        .beAnnotatedWith(Transactional.class))
        .and(noClasses()
            .that()
            .resideOutsideOfPackage("..application..")
            .should()
            .beAnnotatedWith(JAKARTA_TRANSACTIONAL))
        .and(noMethods()
            .that()
            .areDeclaredInClassesThat()
            .resideOutsideOfPackage("..application..")
            .should()
            .beAnnotatedWith(Transactional.class))
        .and(noMethods()
            .that()
            .areDeclaredInClassesThat()
            .resideOutsideOfPackage("..application..")
            .should()
            .beAnnotatedWith(JAKARTA_TRANSACTIONAL))
        .as("Transactional 은 application 안에서만 쓴다");

    /** rule-1: 까닭과 예외는 docs/code-rules/rule-1.md를 본다. */
    public static final ArchRule NO_DIRECT_INSTANT_NOW = noClasses().should().callMethod(Instant.class, "now").as("Instant.now() 를 직접 부르지 않는다");

    /** rule-14: 까닭과 예외는 docs/code-rules/rule-14.md를 본다. */
    public static final ArchRule MESSAGE_DIGEST_ONLY_IN_SHA256 = noClasses()
        .that()
        .doNotHaveFullyQualifiedName("com.bifos.assistant.shared.util.Sha256")
        .should()
        .callMethod(MessageDigest.class, "getInstance", String.class)
        .as("MessageDigest.getInstance 는 Sha256 만 부른다");

    /** rule-21: 까닭과 예외는 docs/code-rules/rule-21.md를 본다. */
    public static final ArchRule VIRTUAL_THREADS_ONLY_THROUGH_BACKGROUND_TASKS = CompositeArchRule.of(noClasses()
        .that()
        .doNotHaveFullyQualifiedName("com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks")
        .and()
        .doNotHaveFullyQualifiedName("com.bifos.assistant.chat.turn.presentation.ChatEventStreams")
        .and()
        .doNotHaveFullyQualifiedName(
            "com.bifos.assistant.notification.presentation.NotificationEventStreams")
        .should()
        .callMethod(Thread.class, "ofVirtual"))
        .and(noClasses()
            .that()
            .doNotHaveFullyQualifiedName("com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks")
            .and()
            .doNotHaveFullyQualifiedName("com.bifos.assistant.chat.turn.presentation.ChatEventStreams")
            .and()
            .doNotHaveFullyQualifiedName(
                "com.bifos.assistant.notification.presentation.NotificationEventStreams")
            .should()
            .callMethod(Thread.class, "startVirtualThread", Runnable.class))
        .as("가상 스레드는 BackgroundTasks 와 SSE 연결만 직접 띄운다");

    /** rule-21: 까닭과 예외는 docs/code-rules/rule-21.md를 본다. */
    public static final ArchRule NO_UNMANAGED_VIRTUAL_THREAD_EXECUTORS = noClasses()
        .should()
        .callMethod(Executors.class, "newVirtualThreadPerTaskExecutor")
        .as("가상 스레드 실행기는 직접 만들지 않는다");

    /** rule-24: 까닭과 예외는 docs/code-rules/rule-24.md를 본다. */
    public static final ArchRule CONFIGURATION_PROPERTIES_ARE_VALIDATED = classes()
        .that()
        .areAnnotatedWith(ConfigurationProperties.class)
        .should()
        .beAnnotatedWith(Validated.class)
        .allowEmptyShould(true)
        .as("ConfigurationProperties 클래스에는 Validated 가 붙는다");

    /** rule-15: 까닭과 예외는 docs/code-rules/rule-15.md를 본다. */
    public static final ArchRule SERVICES_DO_NOT_EXPOSE_NESTED_TYPES = classes()
        .that()
        .areMemberClasses()
        .and(enclosedByServiceOrInfra())
        .should()
        .bePrivate()
        .allowEmptyShould(true)
        .as("서비스와 infra 안의 중첩 타입은 private 이다");

    /** rule-26: 까닭과 예외는 docs/code-rules/rule-26.md를 본다. */
    public static final ArchRule ENUMERATED_FIELDS_USE_DOMAIN_TYPE = fields().that()
        .areAnnotatedWith(Enumerated.class)
        .and()
        .areDeclaredInClassesThat()
        .areAnnotatedWith(Entity.class)
        .should()
        .haveRawType(resideInAPackage("..domain.type.."))
        .allowEmptyShould(true)
        .as("Enumerated 필드의 타입은 domain.type 에 있다");

    /** {@code LivePropertiesConfig} 의 전체 이름이다. 패키지 루트에 있어 구조 규칙이 이름으로 가리킨다. */
    private static final String LIVE_PROPERTIES_CONFIG = "com.bifos.assistant.LivePropertiesConfig";

    /** 기동 때 살펴보기 {@code max-duration} 과 {@code hermes.run-timeout} 을 견주는 설정 클래스다. */
    private static final String RUN_TIMEOUT_CHECK = "com.bifos.assistant.proactive.check.config.ProactiveCheckProperties$RunTimeoutCheck";

    /** 실행 중에 쓰는 설정 record 다. {@code HermesProperties} 는 두 칸만 해당하므로 따로 본다. */
    private static final List<Class<?>> LIVE_SETTINGS = List.of(
        DelegationWakeProperties.class,
        UserExecutionProperties.class,
        ProactiveCheckProperties.class,
        StarterProperties.class,
        DelegationProperties.class,
        PricingProperties.class,
        ConnectorPolicyProperties.class,
        BrowserProperties.class,
        WorkspaceProperties.class);

    /** {@code HermesProperties} 가운데 {@code LiveProperties} 로 읽는 칸이다. */
    private static final Set<String> HERMES_LIVE_ACCESSORS = Set.of("runTimeout", "backgroundRunTimeout", "pollInterval");

    /** rule-24: 까닭과 예외는 docs/code-rules/rule-24.md를 본다. */
    public static final ArchRule LIVE_SETTINGS_ONLY_THROUGH_LIVE_PROPERTIES = classes()
        .that()
        .doNotHaveFullyQualifiedName(LIVE_PROPERTIES_CONFIG)
        .and()
        .doNotHaveFullyQualifiedName(RUN_TIMEOUT_CHECK)
        .should(notHoldAny(LIVE_SETTINGS))
        .as("실행 중에 쓰는 설정 record 는 LivePropertiesConfig 만 주입받는다");

    /** rule-24: 까닭과 예외는 docs/code-rules/rule-24.md를 본다. */
    public static final ArchRule HERMES_TIMEOUTS_ONLY_THROUGH_LIVE_PROPERTIES = classes()
        .that()
        .doNotHaveFullyQualifiedName("com.bifos.assistant.hermes.infra.client.HermesRunEventStream")
        .and()
        .doNotHaveFullyQualifiedName("com.bifos.assistant.hermes.infra.client.HttpHermesRunsClient")
        .and()
        .doNotHaveFullyQualifiedName(RUN_TIMEOUT_CHECK)
        .should(notReadHermesTimeoutsFromInjectedProperties())
        .as("hermes 의 runTimeout 과 pollInterval 은 LiveProperties 로 읽는다");

    /** 기능마다 소유한 저장 타입과 표다. 표가 빈 값이면 영속 ID 다. 규칙 상수가 초기화할 때 읽으므로 그보다 위에 둔다. */
    private static final Map<String, Map<String, String>> OWNED_PERSISTENT_TYPES = Map.of(
        "chat.artifact", Map.of("ChatArtifact", "chat_artifact"),
        "crypto", Map.of("UserDataKey", "user_data_key"),
        "deploy", Map.of("DeployPause", "deploy_pause"),
        "feedback", Map.of("FeedbackEvent", "decision_feedback_event"),
        "memory", Map.of(
            "Memory", "memory", "MemoryEmbedding", "memory", "MemoryCapture", "memory_capture", "MemoryRevision", "memory_revision",
            "MemoryRevisionId", ""),
        "orchestration.trace", Map.of("HermesSessionBinding", "hermes_session_binding"),
        "proactive.seed", Map.of("KnowledgeSeed", "knowledge_seed"),
        "skill.usage", Map.of("ExecutionSkillUse", "execution_skill_use"));

    /** rule-26: 까닭과 예외는 docs/code-rules/rule-26.md를 본다. */
    public static final ArchRule ENTITIES_IN_OWNED_ENTITY_PACKAGE = entitiesInOwnedEntityPackage("com.bifos.assistant");

    /** rule-26: 까닭과 예외는 docs/code-rules/rule-26.md를 본다. */
    public static final ArchRule EMBEDDED_IDS_WITH_ENTITIES = embeddedIdsWithEntities("com.bifos.assistant");

    /** rule-54: 까닭과 예외는 docs/code-rules/rule-54.md를 본다. */
    public static final ArchRule HTTP_CLIENTS_SET_TIMEOUTS = classes()
        .should(new HttpClientTimeouts())
        .as("서버 HTTP 클라이언트는 연결과 응답 timeout 을 정한다");

    /** rule-70: 까닭과 예외는 docs/code-rules/rule-70.md를 본다. */
    public static final ArchRule APPLICATION_ROOT_HOLDS_ONLY_BEANS = PackageLayoutRules.applicationRootHoldsOnlyBeans(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-70: 까닭과 예외는 docs/code-rules/rule-70.md를 본다. */
    public static final ArchRule MCP_ROOT_LAYERS_TAKE_NO_NEW_TYPES = PackageLayoutRules.mcpRootLayersTakeNoNewTypes(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-70: 까닭과 예외는 docs/code-rules/rule-70.md를 본다. */
    public static final ArchRule MCP_TOOL_BEANS_PASS_NO_MAPS = PackageLayoutRules.mcpToolBeansPassNoMaps(
        "com.bifos.assistant.mcp.registry.domain.McpToolBean", "com.bifos.assistant.mcp.registry.application.port.McpTool");

    /** rule-70: 까닭과 예외는 docs/code-rules/rule-70.md를 본다. */
    public static final ArchRule APPLICATION_SUBPACKAGES_ARE_KNOWN = PackageLayoutRules.applicationSubpackagesAreKnown(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-70: 까닭과 예외는 docs/code-rules/rule-70.md를 본다. */
    public static final ArchRule APPLICATION_ROOT_TAKES_NO_NEW_TYPES = PackageLayoutRules.applicationRootTakesNoNewTypes(
        PackageLayoutRules.PRODUCTION_ROOT, ApplicationRootTypes.remaining());

    /** rule-70: 까닭과 예외는 docs/code-rules/rule-70.md를 본다. */
    public static final ArchRule SUPPORT_STAYS_IN_ITS_SUB_FEATURE = PackageLayoutRules.supportStaysInItsSubFeature(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-70: 까닭과 예외는 docs/code-rules/rule-70.md를 본다. */
    public static final ArchRule PORT_PACKAGE_HOLDS_ONLY_INTERFACES = PackageLayoutRules.portPackageHoldsOnlyInterfaces(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-70: 까닭과 예외는 docs/code-rules/rule-70.md를 본다. */
    public static final ArchRule DTO_PACKAGE_HOLDS_ONLY_VALUES = PackageLayoutRules.dtoPackageHoldsOnlyValues(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-24: 까닭과 예외는 docs/code-rules/rule-24.md를 본다. */
    public static final ArchRule CONFIGURATION_PROPERTIES_IN_CONFIG = PackageLayoutRules.configurationPropertiesInConfig(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-24: 까닭과 예외는 docs/code-rules/rule-24.md를 본다. */
    public static final ArchRule CONFIG_HOLDS_ONLY_CONFIGURATION = PackageLayoutRules.configHoldsOnlyConfiguration(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-24: 까닭과 예외는 docs/code-rules/rule-24.md를 본다. */
    public static final ArchRule CONFIGURATION_PREFIXES_ARE_UNIQUE = PackageLayoutRules.configurationPrefixesAreUnique(PackageLayoutRules.PRODUCTION_ROOT,
        Map.of("assistant.browser", Set.of(
            "com.bifos.assistant.browser.config.BrowserProperties", "com.bifos.assistant.browser.login.config.SavedLoginProperties")));

    /** rule-70: 까닭과 예외는 docs/code-rules/rule-70.md를 본다. */
    public static final ArchRule APPLICATION_PACKAGE_SIZE = PackageLayoutRules.applicationPackageSize(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-26: 까닭과 예외는 docs/code-rules/rule-26.md를 본다. */
    public static final ArchRule REPOSITORIES_IN_INFRA_REPOSITORY = PackageLayoutRules.repositoriesInInfraRepository(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-26: 까닭과 예외는 docs/code-rules/rule-26.md를 본다. */
    public static final ArchRule PROJECTIONS_IN_INFRA_PROJECTION = PackageLayoutRules.projectionsInInfraProjection(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-26: 까닭과 예외는 docs/code-rules/rule-26.md를 본다. */
    public static final ArchRule INFRA_PACKAGE_SIZE = PackageLayoutRules.infraPackageSize(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-76: 까닭과 예외는 docs/code-rules/rule-76.md를 본다. */
    public static final ArchRule SUB_FEATURES_FOLLOW_ORDER = PackageLayoutRules.subFeaturesFollowOrder(PackageLayoutRules.PRODUCTION_ROOT, SubFeatureOrder.ORDER);

    /** rule-76: 까닭과 예외는 docs/code-rules/rule-76.md를 본다. */
    public static final ArchRule SPLIT_FEATURES_HAVE_NO_ROOT_ROLES = PackageLayoutRules.splitFeaturesHaveNoRootRoles(PackageLayoutRules.PRODUCTION_ROOT, SubFeatureOrder.ORDER);

    /** rule-45: 까닭과 예외는 docs/code-rules/rule-45.md를 본다. */
    public static final ArchRule SIMPLE_CLASS_NAMES_ARE_UNIQUE = PackageLayoutRules.simpleClassNamesAreUnique(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-79: 까닭과 예외는 docs/code-rules/rule-79.md를 본다. */
    public static final ArchRule ADMIN_PACKAGE_SHAPE = PackageLayoutRules.adminPackageShape(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-79: 까닭과 예외는 docs/code-rules/rule-79.md를 본다. */
    public static final ArchRule ADMIN_USES_ONLY_FEATURE_APPLICATION = PackageLayoutRules.adminUsesOnlyFeatureApplication(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-79: 까닭과 예외는 docs/code-rules/rule-79.md를 본다. */
    public static final ArchRule ADMIN_ENDPOINTS_REQUIRE_ADMIN = PackageLayoutRules.adminEndpointsRequireAdmin(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-79: 까닭과 예외는 docs/code-rules/rule-79.md를 본다. */
    public static final ArchRule ADMIN_PATHS_ONLY_IN_ADMIN = PackageLayoutRules.adminPathsOnlyInAdmin(PackageLayoutRules.PRODUCTION_ROOT);

    /** rule-79: 까닭과 예외는 docs/code-rules/rule-79.md를 본다. */
    public static final ArchRule REQUIRE_ADMIN_ONLY_IN_ADMIN = PackageLayoutRules.requireAdminOnlyInAdmin(PackageLayoutRules.PRODUCTION_ROOT);


    /** fixture 도 운영 소유 목록과 선택 조건을 쓰며 루트와 검사할 기능만 지정한다. */
    static ArchRule entitiesInOwnedEntityPackage(String root, String... features) {
        List<String> owners = features.length == 0 ? OWNED_PERSISTENT_TYPES.keySet().stream().sorted().toList() : List.of(features);
        return classes().that().resideInAPackage(root + "..")
            .should(new ArchCondition<JavaClass>("소유 저장 타입을 정확히 하나의 domain.entity 에 둔다") {
                private final Map<String, Integer> counts = new HashMap<>();
                private final Map<String, Integer> tables = new HashMap<>();


                @Override
                public void init(Collection<JavaClass> all) {
                    counts.clear();
                    tables.clear();
                }


                @Override
                public void check(JavaClass item, ConditionEvents events) {
                    for (String feature : owners) {
                        String entityPackage = root + "." + feature + ".domain.entity";
                        for (var owner : OWNED_PERSISTENT_TYPES.get(feature).entrySet()) {
                            String key = feature + "." + owner.getKey();
                            // 한 표를 나눠 매핑한 다른 소유 타입은 그 타입의 차례에 센다
                            boolean other = !item.getSimpleName().equals(owner.getKey())
                                && owner.getValue().equals(OWNED_PERSISTENT_TYPES.get(feature).get(item.getSimpleName()));
                            boolean ownsTable = !owner.getValue().isEmpty() && !other && item.tryGetAnnotationOfType(Table.class)
                                .map(table -> table.name().equals(owner.getValue())).orElse(false);
                            boolean named = item.getEnclosingClass().isEmpty() && item.getSimpleName().equals(owner.getKey());
                            if (ownsTable) {
                                tables.merge(key, 1, Integer::sum);
                            }
                            if (named || ownsTable) {
                                counts.merge(key, 1, Integer::sum);
                                boolean correctRole = item.isAnnotatedWith(owner.getValue().isEmpty() ? Embeddable.class : Entity.class);
                                if (!item.getPackageName().equals(entityPackage) || !correctRole) {
                                    events.add(SimpleConditionEvent.violated(item,
                                        item.getName() + " 저장 타입의 위치와 역할은 " + entityPackage + " 이다"));
                                }
                            }
                        }
                        if (isOwnedEntity(item, root, List.of(feature)) && !item.getPackageName().equals(entityPackage)) {
                            events.add(SimpleConditionEvent.violated(item,
                                item.getName() + " 엔티티의 위치는 " + entityPackage + " 이다"));
                        }
                    }
                }


                @Override
                public void finish(ConditionEvents events) {
                    for (String feature : owners) {
                        for (var owner : OWNED_PERSISTENT_TYPES.get(feature).entrySet()) {
                            String key = feature + "." + owner.getKey();
                            int count = counts.getOrDefault(key, 0);
                            if (count != 1) {
                                events.add(SimpleConditionEvent.violated(root,
                                    root + "." + key + "/" + owner.getValue() + " 기대 수 1, 실제 " + count));
                            }
                            if (!owner.getValue().isEmpty() && tables.getOrDefault(key, 0) != 1) {
                                events.add(SimpleConditionEvent.violated(root,
                                    root + "." + owner.getValue() + " Table 기대 수 1, 실제 " + tables.getOrDefault(key, 0)));
                            }
                        }
                    }
                }
            }).as("ENTITIES_IN_OWNED_ENTITY_PACKAGE: " + owners + " 저장 타입은 domain.entity 에 정확히 하나씩 둔다");
    }


    /** 이동한 기능의 실제 ID 연결과 entity 패키지 역할만 검사한다. */
    static ArchRule embeddedIdsWithEntities(String root, String... features) {
        List<String> owners = features.length == 0 ? OWNED_PERSISTENT_TYPES.keySet().stream().sorted().toList() : List.of(features);
        return classes().that().resideInAPackage(root + "..")
            .should(new ArchCondition<JavaClass>("영속 ID 를 소유 엔티티와 같은 패키지에 둔다") {
                private final Set<JavaClass> idClasses = new HashSet<>();
                private int entityCount;


                @Override
                public void init(Collection<JavaClass> all) {
                    idClasses.clear();
                    entityCount = 0;
                    for (JavaClass item : all) {
                        if (isOwnedEntity(item, root, owners)) {
                            entityCount++;
                            idClasses.addAll(persistentIdsOf(item));
                        }
                    }
                }


                @Override
                public void check(JavaClass item, ConditionEvents events) {
                    if (isOwnedEntity(item, root, owners)) {
                        persistentIdsOf(item).forEach(id -> checkIdPackage(item, id, events));
                    }
                    for (String feature : owners) {
                        String entityPackage = root + "." + feature + ".domain.entity";
                        boolean inEntityPackage = item.getPackageName().equals(entityPackage);
                        boolean inSubpackage = item.getPackageName().startsWith(entityPackage + ".");
                        boolean persistent = item.isAnnotatedWith(Entity.class) || idClasses.contains(item);
                        boolean privateNested = item.getEnclosingClass().isPresent()
                            && item.getModifiers().contains(JavaModifier.PRIVATE);
                        boolean privateValue = privateNested && !persistent
                            && !item.isAnnotatedWith(Embeddable.class) && !item.isAnnotatedWith(MappedSuperclass.class);
                        if (inSubpackage || (inEntityPackage && !privateValue && (!persistent || privateNested))) {
                            events.add(SimpleConditionEvent.violated(item,
                                item.getName() + " 은 " + entityPackage
                                    + " 의 엔티티나 실제 영속 ID 또는 private 비영속 구현 값이어야 한다"));
                        }
                    }
                }


                @Override
                public void finish(ConditionEvents events) {
                    if (entityCount == 0) {
                        events.add(SimpleConditionEvent.violated(root,
                            root + " 의 " + String.join(", ", owners) + " 엔티티 검사 대상이 0개다"));
                    }
                    // 이 규칙은 static 칸에 남는다. 타입 하나가 클래스 그래프 전체를 붙잡으므로 검사가 끝나면 비운다.
                    idClasses.clear();
                }
            }).as("EMBEDDED_IDS_WITH_ENTITIES: " + owners + " 영속 ID 는 엔티티와 같은 패키지에 둔다");
    }


    private static boolean isOwnedEntity(JavaClass item, String root, List<String> owners) {
        return item.isAnnotatedWith(Entity.class) && owners.stream().anyMatch(feature -> item.getPackageName().equals(root + "." + feature) || item.getPackageName().startsWith(root + "." + feature + "."));
    }


    /** 필드·getter 와 영속 상속 선언을 함께 읽어 실제 엔티티에 적용되는 ID 타입만 모은다. */
    private static Set<JavaClass> persistentIdsOf(JavaClass entity) {
        Set<JavaClass> ids = new HashSet<>();
        boolean foundIdClass = false;
        for (JavaClass declaration : entity.getClassHierarchy()) {
            if (!declaration.equals(entity) && !declaration.isAnnotatedWith(MappedSuperclass.class)
                && !declaration.isAnnotatedWith(Entity.class)) {
                continue;
            }
            declaration.getFields().stream().filter(field -> field.isAnnotatedWith(EmbeddedId.class))
                .forEach(field -> ids.add(field.getRawType()));
            declaration.getMethods().stream().filter(method -> method.isAnnotatedWith(EmbeddedId.class))
                .forEach(method -> ids.add(method.getRawReturnType()));
            // 더 가까운 영속 선언의 IdClass 가 상속 선언보다 우선한다.
            if (!foundIdClass && declaration.isAnnotatedWith(IdClass.class)) {
                ids.add(idClassOf(declaration));
                foundIdClass = true;
            }
        }
        return ids;
    }


    private static JavaClass idClassOf(JavaClass item) {
        return (JavaClass)item.getAnnotationOfType(IdClass.class.getName()).get("value").orElseThrow();
    }


    private static void checkIdPackage(JavaClass entity, JavaClass id, ConditionEvents events) {
        if (!entity.getPackageName().equals(id.getPackageName())) {
            events.add(SimpleConditionEvent.violated(entity,
                entity.getName() + " 의 영속 ID " + id.getName() + " 는 소유 엔티티와 같은 패키지여야 한다"));
        }
    }


    private static DescribedPredicate<JavaClass> enclosedByServiceOrInfra() {
        return new DescribedPredicate<>("바깥 클래스가 서비스이거나 infra 안에 있다") {
            @Override
            public boolean test(JavaClass item) {
                return item.getEnclosingClass()
                    .map(outer -> outer.isAnnotatedWith(Service.class)
                        || outer.isAnnotatedWith(Component.class)
                        || outer.isAnnotatedWith(Repository.class)
                        || resideInAPackage("..infra..").test(outer))
                    .orElse(false);
            }
        };
    }


    /** 생성자 인자나 필드의 타입이 {@code types} 가운데 하나면 위반이다. */
    private static ArchCondition<JavaClass> notHoldAny(List<Class<?>> types) {
        return new ArchCondition<>("실행 중에 쓰는 설정 record 를 생성자 인자나 필드로 갖지 않는다") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                for (Class<?> type : types) {
                    if (holds(item, type)) {
                        events.add(SimpleConditionEvent.violated(
                            item, item.getName() + " 가 " + type.getSimpleName() + " 을 생성자 인자나 필드로 갖는다"));
                    }
                }
            }
        };
    }


    /** {@code HermesProperties} 를 쥐고 {@code runTimeout()} 이나 {@code pollInterval()} 을 부르면 위반이다. */
    private static ArchCondition<JavaClass> notReadHermesTimeoutsFromInjectedProperties() {
        return new ArchCondition<>("HermesProperties 를 쥐고 runTimeout 이나 pollInterval 을 부르지 않는다") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                boolean reads = item.getMethodCallsFromSelf().stream()
                    .anyMatch(call -> call.getTargetOwner().isEquivalentTo(HermesProperties.class)
                        && HERMES_LIVE_ACCESSORS.contains(call.getName()));
                if (reads && holds(item, HermesProperties.class)) {
                    events.add(SimpleConditionEvent.violated(
                        item, item.getName() + " 가 HermesProperties 를 쥐고 runTimeout 이나 pollInterval 을 부른다"));
                }
            }
        };
    }


    /** 그 클래스가 {@code type} 을 필드로 갖거나 생성자 인자로 받는지 본다. */
    private static boolean holds(JavaClass item, Class<?> type) {
        for (JavaField field : item.getFields()) {
            if (field.getRawType().isEquivalentTo(type)) {
                return true;
            }
        }
        for (JavaConstructor constructor : item.getConstructors()) {
            if (constructor.getRawParameterTypes().stream().anyMatch(each -> each.isEquivalentTo(type))) {
                return true;
            }
        }
        return false;
    }


    /** 그 클래스와 바깥 클래스, 그들의 상위 클래스 어디에도 {@code @Tag("mysql")} 이 없다. JUnit 의 {@code Tag} 는 상속된다. */
    private static DescribedPredicate<JavaClass> notMysqlTest() {
        return new DescribedPredicate<>("MySQL 검사가 아니다") {
            @Override
            public boolean test(JavaClass item) {
                Optional<JavaClass> current = Optional.of(item);
                while (current.isPresent()) {
                    JavaClass each = current.get();
                    if (taggedMysql(each)
                        || each.getAllRawSuperclasses().stream().anyMatch(ArchitectureRules::taggedMysql)) {
                        return false;
                    }
                    current = each.getEnclosingClass();
                }
                return true;
            }
        };
    }


    private static boolean taggedMysql(JavaClass item) {
        return item.tryGetAnnotationOfType(Tag.class)
            .map(tag -> "mysql".equals(tag.value()))
            .orElse(false);
    }


    private static ArchCondition<JavaClass> notDeclareContextSplitting() {
        return new ArchCondition<>("컨텍스트를 나누는 주석을 클래스, 필드, 메서드에 두지 않는다") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                for (String type : CONTEXT_SPLITTING_CLASS_ANNOTATIONS) {
                    if (item.isAnnotatedWith(type)) {
                        events.add(SimpleConditionEvent.violated(
                            item, item.getName() + " 에 @" + simpleNameOf(type) + " 이 붙었다"));
                    }
                }
                for (JavaField field : item.getFields()) {
                    for (String type : CONTEXT_SPLITTING_FIELD_ANNOTATIONS) {
                        if (field.isAnnotatedWith(type)) {
                            events.add(SimpleConditionEvent.violated(
                                field, field.getFullName() + " 에 @" + simpleNameOf(type) + " 이 붙었다"));
                        }
                    }
                }
                for (JavaMethod method : item.getMethods()) {
                    for (String type : CONTEXT_SPLITTING_METHOD_ANNOTATIONS) {
                        if (method.isAnnotatedWith(type)) {
                            events.add(SimpleConditionEvent.violated(
                                method, method.getFullName() + " 에 @" + simpleNameOf(type) + " 이 붙었다"));
                        }
                    }
                }
            }
        };
    }


    private static String simpleNameOf(String annotationName) {
        return annotationName.substring(annotationName.lastIndexOf('.') + 1);
    }


    private static ArchCondition<JavaClass> notEnclosedByController() {
        return new ArchCondition<>("바깥 클래스의 단순 이름이 Controller 로 끝나지 않는다") {
            @Override
            public void check(JavaClass item, ConditionEvents events) {
                Optional<JavaClass> enclosing = item.getEnclosingClass();
                while (enclosing.isPresent()) {
                    if (enclosing.get().getSimpleName().endsWith("Controller")) {
                        events.add(SimpleConditionEvent.violated(
                            item,
                            item.getName() + " 가 컨트롤러 " + enclosing.get().getName() + " 안에 있다"));
                        return;
                    }
                    enclosing = enclosing.get().getEnclosingClass();
                }
            }
        };
    }
}
