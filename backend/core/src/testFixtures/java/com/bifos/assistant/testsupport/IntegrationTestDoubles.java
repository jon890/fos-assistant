package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.domain.CdpTarget;
import java.util.List;
import com.bifos.assistant.browser.application.FakeBrowserScreens;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskStop;
import com.bifos.assistant.connector.handoff.application.HandoffLoginJudgeRuns;
import com.bifos.assistant.chat.artifact.config.LinkImageProperties;
import com.bifos.assistant.chat.artifact.infra.LinkImageFetcher;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.shared.config.LiveProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import com.bifos.assistant.people.infra.AllowedPersonRepository;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.orm.jpa.AbstractEntityManagerFactoryBean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * {@link BackendIntegrationTest} 의 공통 대역이다.
 *
 * <p>여기 둔 빈은 상태를 갖는다. {@link IntegrationTestIsolation} 이 검사마다 비운다. 몇 검사만 쓰는 대역은 꺼 두면 아무것도 하지
 * 않게 만들어 여기 둔다. 쓰는 검사가 켜고 공통 확장이 검사 뒤에 끈다. 꺼 둔 상태에서 운영 동작을 바꾸는 대역은 더하지 않는다. 모든
 * 검사의 동작이 바뀐다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class IntegrationTestDoubles {

    /** 답 중 글 판단을 자기 테스트 사용자에게만 켠다. 기능 설정은 끈 채 둔다(docs/features/chat/mid-turn-message/design.md 의 「검증 전략」). */
    @Bean
    MidTurnTestUsersList midTurnTestUsers() {
        return new MidTurnTestUsersList();
    }


    /** 맡긴 일 목록을 검사가 정한다. 꺼 두면 실제 구현을 부른다. */
    @Bean
    @Primary
    SwitchableOpenWorks switchableOpenWorks(DelegatedTaskStop real) {
        return new SwitchableOpenWorks(real);
    }


    /**
     * 꺼져 있을 때는 SQL을 바꾸지 않는다. 검사마다 별도 Spring 컨텍스트를 띄우지 않는다.
     * 질의 수 검사가 자기 스레드의 SQL 만 세도록 {@link ThreadSqlCounter} 를 앞에 둔다.
     */
    @Bean
    HibernatePropertiesCustomizer memorySearchSqlInspection() {
        return properties -> properties.put(
            "hibernate.session_factory.statement_inspector", new ThreadSqlCounter(new MemorySearchSqlProbe()));
    }


    /**
     * 저장소를 늦게 만드는 모드(bootstrap-mode=lazy)에서 Boot 는 EntityManagerFactory 를 배경 실행기로 띄운다. 검사 컨텍스트에서는
     * 그 배경 작업이 끝나지 않아 기동이 멈췄으므로(2026-12-15 측정) 실행기를 떼어 같은 스레드에서 띄운다.
     */
    /** 검사 인스턴스가 받는 저장소는 지연 프록시가 아니라 실제 빈(spy 포함)이다. 까닭은 {@link EagerTestInjection} 이 갖는다. */
    @Bean
    static BeanFactoryPostProcessor eagerTestInjection() {
        return EagerTestInjection.install();
    }


    @Bean
    static BeanPostProcessor synchronousEntityManagerFactory() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String name) {
                if (bean instanceof AbstractEntityManagerFactoryBean factory) {
                    factory.setBootstrapExecutor(null);
                }
                return bean;
            }
        };
    }


    @Bean
    static BeanPostProcessor memorySearchStatementObservation() {
        return MemorySearchSqlProbe.observeStatements();
    }


    /** 표본 가격표 파일의 실제 경로를 담는 속성이다. {@link SamplePriceCatalog} 가 자리표시자로 읽는다. */
    public static final String SAMPLE_PRICE_CATALOG_PATH = "test.sample-price-catalog-path";

    /** 가격표의 버전은 파일 수정 시각에서 나온다. 검사가 같은 버전 문자열을 단언할 수 있게 시각을 고정한다. */
    private static final Instant SAMPLE_PRICE_CATALOG_MODIFIED_AT = Instant.parse("2026-09-17T04:00:00Z");


    @Bean
    @Primary
    StubHermesRunsClient stubHermesRunsClient() {
        return new StubHermesRunsClient();
    }


    /** Hermes 가 아닌 런타임을 프로세스 없이 흉내 낸다. 그 런타임의 에이전트를 만든 검사만 닿는다. */
    @Bean
    @Primary
    FakeAcpAgent fakeAcpAgent() {
        return new FakeAcpAgent();
    }


    /** 웹 푸시 요청을 네트워크 없이 모은다. 검사가 정하지 않으면 201 을 돌려준다. */
    @Bean
    @Primary
    RecordingWebPushClient recordingWebPushClient() {
        return new RecordingWebPushClient();
    }


    /** catalog 가 시작을 선언한 원고 저장 검사만 닿는다. */
    @Bean
    @Primary
    RecordingContentDraftJobStarter recordingContentDraftJobStarter() {
        return new RecordingContentDraftJobStarter();
    }


    /** 운영 시계 빈을 받는 곳이 이 시계를 받는다. */
    @Bean
    @Primary
    TestClock testClock() {
        return new TestClock();
    }


    /** 운영 코드가 띄우는 요청 밖 작업을 쥐어, 검사가 끝날 때 기다린다. */
    @Bean
    @Primary
    TrackingBackgroundTasks trackingBackgroundTasks() {
        return new TrackingBackgroundTasks();
    }


    /**
     * 기본은 모든 예약을 실제로 건다. 운영에 스케줄러 빈이 없어 이 빈이 {@code @Scheduled} 실행까지 맡는다.
     *
     * <p>Boot 자동 설정의 builder 로 만들어 운영 스케줄러와 같은 {@code spring.task.scheduling.*} 값(스레드 수, 이름 앞부분, 종료 대기)을
     * 받는다.
     */
    @Bean
    @Primary
    CapturingTaskScheduler capturingTaskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.configure(new CapturingTaskScheduler());
    }


    /** 기본은 아무것도 모으지 않는다. */
    @Bean
    WakeRetryThreads wakeRetryThreads() {
        return new WakeRetryThreads();
    }


    /** 기본은 아무것도 적지 않는다. */
    @Bean
    ConnectorChangeRecorder connectorChangeRecorder() {
        return new ConnectorChangeRecorder();
    }


    /** 기본은 사건을 받아도 아무것도 하지 않는다. */
    @Bean
    FailingAccessRevoker failingAccessRevoker() {
        return new FailingAccessRevoker();
    }


    /** 비어 있으면 결과를 내지 않는다. */
    @Bean
    TestAutoTurnResultSource testAutoTurnResultSource() {
        return new TestAutoTurnResultSource();
    }


    /** 후보를 내지 않는다. 기본은 읽기도 실패하지 않는다. */
    @Bean
    AttentionTestCandidates.FailingCandidates failingAttentionCandidates() {
        return new AttentionTestCandidates.FailingCandidates();
    }


    /** 후보를 내지 않고 읽은 횟수만 센다. */
    @Bean
    AttentionTestCandidates.ReadCountingCandidates readCountingAttentionCandidates() {
        return new AttentionTestCandidates.ReadCountingCandidates();
    }


    /** 링크 사진 받기의 바깥 웹이다. 테스트마다 비운다. */
    @Bean
    FakeLinkImageWeb fakeLinkImageWeb() {
        return new FakeLinkImageWeb();
    }


    @Bean
    TestPrimaryAgents testPrimaryAgents(AllowedPersonRepository people) {
        return new TestPrimaryAgents(people);
    }


    /** 바깥 DNS 와 네트워크 대신 {@link FakeLinkImageWeb} 으로 받는다. 주소 검사와 내부망 판정은 운영 코드 그대로다. */
    @Bean
    @Primary
    LinkImageFetcher fakeLinkImageFetcher(LinkImageProperties properties, FakeLinkImageWeb web) {
        return new LinkImageFetcher(properties, web::resolve, web);
    }


    /** 운영 proxy 자리에 들어간다. 운영 코드는 브라우저 기능이 켜져 있을 때만 부른다. */
    @Bean
    @Primary
    FakeBrowserRuntime fakeBrowserRuntime() {
        return new FakeBrowserRuntime();
    }


    /** 로그인 판단 실행이다. 답을 정하지 않으면 운영 구현에 넘긴다. */
    @Bean
    @Primary
    SwitchableLoginJudgeRuns switchableLoginJudgeRuns(HandoffLoginJudgeRuns real) {
        return new SwitchableLoginJudgeRuns(real);
    }


    /** 메모리의 탭 창구와 탭 연결이다. 운영 코드는 브라우저 기능이 켜져 있을 때만 부른다. */
    @Bean
    @Primary
    FakeCdpTargets fakeCdpTargets() {
        return new FakeCdpTargets();
    }


    /** 메모리의 탭 창구의 읽기 답으로 화면을 읽는 브라우저 서비스의 로그인 동작이다. */
    @Bean
    @Primary
    FakeCdpLoginLink fakeCdpLoginLink(FakeCdpTargets cdp) {
        return new FakeCdpLoginLink(cdp);
    }


    /** 메모리의 탭 창구에서 지금 화면을 골라 읽는 브라우저 서비스의 화면 동작이다. */
    @Bean
    @Primary
    FakeBrowserScreens fakeBrowserScreens(FakeCdpTargets cdp) {
        FakeBrowserScreens screens = new FakeBrowserScreens(
            () -> List.copyOf(cdp.pages), tab -> cdp.pageRead, () -> cdp.openers(null), url -> cdp.create(null, url));
        screens.documentIsTab = true;
        screens.moved = (tabId, url) -> {
            String arrived = cdp.navigationDestination == null ? url : cdp.navigationDestination;
            cdp.pages.replaceAll(page -> page.id().equals(tabId) ? new CdpTarget(tabId, page.title(), arrived) : page);
            return arrived;
        };
        return screens;
    }


    /**
     * 늘 준비된 브라우저 서비스다. 탭 정리는 하지 않아, 검사가 켜기 전에 넣어 둔 탭을 켜기가 닫지 않는다. 운영 코드는 브라우저 기능이 켜져
     * 있을 때만 부른다.
     */
    @Bean
    @Primary
    FakeBrowserService fakeBrowserService() {
        return FakeBrowserService.ready();
    }


    /** 받은 조각을 되돌려 주는 Chrome 쪽 중계다. 운영 코드는 중계 WebSocket 이 열릴 때만 부른다. */
    @Bean
    @Primary
    EchoCdpRelayConnector echoCdpRelayConnector() {
        return new EchoCdpRelayConnector();
    }


    /**
     * 운영의 {@link LiveProperties} 빈을 모두 {@link OverridableLiveProperties} 로 감싼다. 빈 이름과 정의는 그대로라, 제네릭 타입으로
     * 주입받는 곳은 {@code @Bean} 메서드의 반환형으로 같은 빈을 받는다.
     */
    @Bean
    static BeanPostProcessor overridableLiveProperties() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof LiveProperties<?> live && !(bean instanceof OverridableLiveProperties<?>)) {
                    return new OverridableLiveProperties<>(live);
                }
                return bean;
            }
        };
    }


    /** 표본 가격표의 경로를 넣는다. 값을 읽을 때마다 파일의 수정 시각을 고정한다. */
    @Bean
    DynamicPropertyRegistrar samplePriceCatalogPath() {
        return registry -> registry.add(SAMPLE_PRICE_CATALOG_PATH, () -> sampleCatalog().toString());
    }


    private static Path sampleCatalogFile;


    private static Path sampleCatalog() {
        try {
            // testFixtures 는 jar 라 classpath URI 를 파일로 열 수 없다. 수정 시각을 박을 복사본을 둔다.
            if (sampleCatalogFile == null) {
                Path file = Files.createTempFile("models-dev-sample", ".json");
                file.toFile().deleteOnExit();
                try (InputStream in = IntegrationTestDoubles.class.getResourceAsStream("/pricing/models-dev-sample.json")) {
                    Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
                }
                sampleCatalogFile = file;
            }
            Files.setLastModifiedTime(sampleCatalogFile, FileTime.from(SAMPLE_PRICE_CATALOG_MODIFIED_AT));
            return sampleCatalogFile;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
