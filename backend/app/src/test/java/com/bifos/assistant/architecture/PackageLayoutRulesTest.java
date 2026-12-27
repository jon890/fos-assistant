package com.bifos.assistant.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchRule;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 패키지 배치 규칙마다 통과하는 소스와 위반하는 소스를 컴파일해 같은 규칙으로 돌린다. 메시지에는 어디에 두라는 안내가 있다. */
@Tag("architecture")
class PackageLayoutRulesTest {

    private static final String ROOT = "com.bifos.assistant.fixture";
    private static final Map<String, List<String>> ORDER = Map.of("shop", List.of("catalog", "order"));

    @TempDir
    Path temporary;

    private int compiled;


    /** 이름은 루트 아래의 상대 이름이다. {@code body} 는 package 줄 뒤의 본문이다. */
    private JavaClasses compile(String... namesAndBodies) throws IOException {
        Map<String, String> sources = new LinkedHashMap<>();
        for (int i = 0; i < namesAndBodies.length; i += 2) {
            String fqn = ROOT + "." + namesAndBodies[i];
            String packageName = fqn.substring(0, fqn.lastIndexOf('.'));
            sources.put(fqn, "package " + packageName + ";\n" + namesAndBodies[i + 1].replace("$ROOT", ROOT));
        }
        return ArchitectureRulesTest.compileFixture(temporary.resolve("fixture" + compiled++), sources);
    }


    private static String failure(ArchRule rule, JavaClasses fixture) {
        var result = rule.evaluate(fixture);
        assertThat(result.hasViolation()).as("위반이 있어야 한다").isTrue();
        return result.getFailureReport().toString();
    }


    @Test
    @DisplayName("도구의 안쪽 메서드라도 Map 을 받거나 돌려주면 거절하고, 도구가 아닌 클래스는 보지 않는다")
    void mcpToolBeansRejectMaps() throws IOException {
        String bean = "@com.bifos.assistant.mcp.registry.domain.McpToolBean public class ";
        JavaClasses fixture = compile(
            "a.application.Returns", bean + "Returns { private java.util.Map<String, Object> body() { return null; } }",
            "a.application.Takes", bean + "Takes { void take(java.util.HashMap<String, Object> body) {} }",
            "a.application.Typed", bean + "Typed { String body(int size) { return null; } }",
            "a.application.port.Tool", "public interface Tool {}",
            "a.application.Implements", "public class Implements implements " + ROOT + ".a.application.port.Tool { java.util.Map<String, Object> body() { return null; } }",
            "a.application.Other", "public class Other { java.util.Map<String, Object> body() { return null; } }");

        String report = failure(PackageLayoutRules.mcpToolBeansPassNoMaps("com.bifos.assistant.mcp.registry.domain.McpToolBean", ROOT + ".a.application.port.Tool"), fixture);

        assertThat(report).contains("Returns.body", "Takes.take", "Implements.body", "결과 record 와 상태 enum").doesNotContain("Typed.body", "Other.body");
    }


    @Test
    @DisplayName("mcp 바로 아래의 층 패키지에 둔 타입은 거절하고 mcp.tool, mcp.registry, mcp.server 아래의 타입은 통과한다")
    void mcpRootLayersRejectNewTypes() throws IOException {
        JavaClasses fixture = compile(
            "mcp.application.OldTool", "public class OldTool { record Inner() {} }",
            "mcp.application.dto.OldValue", "public record OldValue() {}",
            "mcp.tool.a.application.NewTool", "public class NewTool {}",
            "mcp.registry.domain.NewRegistry", "public class NewRegistry {}",
            "mcp.server.presentation.NewServer", "public class NewServer {}");

        String report = failure(PackageLayoutRules.mcpRootLayersTakeNoNewTypes(ROOT), fixture);

        assertThat(report).contains("mcp.application.OldTool 는", "mcp.application.dto.OldValue 는", "mcp.tool.<주제>")
            .doesNotContain("Inner", "NewTool", "NewRegistry", "NewServer");
    }


    @Test
    @DisplayName("application 직하의 빈은 허용하고 package-private 도우미와 설정 값도 건드리지 않는다")
    void acceptsBeansAtApplicationRoot() throws IOException {
        JavaClasses fixture = compile(
            "a.application.Svc", "@org.springframework.stereotype.Service public class Svc {}",
            "a.application.Helper", "class Helper {}",
            "a.application.Props", "@org.springframework.boot.context.properties.ConfigurationProperties(\"x\") public record Props(int n) {}");
        PackageLayoutRules.applicationRootHoldsOnlyBeans(ROOT).check(fixture);
    }


