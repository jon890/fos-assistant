package com.bifos.assistant.hermes.infra;

import static com.bifos.assistant.hermes.infra.DashboardFields.optionalBoolean;
import static com.bifos.assistant.hermes.infra.DashboardFields.requireText;
import static com.bifos.assistant.hermes.infra.DashboardFields.requiredBoolean;
import static com.bifos.assistant.hermes.infra.DashboardFields.text;

import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorCallError;
import com.bifos.assistant.hermes.application.port.ConnectorInstallConflict;
import com.bifos.assistant.hermes.application.port.ConnectorSandboxUnavailable;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.web.client.HttpClientErrorException;
import tools.jackson.databind.JsonNode;

/** {@link HttpHermesConnectorClient} 가 대시보드의 답을 읽는 상태 없는 도우미다. 그 클래스에서 옮겼다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class HermesConnectorReplies {
    private static final String PROFILE = "profile";
    private static final String PLUGIN = "plugin";
    private static final String ENABLED = "enabled";
    private static final String RESTART_REQUIRED = "restart_required";


    static CallResult callResult(JsonNode body) {
        if (requiredBoolean(body, "ok")) {
            JsonNode result = body.get("result");
            if (result == null || result.isNull()) {
                throw DashboardCallFailed.malformed("result");
            }
            return CallResult.success(result);
        }
        return CallResult.failure(
            ConnectorCallError.fromWord(text(body, "error")).orElseThrow(() -> DashboardCallFailed.malformed("error")));
    }


    static InstallResult installResult(JsonNode body, String profile, String connectorId, boolean enabled) {
        requireText(body, PROFILE, profile);
        requireText(body, PLUGIN, connectorId);
        if (requiredBoolean(body, ENABLED) != enabled) {
            throw DashboardCallFailed.malformed(ENABLED);
        }
        return new InstallResult(
            requiredBoolean(body, RESTART_REQUIRED),
            optionalBoolean(body, "plugin_updated", false),
            optionalBoolean(body, "reload_pending", false),
            optionalBoolean(body, "cycle_available", false),
            optionalBoolean(body, "cycle_off", false),
            ConnectorSkippedSkillsDecoder.read(body.get("skipped_skills"), connectorId));
    }


    /** 대시보드의 409 를 본문 {@code code} 로 나눈다. {@code sandbox_unavailable} 이면 실행 공간 거절, 아니면 설치 충돌이다. */
    static RuntimeException sandboxOrConflict(HttpClientErrorException ex) {
        if (HermesCallFailure.sandboxRejection(ex).isPresent()) {
            return new ConnectorSandboxUnavailable();
        }
        return new ConnectorInstallConflict();
    }
}
