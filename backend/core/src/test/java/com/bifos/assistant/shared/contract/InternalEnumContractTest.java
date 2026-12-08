package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.secret.application.dto.CredentialRejection;
import com.bifos.assistant.deploy.application.dto.IntakeStatus;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 내부 경로의 enum 스키마가 Java 가 내는 값과 같은 집합인지 본다. Java 에 값을 더하고 계약을 고치지 않으면 실패한다. */
class InternalEnumContractTest {

    @Test
    @DisplayName("배포 받지 않기 상태의 계약 값이 IntakeStatus.State 이름과 같다")
    void deployIntakeStateMatchesJava() {
        assertThat(values("DeployIntakeState"))
            .containsExactlyInAnyOrderElementsOf(Arrays.stream(IntakeStatus.State.values()).map(Enum::name).toList());
    }


    @Test
    @DisplayName("값 받기 거절 까닭의 계약 값이 CredentialRejection 이 내는 낱말과 같다")
    void connectorValuesRejectionMatchesJava() {
        assertThat(values("ConnectorValuesRejectionWord"))
            .containsExactlyInAnyOrderElementsOf(Arrays.stream(CredentialRejection.values()).map(CredentialRejection::word).toList());
    }


    private static List<String> values(String schema) {
        return ContractFiles.load().getComponents().getSchemas().get(schema).getEnum().stream()
            .filter(Objects::nonNull).map(Object::toString).toList();
    }
}