    @Test
    @DisplayName("application 직하의 인터페이스와 값과 public 비빈은 옮길 곳을 알려 준다")
    void rejectsNonBeansAtApplicationRoot() throws IOException {
        JavaClasses fixture = compile(
            "a.application.Port", "public interface Port {}",
            "a.application.Value", "public record Value(int n) {}",
            "a.application.Kind", "public enum Kind { A }",
            "a.application.Util", "public class Util {}",
            "chat.application.ChatPort", "public interface ChatPort {}");
        String report = failure(PackageLayoutRules.applicationRootHoldsOnlyBeans(ROOT), fixture);
        assertThat(report).contains(
            "fixture.a.application.Port 는 인터페이스다", "a.application.port 로 옮긴다",
            "fixture.a.application.Value 는 값이다", "a.application.dto 로 옮긴다",
            "fixture.a.application.Kind 는 값이다",
            "fixture.a.application.Util 는 public 클래스인데 Spring 빈이 아니다", "domain 으로 옮긴다",
            "chat.<하위 기능>.application.port 로 옮긴다");
    }


    @Test
    @DisplayName("service 는 직하처럼 빈만 두고, support 는 public 도우미 클래스까지 두며 인터페이스와 값은 거절한다")
    void checksServiceAndSupportTypes() throws IOException {
        String service = "@org.springframework.stereotype.Service public class ";
        PackageLayoutRules.applicationRootHoldsOnlyBeans(ROOT).check(compile(
            "a.application.service.Svc", service + "Svc {}",
            "a.application.support.Helper", "public class Helper {}"));
        String report = failure(PackageLayoutRules.applicationRootHoldsOnlyBeans(ROOT), compile(
            "a.application.service.Util", "public class Util {}",
            "a.application.service.Value", "public record Value(int n) {}",
            "a.application.support.Port", "public interface Port {}",
            "a.application.support.Kind", "public enum Kind { A }"));
        assertThat(report).contains(
            "service.Util 는 public 클래스인데 Spring 빈이 아니다",
            "service.Value 는 값이다. application.service 에는 빈만 둔다",
            "support.Port 는 인터페이스다. application.support 에는 도우미만 둔다",
            "support.Kind 는 값이다");
    }


    @Test
    @DisplayName("직하의 새 타입은 옮길 곳을 알리고, 기준에 있는 타입과 package-private 도우미, admin 은 통과한다")
    void rejectsNewTypesAtApplicationRoot() throws IOException {
        String bean = "@org.springframework.stereotype.Component public class ";
        ArchRule rule = PackageLayoutRules.applicationRootTakesNoNewTypes(ROOT, Set.of("Old", "Deleted"));
        rule.check(compile(
            "a.application.Old", bean + "Old {}",
            "a.application.Helper", "class Helper {}",
            "a.application.service.New", bean + "New {}",
            "admin.a.application.AdminService", bean + "AdminService {}"));
        String report = failure(rule, compile(
            "a.application.Fresh", bean + "Fresh {}",
            "a.application.Hidden", "@org.springframework.stereotype.Component class Hidden {}",
            "a.application.service.Old", bean + "Old {}"));
        assertThat(report).contains(
            "a.application.Fresh 는 application 직하의 새 타입이다", "a.application.service 로", "a.application.support 로 옮긴다",
            "a.application.Hidden 는 application 직하의 새 타입이다",
            "service.Old 는 application 직하를 떠났다", "Old 줄을 지운다");
    }


    @Test
    @DisplayName("기준 파일은 빈 줄과 설명 줄을 빼고 이름만 읽는다")
    void readsApplicationRootTypes() {
        assertThat(ApplicationRootTypes.parse(List.of("# 설명", "One", "", " Two "))).containsExactlyInAnyOrder("One", "Two");
    }


