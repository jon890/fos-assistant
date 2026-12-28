package com.bifos.assistant.architecture;

import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.targetOwner;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.type;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftJobPage;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftJobView;
import com.bifos.assistant.chat.contentdraft.application.dto.ContentDraftSaveRequestView;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftJobQueries;
import com.bifos.assistant.chat.contentdraft.application.port.ContentDraftSaveRequests;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.contentdraft.application.service.ContentDraftJobs;
import com.bifos.assistant.connector.contentdraft.application.service.ContentDraftSaveStart;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.memory.evaluation.application.EvaluationMemories;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.orchestration.delegation.application.AgentRunner;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.subscription.application.service.ProviderCredentialService;
import com.bifos.assistant.subscription.domain.ProviderCredential;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.infra.repository.WorkLogRepository;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import jakarta.persistence.Entity;
import java.io.File;
import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * {@link ArchitectureRules} 의 규칙을 운영 코드에 건다.
 * 지금 있는 위반은 {@code backend/app/config/archunit/store/} 의 기준 파일에 얼려 두고 새 위반만 실패시킨다.
 *
 * <p>운영과 테스트 클래스 전체의 그래프는 저장소 코드 양에 비례해 수백 MB 다. 이 클래스를 시작할 때 한 번 읽고 끝나면 놓아,
 * 같은 JVM 의 다른 테스트가 그 힙을 쓰게 한다. 전체 그래프를 보는 검사는 모두 이 클래스에 두고 그래프를 밖에 내주지 않는다.
 */
@Tag("architecture")
class ArchitectureRulesTest {

    /** Gradle testFixtures 클래스 디렉터리는 ArchUnit 의 테스트 위치 규칙에 들지 않는다. */
    static final ImportOption FIXTURES = new ImportOption.DoNotIncludeGradleTestFixtures();

    static final ImportOption MAIN_ONLY = location -> ImportOption.Predefined.DO_NOT_INCLUDE_TESTS.includes(location) && FIXTURES.includes(location);

    /** 테스트와 testFixtures 를 함께 읽는다. 운영 클래스만 빼는 쪽은 {@link #MAIN_ONLY} 다. */
    static final ImportOption TESTS_ONLY = location -> ImportOption.Predefined.ONLY_INCLUDE_TESTS.includes(location) || !FIXTURES.includes(location);

    private static JavaClasses mainClasses;
    private static JavaClasses testClasses;

    @TempDir
    Path temporary;


    @BeforeAll
    static void setUp() {
        mainClasses = read(MAIN_ONLY);
        testClasses = read(TESTS_ONLY);
    }


    @AfterAll
    static void tearDown() {
        mainClasses = null;
        testClasses = null;
    }


    private static JavaClasses read(ImportOption option) {
        return new ClassFileImporter()
            .withImportOption(option)
            .importPackages("com.bifos.assistant");
    }


