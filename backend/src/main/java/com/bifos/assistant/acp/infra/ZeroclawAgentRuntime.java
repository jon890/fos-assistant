package com.bifos.assistant.acp.infra;

import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * ZeroClaw 를 ACP 구현으로 붙인다. ACP 런타임 전체를 켠 설정에서만 빈이 된다(스펙 DECISION14).
 *
 * <p>런타임 하나를 더할 때는 {@link RuntimeKind} 의 값, 이런 클래스 하나, 띄우는 설정을 더한다. ZeroClaw 는 ACP 응답에 토큰을 넣지
 * 않아 비용 기록 파일을 읽는다(스펙 DECISION23).
 */
@Component
@ConditionalOnProperty(name = "assistant.runtime.acp.enabled", havingValue = "true")
public class ZeroclawAgentRuntime extends AcpAgentRuntime {

    public ZeroclawAgentRuntime(
        AcpProperties properties, AcpLauncher launcher, BackgroundTasks tasks, JsonMapper mapper) {
        super(RuntimeKind.ZEROCLAW, properties, launcher, tasks, mapper, new ZeroclawCostLedger(usageFile(properties), mapper));
    }


    private static String usageFile(AcpProperties properties) {
        AcpProperties.Launch launch = properties.runtimes().get(RuntimeKind.ZEROCLAW);
        return launch == null ? null : launch.usageFile();
    }
}