    @Test
    @DisplayName("support 는 같은 하위 기능의 service 와 직하만 쓰고, 컨트롤러와 다른 하위 기능, 위아래 하위 기능은 쓰지 못한다")
    void checksSupportBoundary() throws IOException {
        ArchRule rule = PackageLayoutRules.supportStaysInItsSubFeature(ROOT);
        String helper = "public class Helper { public static class Inner {} }";
        rule.check(compile(
            "a.x.application.support.Helper", helper,
            "a.x.application.support.Other", "public class Other { Helper h; }",
            "a.x.application.service.Svc", "public class Svc { $ROOT.a.x.application.support.Helper h; }",
            "a.x.application.Old", "public class Old { $ROOT.a.x.application.support.Helper h; }"));
        String report = failure(rule, compile(
            "a.x.application.support.Helper", helper,
            "a.x.presentation.Web", "public class Web { $ROOT.a.x.application.support.Helper h; }",
            "a.y.application.service.Neighbor", "public class Neighbor { $ROOT.a.x.application.support.Helper.Inner[] h; }",
            "a.application.service.Parent", "public class Parent { $ROOT.a.x.application.support.Helper h; }",
            "a.x.deep.application.service.Child", "public class Child { $ROOT.a.x.application.support.Helper h; }"));
        assertThat(report).contains(
            "a.x.presentation.Web 가 " + ROOT + ".a.x.application.support.Helper 를 쓴다", "a.y.application.service.Neighbor 가",
            "a.application.service.Parent 가", "a.x.deep.application.service.Child 가", "a.x.application.service 의 서비스로 연다");
    }


    @Test
    @DisplayName("application 아래 service, support, dto, port 만 허용하고 다른 하위 패키지는 패키지마다 한 줄로 알린다")
    void checksApplicationSubpackages() throws IOException {
        PackageLayoutRules.applicationSubpackagesAreKnown(ROOT).check(compile(
            "a.application.service.S", "public class S {}",
            "a.application.support.H", "public class H {}",
            "a.application.dto.V", "public record V() {}",
            "a.application.port.P", "public interface P {}"));
        JavaClasses fixture = compile(
            "a.application.model.A", "public record A() {}",
            "a.application.model.B", "public record B() {}",
            "a.application.service.deep.D", "public class D {}",
            "a.application.toolset.C", "public class C {}");
        String report = failure(PackageLayoutRules.applicationSubpackagesAreKnown(ROOT), fixture);
        assertThat(report).contains(
            ROOT + ".a.application.model 는 application 의 하위 패키지로 허용되지 않는다",
            ROOT + ".a.application.service.deep 는 application 의 하위 패키지로 허용되지 않는다",
            ROOT + ".a.application.toolset 는 application 의 하위 패키지로 허용되지 않는다",
            "model 은 dto 로");
        assertThat(report.split(ROOT + "\\.a\\.application\\.model 는", -1)).hasSize(2);
    }


    @Test
    @DisplayName("port 에는 인터페이스와 그 예외만 허용한다")
    void checksPortPackage() throws IOException {
        PackageLayoutRules.portPackageHoldsOnlyInterfaces(ROOT).check(compile(
            "a.application.port.P", "public interface P {}",
            "a.application.port.PFailure", "public class PFailure extends RuntimeException {}"));
        String report = failure(PackageLayoutRules.portPackageHoldsOnlyInterfaces(ROOT), compile(
            "a.application.port.Impl", "public class Impl {}"));
        assertThat(report).contains("fixture.a.application.port.Impl 는 port 패키지에 있지만 인터페이스가 아니다", "application.dto 로");
    }


    @Test
    @DisplayName("dto 에는 빈과 엔티티와 일반 인터페이스를 두지 않고 sealed 인터페이스는 허용한다")
    void checksDtoPackage() throws IOException {
        PackageLayoutRules.dtoPackageHoldsOnlyValues(ROOT).check(compile(
            "a.application.dto.V", "public record V() implements S {}",
            "a.application.dto.S", "public sealed interface S permits V {}",
            "a.application.dto.K", "public enum K { A }"));
        String report = failure(PackageLayoutRules.dtoPackageHoldsOnlyValues(ROOT), compile(
            "a.application.dto.Svc", "@org.springframework.stereotype.Service public class Svc {}",
            "a.application.dto.Open", "public interface Open {}",
            "a.application.dto.Row", "@jakarta.persistence.Entity public class Row {}"));
        assertThat(report).contains(
            "fixture.a.application.dto.Svc 는 dto 패키지에 있지만 값이 아니다",
            "fixture.a.application.dto.Open 는 dto 패키지에 있지만 값이 아니다",
            "fixture.a.application.dto.Row 는 dto 패키지에 있지만 값이 아니다",
            "application.port 로 옮긴다");
    }