    /** 소스와 클래스는 테스트 임시 경로에만 두며 이후 placement 검사도 이 빌더를 재사용한다. */
    static JavaClasses compileFixture(Path directory, Map<String, String> sources) throws IOException {
        Path sourceRoot = Files.createDirectories(directory.resolve("sources"));
        Path classesRoot = Files.createDirectories(directory.resolve("classes"));
        List<File> files = new ArrayList<>();
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = sourceRoot.resolve(source.getKey().replace('.', '/') + ".java");
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue(), StandardCharsets.UTF_8);
            files.add(file.toFile());
        }
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        boolean compiled;
        // file manager 는 classpath 의 jar 를 열어 둔다. 테스트마다 새로 만들면 Spring 까지 든 classpath 를 매번 다시 읽어
        // 배치 검사 클래스 하나가 수십 초를 썼다. JVM 안에서 하나를 함께 쓰고, javac 가 스레드에 안전하지 않아 한 번에 하나만 컴파일한다.
        synchronized (FixtureCompiler.class) {
            var manager = FixtureCompiler.MANAGER;
            List<String> options = List.of("-proc:none", "-classpath", FixtureCompiler.CLASSPATH, "-d", classesRoot.toString());
            compiled = FixtureCompiler.COMPILER.getTask(
                null, manager, diagnostics, options, null, manager.getJavaFileObjectsFromFiles(files))
                .call();
        }
        assertThat(compiled)
            .as("fixture 컴파일 진단: %s", diagnostics.getDiagnostics())
            .isTrue();
        return new ClassFileImporter().importPath(classesRoot);
    }


    /** 배치 검사가 함께 쓰는 fixture 컴파일러다. 처음 쓸 때 한 번 만든다. */
    private static final class FixtureCompiler {
        static final JavaCompiler COMPILER = Objects.requireNonNull(ToolProvider.getSystemJavaCompiler(), "fixture 컴파일은 JDK 를 요구한다");
        static final StandardJavaFileManager MANAGER = COMPILER.getStandardFileManager(null, null, StandardCharsets.UTF_8);
        static final String CLASSPATH = fixtureClasspath();
    }


    private static String fixtureClasspath() {
        Set<String> entries = new LinkedHashSet<>(
            List.of(System.getProperty("java.class.path").split(File.pathSeparator)));
        for (ClassLoader loader = Thread.currentThread().getContextClassLoader(); loader != null; loader = loader.getParent()) {
            if (loader instanceof URLClassLoader urls) {
                for (var url : urls.getURLs()) {
                    entries.add(new File(url.getPath()).toString());
                }
            }
        }
        for (Class<?> anchor : List.of(Service.class, Entity.class, RequestMapping.class)) {
            entries.add(new File(anchor.getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .getPath())
                    .toString());
        }
        return String.join(File.pathSeparator, entries);
    }


    @Test
    @DisplayName("구조 검사는 모든 Gradle 모듈의 운영 클래스와 테스트 클래스를 읽는다")
    void readsEveryGradleModule() throws IOException {
        var include = Pattern.compile("(?m)^include\\((.+)\\)$").matcher(Files.readString(Path.of("settings.gradle.kts")));
        assertThat(include.find()).isTrue();
        for (String name : include.group(1).split(",")) {
            String module = name.strip().replace("\"", "");
            assertThat(readsModule(mainClasses, module)).as("%s 의 운영 클래스", module).isTrue();
            if (Files.isDirectory(Path.of(module, "src/test/java"))) {
                assertThat(readsModule(testClasses, module)).as("%s 의 테스트 클래스", module).isTrue();
            }
        }
    }


    private static boolean readsModule(JavaClasses classes, String module) {
        return classes.stream()
            .anyMatch(type -> type.getSource().orElseThrow().getUri().toString().contains("/" + module + "/build/"));
    }


    @Test
    @DisplayName("생성 시각만 지정한 listener 와 시계 선언을 쓴다")
    void checksAuditingDeclarations() {
        ArchitectureRules.AUDITING_LISTENERS_AND_CLOCK.check(mainClasses);
    }


    @Test
    @DisplayName("기존 층 규칙은 기능별 하위 패키지의 정상 흐름도 허용한다")
    void acceptsFeatureLayerFixture() throws IOException {
        JavaClasses fixture = compileFixture(
            temporary,
            Map.of(
                "com.bifos.assistant.fixture.presentation.Controller", """
                        package com.bifos.assistant.fixture.presentation;
                        import com.bifos.assistant.fixture.application.UseCase;
                        public class Controller { UseCase service; }
                        """,
                "com.bifos.assistant.fixture.application.UseCase", """
                        package com.bifos.assistant.fixture.application;
                        import com.bifos.assistant.fixture.infra.Store;
                        public class UseCase { Store store; }
                        """,
                "com.bifos.assistant.fixture.infra.Store", """
                        package com.bifos.assistant.fixture.infra;
                        import com.bifos.assistant.fixture.domain.Policy;
                        public class Store { Policy policy; }
                        """,
                "com.bifos.assistant.fixture.domain.Policy", """
                        package com.bifos.assistant.fixture.domain;
                        public class Policy {}
                        """));
        assertThat(fixture).hasSize(4);
        ArchitectureRules.LAYER_DIRECTION.check(fixture);
        ArchitectureRules.DOMAIN_DOES_NOT_DEPEND_ON_WEB.check(fixture);
    }


    @Test
    @DisplayName("기존 층 규칙은 기능별 컨트롤러에서 infra 로 바로 가는 의존을 거절한다")
    void rejectsFeatureControllerInfraFixture() throws IOException {
        JavaClasses fixture = compileFixture(
            temporary,
            Map.of(
                "com.bifos.assistant.fixture.application.UseCase", """
                        package com.bifos.assistant.fixture.application;
                        public class UseCase {}
                        """,
                "com.bifos.assistant.fixture.domain.Policy", """
                        package com.bifos.assistant.fixture.domain;
                        public class Policy {}
                        """,
                "com.bifos.assistant.fixture.presentation.Controller", """
                        package com.bifos.assistant.fixture.presentation;
                        import com.bifos.assistant.fixture.infra.Store;
                        public class Controller { Store store; }
                        """,
                "com.bifos.assistant.fixture.infra.Store", """
                        package com.bifos.assistant.fixture.infra;
                        public class Store {}
                        """));
        assertThat(fixture).hasSize(4);
        assertThat(ArchitectureRules.LAYER_DIRECTION
            .evaluate(fixture)
            .getFailureReport()
            .toString())
                .contains("fixture.presentation.Controller", "fixture.infra.Store", "층은 presentation");
    }


    @Test
    @DisplayName("기존 기능 domain 규칙은 presentation 과 Spring Web 의존을 거절한다")
    void rejectsFeatureDomainWebFixture() throws IOException {
        JavaClasses fixture = compileFixture(
            temporary,
            Map.of(
                "com.bifos.assistant.fixture.application.UseCase", """
                        package com.bifos.assistant.fixture.application;
                        public class UseCase {}
                        """,
                "com.bifos.assistant.fixture.infra.Store", """
                        package com.bifos.assistant.fixture.infra;
                        public class Store {}
                        """,
                "com.bifos.assistant.fixture.domain.Policy", """
                        package com.bifos.assistant.fixture.domain;
                        import com.bifos.assistant.fixture.presentation.Controller;
                        import org.springframework.http.HttpStatus;
                        public class Policy {
                            Controller controller;
                            HttpStatus status;
                        }
                        """,
                "com.bifos.assistant.fixture.presentation.Controller", """
                        package com.bifos.assistant.fixture.presentation;
                        public class Controller {}
                        """));
        assertThat(fixture).hasSize(4);
        assertThat(ArchitectureRules.DOMAIN_DOES_NOT_DEPEND_ON_WEB
            .evaluate(fixture)
            .getFailureReport()
            .toString())
                .contains(
                    "fixture.domain.Policy",
                    "fixture.presentation.Controller",
                    "HttpStatus",
                    "domain 은 웹 계층");
        assertThat(ArchitectureRules.LAYER_DIRECTION.evaluate(fixture).hasViolation())
            .isTrue();
    }


    @Test
    @DisplayName("기존 층 규칙은 목적별 하위 패키지의 정상 흐름도 허용한다")
    void acceptsLayerFixture() throws IOException {
        JavaClasses fixture = compileFixture(
            temporary,
            Map.of(
                "com.bifos.assistant.fixture.admin.presentation.Controller", """
                        package com.bifos.assistant.fixture.admin.presentation;
                        import com.bifos.assistant.fixture.admin.application.UseCase;
                        public class Controller { UseCase service; }
                        """,
                "com.bifos.assistant.fixture.admin.application.UseCase", """
                        package com.bifos.assistant.fixture.admin.application;
                        import com.bifos.assistant.fixture.infra.Store;
                        public class UseCase { Store store; }
                        """,
                "com.bifos.assistant.fixture.infra.Store", """
                        package com.bifos.assistant.fixture.infra;
                        import com.bifos.assistant.fixture.domain.Policy;
                        public class Store { Policy policy; }
                        """,
                "com.bifos.assistant.fixture.domain.Policy", """
                        package com.bifos.assistant.fixture.domain;
                        public class Policy {}
                        """));
        assertThat(fixture).hasSize(4);
        ArchitectureRules.LAYER_DIRECTION.check(fixture);
        ArchitectureRules.DOMAIN_DOES_NOT_DEPEND_ON_WEB.check(fixture);
    }


    @Test
    @DisplayName("기존 층 규칙은 목적별 컨트롤러에서 infra 로 바로 가는 의존을 거절한다")
    void rejectsControllerInfraFixture() throws IOException {
        JavaClasses fixture = compileFixture(
            temporary,
            Map.of(
                "com.bifos.assistant.fixture.admin.application.UseCase", """
                        package com.bifos.assistant.fixture.admin.application;
                        public class UseCase {}
                        """,
                "com.bifos.assistant.fixture.admin.domain.Policy", """
                        package com.bifos.assistant.fixture.admin.domain;
                        public class Policy {}
                        """,
                "com.bifos.assistant.fixture.admin.presentation.Controller", """
                        package com.bifos.assistant.fixture.admin.presentation;
                        import com.bifos.assistant.fixture.infra.Store;
                        public class Controller { Store store; }
                        """,
                "com.bifos.assistant.fixture.infra.Store", """
                        package com.bifos.assistant.fixture.infra;
                        public class Store {}
                        """));
        assertThat(fixture).hasSize(4);
        assertThat(ArchitectureRules.LAYER_DIRECTION
            .evaluate(fixture)
            .getFailureReport()
            .toString())
                .contains("fixture.admin.presentation.Controller", "fixture.infra.Store", "층은 presentation");
    }


    @Test
    @DisplayName("기존 domain 규칙은 presentation 과 Spring Web 의존을 거절한다")
    void rejectsDomainWebFixture() throws IOException {
        JavaClasses fixture = compileFixture(
            temporary,
            Map.of(
                "com.bifos.assistant.fixture.admin.application.UseCase", """
                        package com.bifos.assistant.fixture.admin.application;
                        public class UseCase {}
                        """,
                "com.bifos.assistant.fixture.infra.Store", """
                        package com.bifos.assistant.fixture.infra;
                        public class Store {}
                        """,
                "com.bifos.assistant.fixture.admin.domain.Policy", """
                        package com.bifos.assistant.fixture.admin.domain;
                        import com.bifos.assistant.fixture.admin.presentation.Controller;
                        import org.springframework.http.HttpStatus;
                        public class Policy {
                            Controller controller;
                            HttpStatus status;
                        }
                        """,
                "com.bifos.assistant.fixture.admin.presentation.Controller", """
                        package com.bifos.assistant.fixture.admin.presentation;
                        public class Controller {}
                        """));
        assertThat(fixture).hasSize(4);
        assertThat(ArchitectureRules.DOMAIN_DOES_NOT_DEPEND_ON_WEB
            .evaluate(fixture)
            .getFailureReport()
            .toString())
                .contains(
                    "fixture.admin.domain.Policy",
                    "fixture.admin.presentation.Controller",
                    "HttpStatus",
                    "domain 은 웹 계층");
        assertThat(ArchitectureRules.LAYER_DIRECTION.evaluate(fixture).hasViolation())
            .isTrue();
    }


    @Test
    @DisplayName("최상위 패키지가 층 순서의 위쪽을 새로 쓰지 않는다")
    void topLevelPackagesFollowLayerOrder() {
        FreezingArchRule.freeze(ArchitectureRules.TOP_LEVEL_PACKAGES_FOLLOW_LAYER_ORDER)
            .check(mainClasses);
    }


    @Test
    @DisplayName("shared 가 다른 최상위 패키지를 새로 쓰지 않는다")
    void sharedDoesNotDependOnDomains() {
        FreezingArchRule.freeze(ArchitectureRules.SHARED_DOES_NOT_DEPEND_ON_DOMAINS)
            .check(mainClasses);
    }


    @Test
    @DisplayName("user 는 shared 밖의 기능을 쓰지 않는다")
    void userUsesOnlyShared() {
        ArchitectureRules.USER_USES_ONLY_SHARED.check(mainClasses);
    }


    @Test
    @DisplayName("user 모듈에 둔 클래스는 user 와 shared 와 같은 모듈만 쓴다")
    void userModuleUsesOnlyUserAndShared() {
        assertThat(mainClasses.stream()
            .anyMatch(type -> ArchitectureRules.IN_USER_MODULE.test(type)
                && type.getPackageName().startsWith("com.bifos.assistant.subscription")))
                    .as("user 모듈의 subscription 클래스")
                    .isTrue();
        assertThat(ArchitectureRules.OUTSIDE_USER_MODULE_BOUNDARY.test(mainClasses.get(OwnedTextCipher.class)))
            .as("crypto")
            .isTrue();
        assertThat(ArchitectureRules.OUTSIDE_USER_MODULE_BOUNDARY.test(mainClasses.get(ProviderCredentialService.class)))
            .as("core 의 subscription 서비스")
            .isTrue();
        assertThat(ArchitectureRules.OUTSIDE_USER_MODULE_BOUNDARY.test(mainClasses.get(ProviderCredential.class)))
            .as("user 모듈의 저장 값")
            .isFalse();
        ArchitectureRules.USER_MODULE_USES_ONLY_USER_AND_SHARED.check(mainClasses);
    }


    @Test
    @DisplayName("아래 층이 위 층을 새로 쓰지 않고 presentation 이 infra 를 새로 바로 쓰지 않는다")
    void layerDirection() {
        FreezingArchRule.freeze(ArchitectureRules.LAYER_DIRECTION).check(mainClasses);
    }


    @Test
    @DisplayName("application 직하에 빈이 아닌 타입이 새로 생기지 않는다")
    void applicationRootHoldsOnlyBeans() {
        FreezingArchRule.freeze(ArchitectureRules.APPLICATION_ROOT_HOLDS_ONLY_BEANS).check(mainClasses);
    }


    @Test
    @DisplayName("application 아래에 service, support, dto, port 가 아닌 하위 패키지가 생기지 않는다")
    void applicationSubpackagesAreKnown() {
        ArchitectureRules.APPLICATION_SUBPACKAGES_ARE_KNOWN.check(mainClasses);
    }


    @Test
    @DisplayName("application 직하에 기준 파일에 없는 타입이 새로 생기지 않고, 옮긴 타입은 기준 파일에 남지 않는다")
    void applicationRootTakesNoNewTypes() {
        ArchitectureRules.APPLICATION_ROOT_TAKES_NO_NEW_TYPES.check(mainClasses);
    }


    @Test
    @DisplayName("support 의 도우미를 다른 하위 기능이나 컨트롤러가 쓰지 않는다")
    void supportStaysInItsSubFeature() {
        ArchitectureRules.SUPPORT_STAYS_IN_ITS_SUB_FEATURE.check(mainClasses);
    }


    @Test
    @DisplayName("port 패키지에는 인터페이스와 그 예외만 있다")
    void portPackageHoldsOnlyInterfaces() {
        ArchitectureRules.PORT_PACKAGE_HOLDS_ONLY_INTERFACES.check(mainClasses);
    }


    @Test
    @DisplayName("dto 패키지에는 값만 있다")
    void dtoPackageHoldsOnlyValues() {
        ArchitectureRules.DTO_PACKAGE_HOLDS_ONLY_VALUES.check(mainClasses);
    }


    @Test
    @DisplayName("ConfigurationProperties 가 config 밖에 새로 생기지 않는다")
    void configurationPropertiesInConfig() {
        ArchitectureRules.CONFIGURATION_PROPERTIES_IN_CONFIG.check(mainClasses);
    }


    @Test
    @DisplayName("config 패키지에 설정과 Configuration 만 있다")
    void configHoldsOnlyConfiguration() {
        ArchitectureRules.CONFIG_HOLDS_ONLY_CONFIGURATION.check(mainClasses);
    }


    @Test
    @DisplayName("설정 prefix 하나를 두 타입이 선언하지 않는다")
    void configurationPrefixesAreUnique() {
        ArchitectureRules.CONFIGURATION_PREFIXES_ARE_UNIQUE.check(mainClasses);
    }


    @Test
    @DisplayName("하위 기능 하나의 서비스와 도우미 수가 상한을 넘지 않는다")
    void applicationPackageSize() {
        ArchitectureRules.APPLICATION_PACKAGE_SIZE.check(mainClasses);
    }


    @Test
    @DisplayName("저장소와 그 구현이 infra.repository 밖에 새로 생기지 않는다")
    void repositoriesInInfraRepository() {
        FreezingArchRule.freeze(ArchitectureRules.REPOSITORIES_IN_INFRA_REPOSITORY).check(mainClasses);
    }


    @Test
    @DisplayName("쿼리 결과를 받는 infra 의 타입이 infra.projection 밖에 새로 생기지 않는다")
    void projectionsInInfraProjection() {
        FreezingArchRule.freeze(ArchitectureRules.PROJECTIONS_IN_INFRA_PROJECTION).check(mainClasses);
    }


    @Test
    @DisplayName("infra 의 패키지가 상한을 새로 넘거나 넘은 곳에 클래스가 늘지 않는다")
    void infraPackageSize() {
        FreezingArchRule.freeze(ArchitectureRules.INFRA_PACKAGE_SIZE).check(mainClasses);
    }


    @Test
    @DisplayName("하위 기능이 위 하위 기능을 새로 쓰지 않는다")
    void subFeaturesFollowOrder() {
        FreezingArchRule.freeze(ArchitectureRules.SUB_FEATURES_FOLLOW_ORDER).check(mainClasses);
    }


    @Test
    @DisplayName("나눈 기능의 루트에 역할 패키지가 새로 생기지 않는다")
    void splitFeaturesHaveNoRootRoles() {
        ArchitectureRules.SPLIT_FEATURES_HAVE_NO_ROOT_ROLES.check(mainClasses);
    }


    @Test
    @DisplayName("운영 클래스의 단순 이름이 겹치지 않는다")
    void simpleClassNamesAreUnique() {
        ArchitectureRules.SIMPLE_CLASS_NAMES_ARE_UNIQUE.check(mainClasses);
    }


    @Test
    @DisplayName("admin 이 허용된 패키지만 갖는다")
    void adminPackageShape() {
        ArchitectureRules.ADMIN_PACKAGE_SHAPE.check(mainClasses);
    }


    @Test
    @DisplayName("admin 은 기능의 application 과 application.dto 만 쓴다")
    void adminUsesOnlyFeatureApplication() {
        ArchitectureRules.ADMIN_USES_ONLY_FEATURE_APPLICATION.check(mainClasses);
    }


    @Test
    @DisplayName("admin 의 엔드포인트가 requireAdmin 을 부른다")
    void adminEndpointsRequireAdmin() {
        ArchitectureRules.ADMIN_ENDPOINTS_REQUIRE_ADMIN.check(mainClasses);
    }


    @Test
    @DisplayName("관리자 경로를 admin 의 presentation 밖에서 선언하지 않는다")
    void adminPathsOnlyInAdmin() {
        ArchitectureRules.ADMIN_PATHS_ONLY_IN_ADMIN.check(mainClasses);
    }


    @Test
    @DisplayName("requireAdmin 을 admin 밖에서 새로 부르지 않는다")
    void requireAdminOnlyInAdmin() {
        ArchitectureRules.REQUIRE_ADMIN_ONLY_IN_ADMIN.check(mainClasses);
    }


    @Test
    @DisplayName("domain 이 웹 계층을 쓰지 않는다")
    void domainDoesNotDependOnWeb() {
        FreezingArchRule.freeze(ArchitectureRules.DOMAIN_DOES_NOT_DEPEND_ON_WEB).check(mainClasses);
    }


    @Test
    @DisplayName("hermes 밖이 Hermes 의 실행 port 와 실행 타입을 쓰지 않는다")
    void onlyHermesUsesHermesRunTypes() {
        FreezingArchRule.freeze(ArchitectureRules.ONLY_HERMES_USES_HERMES_RUN_TYPES).check(mainClasses);
    }


    @Test
    @DisplayName("acp 밖이 ACP 구현을 쓰지 않는다")
    void onlyAcpUsesAcp() {
        FreezingArchRule.freeze(ArchitectureRules.ONLY_ACP_USES_ACP).check(mainClasses);
    }


    @Test
    @DisplayName("browser.docker 밖이 브라우저를 Docker 로 띄우는 구현을 쓰지 않는다")
    void onlyBrowserDockerUsesBrowserDocker() {
        ArchitectureRules.ONLY_BROWSER_DOCKER_USES_BROWSER_DOCKER.check(mainClasses);
    }


    @Test
    @DisplayName("browser.service 와 띄우는 구현 밖이 브라우저 서비스의 주소와 열쇠를 쓰지 않는다")
    void onlyBrowserHostsUseServiceRoutes() {
        ArchitectureRules.ONLY_BROWSER_HOSTS_USE_SERVICE_ROUTES.check(mainClasses);
    }


    @Test
    @DisplayName("브라우저 규칙은 Docker 구현이나 서비스의 길을 직접 쓴 클래스만 거절하고, 띄우는 구현과 서비스는 허용한다")
    void rejectsBrowserHostInternalsFixture() throws IOException {
        JavaClasses fixture = compileFixture(
            temporary,
            Map.of(
                "com.bifos.assistant.browser.service.application.port.BrowserServiceRoutes", """
                        package com.bifos.assistant.browser.service.application.port;
                        import com.bifos.assistant.browser.service.application.dto.ServiceRoute;
                        public interface BrowserServiceRoutes { ServiceRoute route(); }
                        """,
                "com.bifos.assistant.browser.service.application.dto.ServiceRoute", """
                        package com.bifos.assistant.browser.service.application.dto;
                        public class ServiceRoute {}
                        """,
                "com.bifos.assistant.browser.service.application.BrowserServiceClient", """
                        package com.bifos.assistant.browser.service.application;
                        import com.bifos.assistant.browser.service.application.port.BrowserServiceRoutes;
                        public class BrowserServiceClient { BrowserServiceRoutes routes; }
                        """,
                "com.bifos.assistant.browser.docker.infra.DockerHost", """
                        package com.bifos.assistant.browser.docker.infra;
                        import com.bifos.assistant.browser.service.application.port.BrowserServiceRoutes;
                        public class DockerHost { BrowserServiceRoutes routes; }
                        """,
                "com.bifos.assistant.browser.application.HostCaller", """
                        package com.bifos.assistant.browser.application;
                        import com.bifos.assistant.browser.docker.infra.DockerHost;
                        public class HostCaller { DockerHost host; }
                        """,
                "com.bifos.assistant.browser.application.RouteCaller", """
                        package com.bifos.assistant.browser.application;
                        import com.bifos.assistant.browser.service.application.port.BrowserServiceRoutes;
                        public class RouteCaller { Object key(BrowserServiceRoutes routes) { return routes.route(); } }
                        """,
                "com.bifos.assistant.fixture.application.ClientCaller", """
                        package com.bifos.assistant.fixture.application;
                        import com.bifos.assistant.browser.service.application.BrowserServiceClient;
                        public class ClientCaller { BrowserServiceClient client; }
                        """));
        assertThat(fixture).hasSize(7);

        assertThat(ArchitectureRules.ONLY_BROWSER_DOCKER_USES_BROWSER_DOCKER.evaluate(fixture).getFailureReport().toString())
            .contains("HostCaller").doesNotContain("RouteCaller", "ClientCaller");
        assertThat(ArchitectureRules.ONLY_BROWSER_HOSTS_USE_SERVICE_ROUTES.evaluate(fixture).getFailureReport().toString())
            .contains("RouteCaller", "ServiceRoute", "ClientCaller").doesNotContain("HostCaller");
    }


    @Test
    @DisplayName("mcp 바로 아래의 application, domain, infra, presentation 에 새 타입이 생기지 않는다")
    void mcpRootLayersTakeNoNewTypes() {
        FreezingArchRule.freeze(ArchitectureRules.MCP_ROOT_LAYERS_TAKE_NO_NEW_TYPES).check(mainClasses);
    }


    @Test
    @DisplayName("도구 bean 의 메서드가 Map 을 받거나 돌려주지 않는다")
    void mcpToolBeansPassNoMaps() {
        ArchitectureRules.MCP_TOOL_BEANS_PASS_NO_MAPS.check(mainClasses);
    }


    @Test
    @DisplayName("mcp 가 Hermes 를 부르는 타입을 쓰지 않는다")
    void mcpDoesNotCallHermes() {
        FreezingArchRule.freeze(ArchitectureRules.MCP_DOES_NOT_CALL_HERMES).check(mainClasses);
    }


    @Test
    @DisplayName("orchestration 이 ChatService 를 쓰지 않는다")
    void orchestrationDoesNotCallChatService() {
        FreezingArchRule.freeze(ArchitectureRules.ORCHESTRATION_DOES_NOT_CALL_CHAT_SERVICE)
            .check(mainClasses);
    }


    @Test
    @DisplayName("Jackson 2 의 core 와 databind 를 쓰지 않는다")
    void noJackson2Databind() {
        FreezingArchRule.freeze(ArchitectureRules.NO_JACKSON_2_DATABIND).check(mainClasses);
    }


    @Test
    @DisplayName("컨트롤러 안에 record 를 두지 않는다")
    void controllersHaveNoNestedRecords() {
        FreezingArchRule.freeze(ArchitectureRules.CONTROLLERS_HAVE_NO_NESTED_RECORDS)
            .check(mainClasses);
    }


    @Test
    @DisplayName("Transactional 이 application 밖에 새로 붙지 않는다")
    void transactionalOnlyInApplication() {
        FreezingArchRule.freeze(ArchitectureRules.TRANSACTIONAL_ONLY_IN_APPLICATION)
            .check(mainClasses);
    }


    @Test
    @DisplayName("Instant.now() 를 새로 직접 부르지 않는다")
    void noDirectInstantNow() {
        FreezingArchRule.freeze(ArchitectureRules.NO_DIRECT_INSTANT_NOW).check(mainClasses);
    }


    @Test
    @DisplayName("MessageDigest.getInstance 를 Sha256 밖에서 새로 부르지 않는다")
    void messageDigestOnlyInSha256() {
        FreezingArchRule.freeze(ArchitectureRules.MESSAGE_DIGEST_ONLY_IN_SHA256).check(mainClasses);
    }


    @Test
    @DisplayName("가상 스레드를 BackgroundTasks 와 SSE 연결 밖에서 새로 직접 띄우지 않는다")
    void virtualThreadsOnlyThroughBackgroundTasks() {
        FreezingArchRule.freeze(ArchitectureRules.VIRTUAL_THREADS_ONLY_THROUGH_BACKGROUND_TASKS)
            .check(mainClasses);
    }


    @Test
    @DisplayName("가상 스레드 실행기는 직접 만들지 않는다")
    void rejectsUnmanagedVirtualThreadExecutors() {
        ArchitectureRules.NO_UNMANAGED_VIRTUAL_THREAD_EXECUTORS.check(mainClasses);
    }


    @Test
    @DisplayName("ConfigurationProperties 클래스에 Validated 가 붙는다")
    void configurationPropertiesAreValidated() {
        FreezingArchRule.freeze(ArchitectureRules.CONFIGURATION_PROPERTIES_ARE_VALIDATED)
            .check(mainClasses);
    }


    @Test
    @DisplayName("서비스와 infra 안에 공개된 중첩 타입이 새로 생기지 않는다")
    void servicesDoNotExposeNestedTypes() {
        FreezingArchRule.freeze(ArchitectureRules.SERVICES_DO_NOT_EXPOSE_NESTED_TYPES)
            .check(mainClasses);
    }


    @Test
    @DisplayName("엔티티의 Enumerated 필드 타입이 domain.type 에 있다")
    void enumeratedFieldsUseDomainType() {
        FreezingArchRule.freeze(ArchitectureRules.ENUMERATED_FIELDS_USE_DOMAIN_TYPE)
            .check(mainClasses);
    }


    @Test
    @DisplayName("실행 중에 쓰는 설정 record 를 LivePropertiesConfig 밖에서 새로 주입받지 않는다")
    void liveSettingsOnlyThroughLiveProperties() {
        FreezingArchRule.freeze(ArchitectureRules.LIVE_SETTINGS_ONLY_THROUGH_LIVE_PROPERTIES)
            .check(mainClasses);
    }


    @Test
    @DisplayName("hermes 의 runTimeout 과 pollInterval 을 LiveProperties 밖에서 새로 읽지 않는다")
    void hermesTimeoutsOnlyThroughLiveProperties() {
        FreezingArchRule.freeze(ArchitectureRules.HERMES_TIMEOUTS_ONLY_THROUGH_LIVE_PROPERTIES)
            .check(mainClasses);
    }


    @Test
    @DisplayName("testsupport 밖의 검사 클래스가 Spring 컨텍스트를 나누는 선언을 두지 않는다")
    void testsDoNotSplitContext() {
        FreezingArchRule.freeze(ArchitectureRules.TESTS_DO_NOT_SPLIT_CONTEXT).check(testClasses);
    }


    @Test
    @DisplayName("테스트 메서드에 DisplayName 이 붙는다")
    void testMethodsHaveDisplayName() {
        FreezingArchRule.freeze(ArchitectureRules.TEST_METHODS_HAVE_DISPLAY_NAME)
            .check(testClasses);
    }


    @Test
    @DisplayName("서버 HTTP 클라이언트가 연결과 응답 timeout 을 정한다")
    void httpClientsSetTimeouts() {
        ArchitectureRules.HTTP_CLIENTS_SET_TIMEOUTS.check(mainClasses);
    }


    @Test
    @DisplayName("timeout 을 하나라도 빠뜨린 HTTP 클라이언트를 거절하고 모두 정한 것은 허용한다")
    void rejectsHttpClientsWithoutTimeouts() throws IOException {
        String source = """
                package com.bifos.assistant.fixture.infra;
                import java.net.URI;
                import java.net.http.HttpClient;
                import java.net.http.HttpRequest;
                import java.time.Duration;
                import org.springframework.http.client.SimpleClientHttpRequestFactory;
                import org.springframework.web.client.RestClient;
                class %s { Object make() { %s } }
                """;
        Map<String, String> bodies = Map.of(
            "PlainCreate", "return RestClient.create();",
            "PlainJdk", "return HttpClient.newHttpClient();",
            "NoFactory", "return RestClient.builder().build();",
            "NoRead", "var f = new SimpleClientHttpRequestFactory(); f.setConnectTimeout(1); return RestClient.builder().requestFactory(f).build();",
            "NoConnect", "var f = new SimpleClientHttpRequestFactory(); f.setReadTimeout(1); return RestClient.builder().requestFactory(f).build();",
            "NoJdkConnect", "return HttpClient.newBuilder().build();",
            "NoRequest", "return HttpRequest.newBuilder(URI.create(\"http://localhost\")).build();",
            "GoodRest", "var f = new SimpleClientHttpRequestFactory(); f.setConnectTimeout(1); f.setReadTimeout(1); return RestClient.builder().requestFactory(f).build();",
            "GoodJdk", "HttpRequest.newBuilder().timeout(Duration.ofSeconds(1)); return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();");
        Map<String, String> sources = bodies.entrySet().stream().collect(Collectors.toMap(
            entry -> "com.bifos.assistant.fixture.infra." + entry.getKey(), entry -> source.formatted(entry.getKey(), entry.getValue())));

        JavaClasses fixture = compileFixture(temporary, sources);

        for (String name : bodies.keySet()) {
            var only = fixture.that(HasName.Predicates.name("com.bifos.assistant.fixture.infra." + name));
            assertThat(ArchitectureRules.HTTP_CLIENTS_SET_TIMEOUTS.evaluate(only).hasViolation())
                .as(name).isEqualTo(!name.startsWith("Good"));
        }
    }


    @Test
    @DisplayName("worklog 밖의 클래스는 작업 기록 저장소와 엔티티 생성을 쓰지 못한다")
    void repositoryStaysInsideWorkLog() {
        noClasses().that().resideOutsideOfPackage("com.bifos.assistant.worklog..")
            .should().dependOnClassesThat().areAssignableTo(WorkLogRepository.class)
            .check(mainClasses);
        noClasses().that().resideOutsideOfPackage("com.bifos.assistant.worklog..")
            .should().callMethod(WorkLog.class, "started", Long.class, Long.class, String.class, UUID.class, Long.class,
                WorkLogKind.class, String.class, String.class, String.class,
                Instant.class, String.class, Long.class)
            .check(mainClasses);
    }


    @Test
    @DisplayName("한도 구분을 직접 정하는 자리는 시작 종류를 받는 ModelExecutionStart 와 늘 도는 실행의 일부인 판단 실행뿐이다")
    void onlyStartKindAwarePlacesDecideQuotaScope() {
        noClasses()
            .that().doNotHaveFullyQualifiedName(ModelExecutionStart.class.getName())
            .and().doNotHaveFullyQualifiedName("com.bifos.assistant.chat.nextturn.application.MidTurnJudgeRuns")
            .and().doNotHaveFullyQualifiedName("com.bifos.assistant.connector.handoff.application.HandoffLoginJudgeRuns")
            .and().doNotHaveFullyQualifiedName("com.bifos.assistant.task.directedwrite.application.service.DirectedWriteJudge")
            .should().accessTargetWhere(targetOwner(type(ResolvedModelTier.class)).and(target(name("quotaScope"))))
            .because("새 실행은 ModelExecutionStart 에 시작 종류를 주어 하루 한도를 볼지 정한다. 메서드 참조도 막는다")
            .check(mainClasses);
        // AgentRunner 는 부모 실행의 구분을 견주기만 한다
        noClasses()
            .that().doNotHaveFullyQualifiedName(QuotaScope.class.getName())
            .and().doNotHaveFullyQualifiedName(ResolvedModelTier.class.getName())
            .and().doNotHaveFullyQualifiedName(AgentRunner.class.getName())
            .should().accessField(QuotaScope.class, "SHARED")
            .orShould().accessField(QuotaScope.class, "PERSONAL")
            .because("공용과 자기 구독의 구분은 ResolvedModelTier 만 정한다")
            .check(mainClasses);
    }


    @Test
    @DisplayName("운영 crypto 엔티티의 위치와 영속 ID 역할을 기준 파일 없이 검사한다")
    void checksUserDataKeyPlacement() {
        assertThat(mainClasses.stream()
            .filter(item -> item.getSimpleName().equals("UserDataKey"))).hasSize(1);
        ArchitectureRules.ENTITIES_IN_OWNED_ENTITY_PACKAGE.check(mainClasses);
        ArchitectureRules.EMBEDDED_IDS_WITH_ENTITIES.check(mainClasses);
    }


    @Test
    @DisplayName("운영 네 저장 타입과 실제 ID 연결을 기준 파일 없이 검사한다")
    void checksMemoryPlacement() {
        ArchitectureRules.ENTITIES_IN_OWNED_ENTITY_PACKAGE.check(mainClasses);
        ArchitectureRules.EMBEDDED_IDS_WITH_ENTITIES.check(mainClasses);
    }


    /**
     * 켜진 브라우저를 쓰려는 자리가 버전 맞추기 진입점을 지나는지 본다. 새 호출 자리가 브라우저를 직접 켜 두면 열쇠를 받지 못한 브라우저를 그대로
     * 쓰게 된다(docs/features/browser/browser-service/design.md 의 「버전 맞추기」).
     */
    @Nested
    class BrowserEntryPointPlacementTest {

        @Test
        @DisplayName("브라우저를 켜 두는 ensureRunning 은 UserBrowserService 자신과 진입점 UserBrowserRevival 만 부른다")
        void onlyEntryPointKeepsBrowserRunning() {
            noClasses()
                .that().doNotHaveFullyQualifiedName(UserBrowserService.class.getName())
                .and().doNotHaveFullyQualifiedName(UserBrowserRevival.class.getName())
                .should().callMethod(UserBrowserService.class, "ensureRunning", Long.class)
                .because("켜진 브라우저를 쓰려는 자리는 UserBrowserRevival.ensureUsable 이나 ensureReachable 을 지나야 버전을 맞춘다")
                .check(mainClasses);
        }
    }

    /**
     * 평가 실행기만 부를 준비 메서드를 다른 곳에서 부르지 않는지 본다(docs/features/admin/eval-screen-actions/design.md 의 「실행하지 못한 승인 준비(DECISION2)」).
     * 화면 단추가 없는 길이라 컨트롤러나 다른 서비스가 부르면 사람이 누르지 않은 승인 닫기가 생긴다.
     */
    @Nested
    class EvaluationOnlyCallsTest {

        @Test
        @DisplayName("기다리는 승인을 실행하지 못함으로 닫는 준비 메서드는 평가의 화면 동작 패키지만 부른다")
        void onlyScreenActionsCloseUnexecutedApprovals() {
            noClasses().that()
                .resideOutsideOfPackages("com.bifos.assistant.quality.screenaction..", "com.bifos.assistant.connector.approval.application..")
                .should()
                .callMethod(ConnectorActionService.class, "closeUnexecutedForEvaluation", CurrentUser.class, UUID.class)
                .because("평가 실행기만 준비 동작으로 승인 줄을 닫는다")
                .check(mainClasses);
        }


        @Test
        @DisplayName("되돌리기 기록 없이 개인 요령을 만드는 준비 메서드는 평가의 화면 동작 패키지만 부른다")
        void onlyScreenActionsPrepareTaskKnowledge() {
            noClasses().that()
                .resideOutsideOfPackages("com.bifos.assistant.quality.screenaction..", "com.bifos.assistant.memory.taskknowledge.application..")
                .should()
                .callMethod(TaskKnowledge.class, "prepareForEvaluation", CurrentUser.class, String.class, String.class, String.class)
                .because("평가 문항 준비만 사용자의 되돌리기 목록에 남지 않는 개인 요령을 만든다")
                .check(mainClasses);
        }


        @Test
        @DisplayName("되돌리기 기록 없이 기억을 만들고 지우는 준비 서비스는 평가의 화면 동작 패키지만 쓴다")
        void onlyScreenActionsPrepareMemories() {
            noClasses().that()
                .resideOutsideOfPackages("com.bifos.assistant.quality.screenaction..", "com.bifos.assistant.memory.evaluation..")
                .should()
                .dependOnClassesThat().belongToAnyOf(EvaluationMemories.class)
                .because("평가 문항 준비만 사용자의 되돌리기 목록에 남지 않는 기억을 만들고 지운다")
                .check(mainClasses);
        }
    }

    /** 원고 저장의 chat port 와 connector 구현이 층 순서를 거스르지 않는지 기준 파일 없이 본다. */
    @Nested
    class ContentDraftSnapshotArchitectureTest {
        private static final Map<String, String> OWNED = Map.of(
            "ContentDraftSaveRequests", "com.bifos.assistant.chat.contentdraft.application.port",
            "ContentDraftJobQueries", "com.bifos.assistant.chat.contentdraft.application.port",
            "ContentDraftSaveRequestView", "com.bifos.assistant.chat.contentdraft.application.dto",
            "ContentDraftJobView", "com.bifos.assistant.chat.contentdraft.application.dto",
            "ContentDraftJobPage", "com.bifos.assistant.chat.contentdraft.application.dto",
            "ContentDraftJobs", "com.bifos.assistant.connector.contentdraft.application.service",
            "ContentDraftSaveStart", "com.bifos.assistant.connector.contentdraft.application.service",
            "ContentDraftSaveTicket", "com.bifos.assistant.connector.contentdraft.application.support",
            "ContentDraftJobAuthorizer", "com.bifos.assistant.connector.contentdraft.application.service",
            "PreparedContentDraftApproval", "com.bifos.assistant.connector.contentdraft.application.dto");


        @Test
        @DisplayName("새 원고 저장 타입은 각각 하나이고 정해진 패키지에 있다")
        void placesEachNewTypeOnce() {
            OWNED.forEach((name, owner) -> assertThat(mainClasses.stream()
                .filter(type -> type.getSimpleName().equals(name)).map(JavaClass::getPackageName).toList())
                    .as("운영 타입 %s", name).containsExactly(owner));
        }


        @Test
        @DisplayName("connector 구현이 두 chat port 를 정확한 반환 타입으로 구현한다")
        void implementsPortsWithExactReturnTypes() throws Exception {
            assertThat(ContentDraftSaveRequests.class).isAssignableFrom(ContentDraftSaveStart.class);
            assertThat(ContentDraftJobQueries.class).isAssignableFrom(ContentDraftJobs.class);
            assertThat(Arrays.stream(ContentDraftSaveRequests.class.getMethods()).<Class<?>>map(method -> method.getReturnType()).toList())
                .containsExactly(ContentDraftSaveRequestView.class);
            assertThat(ContentDraftJobQueries.class.getMethod("refresh", CurrentUser.class, Long.class,
                UUID.class, UUID.class).getReturnType()).isEqualTo(ContentDraftJobView.class);
            assertThat(ContentDraftJobQueries.class.getMethod("list", CurrentUser.class, Long.class,
                UUID.class, int.class).getReturnType()).isEqualTo(ContentDraftJobPage.class);
        }


        @Test
        @DisplayName("chat 의 원고 타입은 connector 와 mcp 를 쓰지 않고 새 타입의 간선은 층 순서를 그대로 통과한다")
        void keepsLayerOrderWithoutBaseline() {
            noClasses().that().resideInAPackage("com.bifos.assistant.chat..").and().haveSimpleNameStartingWith("ContentDraft")
                .should().dependOnClassesThat().resideInAnyPackage("com.bifos.assistant.connector..", "com.bifos.assistant.mcp..")
                .check(mainClasses);
            var newTypes = classes().that().haveSimpleNameStartingWith("ContentDraft").or().haveSimpleName("PreparedContentDraftApproval")
                .or().haveSimpleName("ConnectorActionApproval");
            newTypes.should(new TopLevelPackageOrder()).check(mainClasses);
        }
    }
}
