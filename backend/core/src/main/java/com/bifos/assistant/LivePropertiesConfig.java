package com.bifos.assistant;

import com.bifos.assistant.connector.site.config.OwnServiceProperties;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.config.BrowserSeatProperties;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.chat.nextturn.config.DelegationWakeProperties;
import com.bifos.assistant.chat.starter.config.StarterProperties;
import com.bifos.assistant.connector.financial.config.ConnectorFinancialProperties;
import com.bifos.assistant.connector.connection.config.ConnectorPolicyProperties;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.proactive.organize.config.MemoryOrganizeProperties;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.task.config.BriefingResumeProperties;
import com.bifos.assistant.task.config.BriefingWebProperties;
import com.bifos.assistant.taskcatalog.config.TaskSuggestProperties;
import com.bifos.assistant.usage.execution.config.UserExecutionProperties;
import com.bifos.assistant.usage.pricing.config.PricingProperties;
import com.bifos.assistant.workspace.config.WorkspaceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 실행 중에 쓰는 설정 묶음마다 {@link LiveProperties} 빈을 하나씩 만든다(ADR-20261007 / live-properties).
 *
 * <p>운영 빈은 기동 때 바인딩한 record 를 그대로 돌려준다. 빈 이름은 {@code <record 이름 lowerCamel>Live} 다.
 * 이 클래스만 위 설정 record 를 주입받는다. 구조 규칙이 확인한다. {@code quality} 모듈의 설정은 그 모듈의 {@code QualityLivePropertiesConfig} 가 맡는다.
 *
 * <p>여러 최상위 패키지의 설정을 함께 읽으므로 {@code shared} 가 아니라 패키지 루트에 둔다.
 * {@code shared} 는 다른 최상위 패키지에 의존하지 않는다.
 */
@Configuration(proxyBeanMethods = false)
public class LivePropertiesConfig {

    @Bean
    public LiveProperties<MidTurnProperties> midTurnPropertiesLive(MidTurnProperties value) {
        return LiveProperties.fixed(MidTurnProperties.class, value);
    }


    @Bean
    public LiveProperties<OwnServiceProperties> ownServicePropertiesLive(OwnServiceProperties value) {
        return LiveProperties.fixed(OwnServiceProperties.class, value);
    }


    @Bean
    public LiveProperties<DelegationWakeProperties> delegationWakePropertiesLive(DelegationWakeProperties value) {
        return LiveProperties.fixed(DelegationWakeProperties.class, value);
    }


    @Bean
    public LiveProperties<BriefingResumeProperties> briefingResumePropertiesLive(BriefingResumeProperties value) {
        return LiveProperties.fixed(BriefingResumeProperties.class, value);
    }


    @Bean
    public LiveProperties<BriefingWebProperties> briefingWebPropertiesLive(BriefingWebProperties value) {
        return LiveProperties.fixed(BriefingWebProperties.class, value);
    }


    @Bean
    public LiveProperties<TaskSuggestProperties> taskSuggestPropertiesLive(TaskSuggestProperties value) {
        return LiveProperties.fixed(TaskSuggestProperties.class, value);
    }


    @Bean
    public LiveProperties<UserExecutionProperties> userExecutionPropertiesLive(UserExecutionProperties value) {
        return LiveProperties.fixed(UserExecutionProperties.class, value);
    }


    @Bean
    public LiveProperties<ProactiveCheckProperties> proactiveCheckPropertiesLive(ProactiveCheckProperties value) {
        return LiveProperties.fixed(ProactiveCheckProperties.class, value);
    }


    @Bean
    public LiveProperties<MemoryOrganizeProperties> memoryOrganizePropertiesLive(MemoryOrganizeProperties value) {
        return LiveProperties.fixed(MemoryOrganizeProperties.class, value);
    }


    @Bean
    public LiveProperties<StarterProperties> starterPropertiesLive(StarterProperties value) {
        return LiveProperties.fixed(StarterProperties.class, value);
    }


    @Bean
    public LiveProperties<DelegationProperties> delegationPropertiesLive(DelegationProperties value) {
        return LiveProperties.fixed(DelegationProperties.class, value);
    }


    @Bean
    public LiveProperties<PricingProperties> pricingPropertiesLive(PricingProperties value) {
        return LiveProperties.fixed(PricingProperties.class, value);
    }


    @Bean
    public LiveProperties<ConnectorPolicyProperties> connectorPolicyPropertiesLive(ConnectorPolicyProperties value) {
        return LiveProperties.fixed(ConnectorPolicyProperties.class, value);
    }


    @Bean
    public LiveProperties<ConnectorFinancialProperties> connectorFinancialPropertiesLive(ConnectorFinancialProperties value) {
        return LiveProperties.fixed(ConnectorFinancialProperties.class, value);
    }


    @Bean
    public LiveProperties<BrowserTurnProperties> browserTurnPropertiesLive(BrowserTurnProperties value) {
        return LiveProperties.fixed(BrowserTurnProperties.class, value);
    }


    @Bean
    public LiveProperties<BrowserSeatProperties> browserSeatPropertiesLive(BrowserSeatProperties value) {
        return LiveProperties.fixed(BrowserSeatProperties.class, value);
    }


    @Bean
    public LiveProperties<BrowserProperties> browserPropertiesLive(BrowserProperties value) {
        return LiveProperties.fixed(BrowserProperties.class, value);
    }


    @Bean
    public LiveProperties<WorkspaceProperties> workspacePropertiesLive(WorkspaceProperties value) {
        return LiveProperties.fixed(WorkspaceProperties.class, value);
    }


    /** {@code runTimeout()}, {@code backgroundRunTimeout()}, {@code pollInterval()} 을 읽는 곳만 쓴다. 나머지 칸은 {@link HermesProperties} 를 그대로 주입받는다. */
    @Bean
    public LiveProperties<HermesProperties> hermesPropertiesLive(HermesProperties value) {
        return LiveProperties.fixed(HermesProperties.class, value);
    }
}