    @Test
    @DisplayName("ConfigurationProperties 는 config 패키지에서만 허용한다")
    void checksConfigurationProperties() throws IOException {
        PackageLayoutRules.configurationPropertiesInConfig(ROOT).check(compile(
            "a.config.Props", "@org.springframework.boot.context.properties.ConfigurationProperties(\"x\") public record Props(int n) {}"));
        String report = failure(PackageLayoutRules.configurationPropertiesInConfig(ROOT), compile(
            "a.application.Props", "@org.springframework.boot.context.properties.ConfigurationProperties(\"x\") public record Props(int n) {}",
            "chat.infra.Other", "@org.springframework.boot.context.properties.ConfigurationProperties(\"y\") public record Other(int n) {}"));
        assertThat(report).contains(
            "fixture.a.application.Props 는 @ConfigurationProperties 인데 config 패키지 밖에 있다", "a.config 로 옮긴다",
            "chat.<하위 기능>.config 로 옮긴다");
    }


    @Test
    @DisplayName("config 에는 설정과 그 안의 값과 Configuration 만 허용하고 빈과 엔티티와 일반 값은 중첩 타입까지 알린다")
    void checksConfigHoldsOnlyConfiguration() throws IOException {
        ArchRule rule = PackageLayoutRules.configHoldsOnlyConfiguration(ROOT);
        String properties = "@org.springframework.boot.context.properties.ConfigurationProperties(\"x\") public record Props(int n) { ";
        rule.check(compile(
            "a.config.Props", properties + "public record Value(int n) {} "
                + "@org.springframework.context.annotation.Configuration public static class Check {} }",
            "a.config.WebConfig", "@org.springframework.context.annotation.Configuration public class WebConfig {}",
            "shared.config.Helper", "public class Helper {}",
            "a.application.Svc", "@org.springframework.stereotype.Service public class Svc {}"));
        String report = failure(rule, compile(
            "a.config.Row", "@jakarta.persistence.Entity public class Row {}",
            "a.config.Svc", "@org.springframework.stereotype.Service public class Svc {}",
            "a.config.Repo", "@org.springframework.stereotype.Repository public class Repo {}",
            "a.config.Web", "@org.springframework.web.bind.annotation.RestController public class Web {}",
            "a.config.Value", "public record Value(int n) {}",
            "a.config.Hidden", "class Hidden {}",
            "a.config.sub.Deep", "public enum Deep { A }",
            "a.config.Props", properties + "@org.springframework.stereotype.Component public static class Inner {} }"));
        assertThat(report).contains(
            "fixture.a.config.Row 는 config 패키지에 있지만 설정이 아니다", "fixture.a.config.Svc 는", "fixture.a.config.Repo 는",
            "fixture.a.config.Web 는", "fixture.a.config.Value 는", "fixture.a.config.Hidden 는", "fixture.a.config.sub.Deep 는",
            "fixture.a.config.Props$Inner 는");
    }


    @Test
    @DisplayName("설정 prefix 를 두 타입이 선언하면 알리고 함께 쓰기로 정한 타입끼리만 허용한다")
    void checksUniqueConfigurationPrefixes() throws IOException {
        String annotation = "@org.springframework.boot.context.properties.ConfigurationProperties";
        String one = annotation + "(\"x.one\") public record One(int n) {}";
        String same = annotation + "(prefix = \"x.one\") public record Same(int n) {}";
        String third = annotation + "(\"x.one\") public record Third(int n) {}";
        String child = annotation + "(\"x.one.child\") public record Child(int n) {}";
        ArchRule strict = PackageLayoutRules.configurationPrefixesAreUnique(ROOT, Map.of());
        ArchRule shared = PackageLayoutRules.configurationPrefixesAreUnique(ROOT,
            Map.of("x.one", Set.of(ROOT + ".a.config.One", ROOT + ".b.config.Same")));

        strict.check(compile("a.config.One", one, "b.config.Child", child));
        shared.check(compile("a.config.One", one, "b.config.Same", same));

        assertThat(failure(strict, compile("a.config.One", one, "b.config.Same", same))).contains(
            "설정 prefix x.one 를 " + ROOT + ".a.config.One, " + ROOT + ".b.config.Same 가 함께 선언한다");
        assertThat(failure(shared, compile("a.config.One", one, "b.config.Same", same, "c.config.Third", third))).contains(
            ROOT + ".c.config.Third 가 함께 선언한다");
    }


