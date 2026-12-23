package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 화면이 커넥터의 도구와 그 위험도를 보이는 데 쓰는 선언이다.
 *
 * <p>모델이 읽는 도구 설명은 담지 않는다. 화면은 사람 말 제목과 요약만 보인다.
 *
 * @param title 사람에게 보일 이름. 선언하지 않았으면 null 이고 화면이 대체 문구를 보인다
 * @param grant 그 도구에 상시 허락을 줄 수 있는가(ADR-065)
 * @param summary 화면에 보일 한두 문장의 요약. 선언하지 않았으면 null
 * @param guarded 금융 보호 선언이 준비 도구와 승인 카드로 여는 도구인가. 참이면 위험도가 구매나 금융이어도 화면이 막힌 도구로 보이지 않는다
 */
public record ConnectorToolSummary(
    String name, String title, ToolRisk risk, ToolApproval approval, boolean grant, String summary, boolean guarded) {
    /** 금융 보호로 열지 않는 도구다. */
    public ConnectorToolSummary(String name, String title, ToolRisk risk, ToolApproval approval, boolean grant, String summary) {
        this(name, title, risk, approval, grant, summary, false);
    }


    /** 요약이 없는 옛 도구 선언이다. */
    public ConnectorToolSummary(String name, String title, ToolRisk risk, ToolApproval approval, boolean grant) {
        this(name, title, risk, approval, grant, null);
    }


    /** 화면에 낼 도구 선언이다. 도구를 선언하지 않는 schema 는 대시보드가 부르는 도구만 담고 있어 내지 않는다. */
    public static List<ConnectorToolSummary> listOf(ConnectorManifest manifest) {
        if (!ConnectorToolPolicies.declaresTools(manifest)) {
            return List.of();
        }
        Set<String> guarded = ConnectorToolPolicies.guardedTools(manifest);
        List<ConnectorToolSummary> summaries = new ArrayList<>();
        for (ConnectorTool tool : manifest.tools()) {
            ConnectorToolPolicies.policy(tool)
                .map(policy -> new ConnectorToolSummary(tool.name(), policy.title(), policy.risk(), policy.approval(),
                    policy.grantable(), tool.summary(), guarded.contains(tool.name())))
                .ifPresent(summaries::add);
        }
        return List.copyOf(summaries);
    }
}
