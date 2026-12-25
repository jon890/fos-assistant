package com.bifos.assistant.shared.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.config.PeopleProperties;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.chat.artifact.config.ArtifactVaultProperties;
import com.bifos.assistant.connector.connection.config.ConnectorBindingProperties;
import com.bifos.assistant.connector.payment.config.PaymentHandoffProperties;
import com.bifos.assistant.context.config.ContextProperties;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.notification.config.PushProperties;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.testsupport.ApplicationSettings;
import com.bifos.assistant.usage.quota.config.DailyQuotaProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.DataObjectPropertyName;
import org.springframework.boot.context.properties.bind.Name;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;

/** 설정의 기본값이 모두 {@code application.yml} 에 있고, 코드에서 옮긴 값이 옮기기 전과 같은지 본다(rule-24). */
class SettingDefaultsTest {

    /** 적지 않은 칸이다. 빈 맵은 YAML 이 값으로 남기지 않고, 위임의 두 상한은 아직 코드가 기본값을 갖는다. */
    private static final List<String> NOT_IN_YML = List.of(
        "assistant.context.memory-collection-stale-after",
        "assistant.delegation.max-redelegations",
        "assistant.delegation.subtask-max-retries");


    @Test
    @DisplayName("모든 설정 타입의 칸은 application.yml 에 적혀 있고, 적지 않은 칸은 정한 목록뿐이다")
    void everyComponentIsWrittenInApplicationYml() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(ConfigurationProperties.class));
        var binder = ApplicationSettings.binder();
        List<String> missing = new ArrayList<>();
        var candidates = scanner.findCandidateComponents("com.bifos.assistant");
        for (var candidate : candidates) {
            Class<?> type = Class.forName(candidate.getBeanClassName());
            String prefix = AnnotatedElementUtils.findMergedAnnotation(type, ConfigurationProperties.class).prefix();
            assertThat(type.isRecord()).as(type.getName()).isTrue();
            for (var component : type.getRecordComponents()) {
                Name renamed = type.getDeclaredField(component.getName()).getAnnotation(Name.class);
                String name = prefix + "." + (renamed == null ? DataObjectPropertyName.toDashedForm(component.getName()) : renamed.value());
                if (!written(binder, name)) {
                    missing.add(name);
                }
            }
        }

        assertThat(candidates).isNotEmpty();
        assertThat(missing).isSubsetOf(NOT_IN_YML);
    }


    @Test
    @DisplayName("코드에만 있다가 application.yml 로 옮긴 값은 옮기기 전과 같다")
    void keepsMovedValues() {
        assertThat(ApplicationSettings.binder().bind("assistant.agents.pending-sandbox-defaults-enabled", Boolean.class).get()).isTrue();

        var people = ApplicationSettings.of(PeopleProperties.class);
        assertThat(people.defaultCostMode()).isEqualTo(CostMode.SUBSCRIPTION);
        assertThat(people.defaultCredentialScope()).isEqualTo(CredentialScope.SHARED_HOUSEHOLD);

        assertThat(ApplicationSettings.of(ContextProperties.class).memoryStaleAfter()).isEqualTo(Duration.ofDays(180));
        assertThat(ApplicationSettings.of(ContextProperties.class).memoryCollectionStaleAfter()).isEmpty();

        var binding = ApplicationSettings.of(ConnectorBindingProperties.class);
        assertThat(binding.driftBatch()).isEqualTo(20);
        assertThat(binding.cycleIdleMax()).isEqualTo(Duration.ofMinutes(10));

        var payment = ApplicationSettings.of(PaymentHandoffProperties.class);
        assertThat(payment.reminders()).containsExactly(Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofMinutes(25));
        assertThat(payment.deferAfter()).isEqualTo(Duration.ofMinutes(30));

        var vault = ApplicationSettings.of(ArtifactVaultProperties.class);
        assertThat(vault.userQuotaBytes()).isEqualTo(5L * 1024 * 1024 * 1024);
        assertThat(vault.maxFileBytes()).isEqualTo(25L * 1024 * 1024);
        assertThat(vault.maxBundleBytes()).isEqualTo(100L * 1024 * 1024);
        assertThat(vault.maxBundleFiles()).isEqualTo(1_000);

        assertThat(ApplicationSettings.of(PushProperties.class)).isEqualTo(new PushProperties(
            List.of("fcm.googleapis.com", "jmt17.google.com", "updates.push.services.mozilla.com", "web.push.apple.com", ".notify.windows.com"),
            Duration.ofSeconds(5), Duration.ofSeconds(10), List.of(Duration.ofSeconds(1), Duration.ofSeconds(4)), Duration.ofSeconds(30), 10));

        var turn = ApplicationSettings.of(BrowserTurnProperties.class);
        assertThat(turn.cardHold()).isEqualTo(Duration.ofMinutes(30));
        assertThat(turn.heldGiveUpAfter()).isEqualTo(Duration.ofMinutes(5));
        assertThat(ApplicationSettings.of(BrowserProperties.class).attachedWindowMax()).isEqualTo(4);

        assertThat(ApplicationSettings.of(QualityProperties.class).pollInterval()).isEqualTo(Duration.ofSeconds(1));
        assertThat(ApplicationSettings.of(DailyQuotaProperties.class).defaultLimitMicros()).isEqualTo(50_000_000L);

        var hermes = ApplicationSettings.of(HermesProperties.class);
        assertThat(hermes.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(hermes.readTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(hermes.profileCreateTimeout()).isEqualTo(Duration.ofSeconds(60));

        assertThat(ApplicationSettings.of(AcpProperties.class).runtimes().values()).singleElement().satisfies(launch -> {
            assertThat(launch.model()).isEqualTo("unknown");
            assertThat(launch.provider()).isEqualTo("unknown");
        });
    }


    /** 값 하나나 목록, 아래에 칸을 둔 묶음 가운데 하나로 적혀 있는가. */
    private static boolean written(Binder binder, String name) {
        return name.equals("assistant.runtime.acp.runtimes") || Stream.of(name, name + "[0]")
            .anyMatch(candidate -> binder.bind(candidate, Bindable.of(Object.class)).isBound());
    }
}