    @Test
    @DisplayName("층 규칙은 infra 가 port 와 dto 를 쓰는 것을 허용하고 application 의 빈을 쓰는 것을 막는다")
    void checksLayerDirection() throws IOException {
        ArchRule rule = PackageLayoutRules.layerDirection(ROOT);
        rule.check(compile(
            "a.presentation.C", "public class C { $ROOT.a.application.S s; $ROOT.a.application.dto.V v; }",
            "a.application.S", "public class S { $ROOT.a.application.port.P p; $ROOT.a.infra.I i; $ROOT.a.config.Cfg c; }",
            "a.application.port.P", "public interface P { $ROOT.a.application.dto.V get(); }",
            "a.application.dto.V", "public record V() {}",
            "a.infra.I", "public class I implements $ROOT.a.application.port.P { public $ROOT.a.application.dto.V get() { return null; } $ROOT.a.domain.D d; }",
            "a.domain.D", "public class D {}",
            "a.config.Cfg", "public class Cfg { $ROOT.a.domain.D d; }"));
        String report = failure(rule, compile(
            "a.application.S", "public class S {}",
            "a.infra.I", "public class I { $ROOT.a.application.S s; }",
            "a.domain.D", "public class D { $ROOT.a.application.dto.V v; }",
            "a.application.dto.V", "public record V() {}"));
        assertThat(report).contains("fixture.a.infra.I", "fixture.a.application.S", "fixture.a.domain.D", "층은 presentation");
    }


    @Test
    @DisplayName("application 직하와 service, support 를 더한 클래스가 상한을 넘으면 그 하위 기능을 알린다")
    void checksApplicationPackageSize() throws IOException {
        String[] atLimit = new String[PackageLayoutRules.APPLICATION_SIZE_LIMIT * 2];
        String[] overLimit = new String[(PackageLayoutRules.APPLICATION_SIZE_LIMIT + 1) * 2];
        for (int i = 0; i < overLimit.length / 2; i++) {
            overLimit[i * 2] = "big.application." + List.of("", "service.", "support.").get(i % 3) + "C" + i;
            overLimit[i * 2 + 1] = "public class C" + i + " {}";
            if (i < atLimit.length / 2) {
                atLimit[i * 2] = overLimit[i * 2];
                atLimit[i * 2 + 1] = overLimit[i * 2 + 1];
            }
        }
        PackageLayoutRules.applicationPackageSize(ROOT).check(compile(atLimit));
        String report = failure(PackageLayoutRules.applicationPackageSize(ROOT), compile(overLimit));
        assertThat(report).contains(
            ROOT + ".big.application 는 직하와 service, support 를 더한 클래스가 상한("
                + PackageLayoutRules.APPLICATION_SIZE_LIMIT + ")을 넘었다",
            "하위 기능으로 나눈다");
    }


    @Test
    @DisplayName("저장소와 이어받는 쿼리 인터페이스와 그 구현은 infra.repository 에만 허용한다")
    void checksRepositoryPlacement() throws IOException {
        String repository = "public interface Repo extends org.springframework.data.repository.Repository<String, Long>, Part, $ROOT.a.application.port.Port {}";
        PackageLayoutRules.repositoriesInInfraRepository(ROOT).check(compile(
            "a.infra.repository.Repo", repository,
            "a.infra.repository.Part", "interface Part {}",
            "a.infra.repository.PartImpl", "class PartImpl implements Part {}",
            "a.infra.Codec", "public class Codec {}",
            "a.application.port.Port", "public interface Port {}"));
        String report = failure(PackageLayoutRules.repositoriesInInfraRepository(ROOT), compile(
            "a.infra.Repo", repository,
            "a.infra.Part", "interface Part {}",
            "a.infra.PartImpl", "class PartImpl implements Part {}",
            "a.domain.Marked", "@org.springframework.stereotype.Repository public class Marked {}",
            "a.infra.Codec", "public class Codec {}",
            "a.application.port.Port", "public interface Port {}"));
        assertThat(report).contains("a.infra.Repo 는", "a.infra.Part 는", "a.infra.PartImpl 는", "a.domain.Marked 는", "infra.repository 로 옮긴다")
            .doesNotContain("Codec", "Port 는");
    }


    @Test
    @DisplayName("저장소가 돌려주는 infra 의 인터페이스와 record 는 infra.projection 에만 허용한다")
    void checksProjectionPlacement() throws IOException {
        String base = "public interface Repo extends org.springframework.data.repository.Repository<String, Long> { ";
        PackageLayoutRules.projectionsInInfraProjection(ROOT).check(compile(
            "a.infra.repository.Repo", base + "java.util.List<$ROOT.a.infra.projection.Row> rows(); $ROOT.a.domain.Count count(); }",
            "a.infra.projection.Row", "public interface Row {}",
            "a.infra.Settings", "public record Settings() {}",
            "a.domain.Count", "public record Count() {}"));
        String report = failure(PackageLayoutRules.projectionsInInfraProjection(ROOT), compile(
            "a.infra.repository.Repo", base + "java.util.List<$ROOT.a.infra.Row> rows(); $ROOT.a.infra.repository.Total total(); }",
            "a.infra.Row", "public interface Row {}",
            "a.infra.repository.Total", "public record Total() {}",
            "a.infra.Settings", "public record Settings() {}"));
        assertThat(report).contains("a.infra.Row 는", "a.infra.repository.Total 는", "infra.projection 으로 옮긴다").doesNotContain("Settings");
    }


    @Test
    @DisplayName("infra 의 패키지마다 상한을 따로 세고 넘은 패키지의 클래스를 모두 알린다")
    void checksInfraPackageSize() throws IOException {
        String[] sources = new String[(PackageLayoutRules.INFRA_SIZE_LIMIT + 1) * 2];
        for (int i = 0; i < sources.length / 2; i++) {
            sources[i * 2] = (i == 0 ? "big.infra.repository.C" : "big.infra.C") + i;
            sources[i * 2 + 1] = "public class C" + i + " { private static class Inner {} }";
        }
        PackageLayoutRules.infraPackageSize(ROOT).check(compile(sources));
        sources[0] = "big.infra.C0";
        String report = failure(PackageLayoutRules.infraPackageSize(ROOT), compile(sources));
        assertThat(report).contains("big.infra.C0 가", "big.infra.C" + PackageLayoutRules.INFRA_SIZE_LIMIT + " 가",
            "상한(" + PackageLayoutRules.INFRA_SIZE_LIMIT + ")을 넘었다", "infra.repository", "infra.projection", "infra.client")
            .doesNotContain("Inner");
    }


    @Test
    @DisplayName("하위 기능은 아래쪽만 쓰고 위쪽이나 순서에 없는 하위 기능은 알린다")
    void checksSubFeatureOrder() throws IOException {
        PackageLayoutRules.subFeaturesFollowOrder(ROOT, ORDER).check(compile(
            "shop.order.application.OrderService", "public class OrderService { $ROOT.shop.catalog.application.CatalogService c; }",
            "shop.catalog.application.CatalogService", "public class CatalogService {}",
            "other.application.X", "public class X { $ROOT.shop.order.application.OrderService s; }"));
        String report = failure(PackageLayoutRules.subFeaturesFollowOrder(ROOT, ORDER), compile(
            "shop.order.application.OrderService", "public class OrderService {}",
            "shop.catalog.application.CatalogService", "public class CatalogService { $ROOT.shop.order.application.OrderService o; }",
            "shop.billing.application.Billing", "public class Billing {}"));
        assertThat(report).contains(
            "shop.catalog 의 " + ROOT + ".shop.catalog.application.CatalogService 가 위 하위 기능 shop.order 의 "
                + ROOT + ".shop.order.application.OrderService 를 쓴다",
            "순서: catalog, order", "application.port 에 인터페이스를 두고",
            "shop.billing 은 순서에 없다");
    }


    @Test
    @DisplayName("나눈 기능의 루트에 남은 역할 패키지는 패키지마다 한 줄로 알린다")
    void checksRootRolesOfSplitFeature() throws IOException {
        PackageLayoutRules.splitFeaturesHaveNoRootRoles(ROOT, ORDER).check(compile(
            "shop.order.application.S", "public class S {}",
            "plain.application.S", "public class S {}"));
        String report = failure(PackageLayoutRules.splitFeaturesHaveNoRootRoles(ROOT, ORDER), compile(
            "shop.application.model.A", "public record A() {}",
            "shop.application.model.B", "public record B() {}",
            "shop.domain.D", "public class D {}"));
        assertThat(report).contains(
            "shop.application.model 에 클래스가 남아 있다", "shop 는 하위 기능으로 나뉜 기능이라 루트에 역할 패키지를 두지 않는다",
            "shop.<하위 기능>.<역할> 로 옮긴다", "shop.domain 에 클래스가 남아 있다");
        assertThat(report.split("shop\\.application\\.model 에", -1)).hasSize(2);
    }


    @Test
    @DisplayName("운영 클래스의 단순 이름이 겹치면 두 전체 이름을 알린다")
    void checksUniqueSimpleNames() throws IOException {
        PackageLayoutRules.simpleClassNamesAreUnique(ROOT).check(compile(
            "a.application.One", "public class One { static class Inner {} }",
            "b.application.Two", "public class Two { static class Inner {} }"));
        String report = failure(PackageLayoutRules.simpleClassNamesAreUnique(ROOT), compile(
            "a.application.Same", "public class Same {}",
            "b.infra.Same", "public class Same {}"));
        assertThat(report).contains(
            "Same 가 " + ROOT + ".a.application.Same 와 " + ROOT + ".b.infra.Same 에 있다", "한쪽의 이름을 바꾼다");
    }


    @Test
    @DisplayName("admin 은 하위 기능 아래 application 과 dto 와 presentation 만 허용한다")
    void checksAdminShape() throws IOException {
        PackageLayoutRules.adminPackageShape(ROOT).check(compile(
            "admin.agent.application.S", "public class S {}",
            "admin.agent.application.dto.D", "public record D() {}",
            "admin.agent.presentation.C", "public class C {}",
            "a.infra.Store", "public class Store {}"));
        String report = failure(PackageLayoutRules.adminPackageShape(ROOT), compile(
            "admin.agent.infra.Store", "public class Store {}",
            "admin.agent.domain.Row", "public class Row {}",
            "admin.Loose", "public class Loose {}"));
        assertThat(report).contains(
            "fixture.admin.agent.infra.Store 는 admin 에 있지만 허용된 패키지가 아니다",
            "fixture.admin.agent.domain.Row", "fixture.admin.Loose", "엔티티와 저장소와 설정은 기능이 갖는다");
    }


    @Test
    @DisplayName("admin 은 기능의 application 과 dto 와 domain.type 만 쓰고 그 밖은 두는 곳을 알린다")
    void checksAdminUsesOnlyFeatureApplication() throws IOException {
        PackageLayoutRules.adminUsesOnlyFeatureApplication(ROOT).check(compile(
            "admin.agent.application.S", "public class S { $ROOT.a.application.Svc s; $ROOT.a.application.service.New n; $ROOT.a.application.dto.V v; $ROOT.a.domain.type.T t;"
                + " $ROOT.shared.util.U u; }",
            "a.application.Svc", "public class Svc {}",
            "a.application.service.New", "public class New {}",
            "a.application.dto.V", "public record V() {}",
            "a.domain.type.T", "public enum T { A }",
            "shared.util.U", "public class U {}"));
        String report = failure(PackageLayoutRules.adminUsesOnlyFeatureApplication(ROOT), compile(
            "admin.agent.presentation.C", "public class C { $ROOT.a.infra.Store store; $ROOT.a.domain.Row row; $ROOT.a.presentation.Dtos dtos; }",
            "a.infra.Store", "public class Store {}",
            "a.domain.Row", "public class Row {}",
            "a.presentation.Dtos", "public class Dtos {}"));
        assertThat(report).contains(
            ROOT + ".admin.agent.presentation.C 가 a 의 " + ROOT + ".a.infra.Store 를 쓴다",
            ROOT + ".a.domain.Row 를", ROOT + ".a.presentation.Dtos 를",
            "admin 은 기능의 application 과 application.dto 만 부른다", "응답 모양은 admin 의 *Dtos 에 둔다");
    }


    @Test
    @DisplayName("admin 의 엔드포인트는 requireAdmin 을 직접 또는 같은 클래스의 도우미로 부른다")
    void checksAdminEndpointsRequireAdmin() throws IOException {
        String provider = "public class CurrentUserProvider { public void requireAdmin() {} }";
        PackageLayoutRules.adminEndpointsRequireAdmin(ROOT).check(compile(
            "shared.auth.CurrentUserProvider", provider,
            "admin.agent.presentation.C", """
                import org.springframework.web.bind.annotation.GetMapping;
                import org.springframework.web.bind.annotation.RestController;
                @RestController
                public class C {
                    $ROOT.shared.auth.CurrentUserProvider users;
                    @GetMapping("/a") public String direct() { users.requireAdmin(); return ""; }
                    @GetMapping("/b") public String viaHelper() { admin(); return ""; }
                    private void admin() { users.requireAdmin(); }
                }
                """));
        String report = failure(PackageLayoutRules.adminEndpointsRequireAdmin(ROOT), compile(
            "shared.auth.CurrentUserProvider", provider,
            "admin.agent.presentation.C", """
                import org.springframework.web.bind.annotation.GetMapping;
                import org.springframework.web.bind.annotation.RestController;
                @RestController
                public class C {
                    @GetMapping("/a") public String open() { return ""; }
                }
                """));
        assertThat(report).contains(
            ROOT + ".admin.agent.presentation.C.open 가 requireAdmin 을 부르지 않는다", "첫 줄에서 requireAdmin 을 부른다");
    }


    @Test
    @DisplayName("관리자 경로는 클래스와 메서드에 나눠 적어도 admin 의 presentation 밖에서는 알린다")
    void checksAdminPathsOnlyInAdmin() throws IOException {
        ArchRule rule = PackageLayoutRules.adminPathsOnlyInAdmin(ROOT);
        String imports = "import org.springframework.web.bind.annotation.*;\n";
        rule.check(compile(
            "admin.agent.presentation.Inside", imports + "@RequestMapping(\"/api/v1/admin/agents\") public class Inside { @GetMapping public void list() {} }",
            "a.presentation.User", imports + "@RequestMapping(\"/api/v1\") public class User { @GetMapping(\"/administrators\") public void list() {} }",
            "a.presentation.Plain", imports + "public class Plain { @GetMapping(\"/api/v1/agents\") public void list() {} void help() {} }"));
        String report = failure(rule, compile(
            "a.presentation.OnClass", imports + "@RequestMapping(\"/api/v1/admin/agents\") public class OnClass { @GetMapping public void list() {} }",
            "a.presentation.Split", imports + "@RequestMapping(\"/api/v1\") public class Split { @PostMapping(\"/admin/agents\") public void create() {} }",
            "a.presentation.OnMethod", imports + "public class OnMethod { @PatchMapping(path = {\"/x\", \"api/v1/admin\"}) public void update() {} }",
            "admin.agent.application.Hidden", imports + "@RequestMapping(\"/api/v1/admin/hidden\") public class Hidden {}"));
        assertThat(report).contains(
            "fixture.a.presentation.OnClass 가 관리자 경로 /api/v1/admin/agents 를 선언한다",
            "fixture.a.presentation.Split 가 관리자 경로 /api/v1/admin/agents 를",
            "fixture.a.presentation.OnMethod 가 관리자 경로 /api/v1/admin 를",
            "fixture.admin.agent.application.Hidden 가 관리자 경로 /api/v1/admin/hidden 를",
            "admin.<하위 기능>.presentation 에서만 선언한다");
    }


    @Test
    @DisplayName("requireAdmin 은 admin 과 shared.auth 밖에서 부르면 두는 곳을 알린다")
    void checksRequireAdminOnlyInAdmin() throws IOException {
        String provider = "public class CurrentUserProvider { public void requireAdmin() {} }";
        PackageLayoutRules.requireAdminOnlyInAdmin(ROOT).check(compile(
            "shared.auth.CurrentUserProvider", provider,
            "admin.agent.presentation.C", "public class C { $ROOT.shared.auth.CurrentUserProvider u; void m() { u.requireAdmin(); } }"));
        String report = failure(PackageLayoutRules.requireAdminOnlyInAdmin(ROOT), compile(
            "shared.auth.CurrentUserProvider", provider,
            "a.presentation.C", "public class C { $ROOT.shared.auth.CurrentUserProvider u; void list() { u.requireAdmin(); } }"));
        assertThat(report).contains(
            ROOT + ".a.presentation.C.list 가 CurrentUserProvider.requireAdmin 을 부른다",
            "admin.<하위 기능>.presentation 에 두고", "CurrentUser 의 역할로 판정한다");
    }
}
