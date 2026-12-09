package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.connection.application.dto.AutoSpecialistResult;
import com.bifos.assistant.connector.connection.application.dto.ConnectionOAuthRevoke;
import com.bifos.assistant.connector.connection.application.dto.ScheduledTaskState;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthCompletion;
import com.bifos.assistant.task.domain.type.TaskState;
import io.swagger.v3.oas.models.media.Schema;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** 플러그인 연결 영역 응답의 enum 칸이 Java enum 과 같은 값 집합인지 본다. Java 에 값을 더하고 계약을 고치지 않으면 실패한다. */
class ConnectorsEnumContractTest {

    static Stream<Arguments> enums() {
        return Stream.of(
            Arguments.of("BoundAgentView", "status", BindingStatus.class),
            Arguments.of("ConnectorToolView", "risk", ToolRisk.class),
            Arguments.of("ConnectorToolView", "approval", ToolApproval.class),
            Arguments.of("AutoSpecialistView", "status", AutoSpecialistResult.Status.class),
            Arguments.of("CompletionView", "outcome", ConnectorOAuthCompletion.Outcome.class));
    }


    @ParameterizedTest(name = "{0}.{1} 칸의 계약 값이 {2} 와 같다")
    @DisplayName("연결 영역 응답의 enum 칸 값이 Java enum 이름과 같다")
    @MethodSource("enums")
    void propertyEnumMatchesJava(String schema, String property, Class<? extends Enum<?>> type) {
        assertThat(values(property(schema, property))).as(schema + "." + property).containsExactlyInAnyOrderElementsOf(names(type));
    }


    @Test
    @DisplayName("연결 상태 공용 스키마의 값이 Java 연결 상태 enum 과 같다")
    void connectionStatusMatchesJava() {
        Schema<?> found = ContractFiles.load().getComponents().getSchemas().get("ConnectionStatusView");

        assertThat(values(found)).containsExactlyInAnyOrderElementsOf(names(ConnectionStatus.class));
    }


    @Test
    @DisplayName("허락 취소 결과는 Java enum 이름을 소문자로 낸 값과 같다")
    void oauthRevokeStatusIsLowerCaseJava() {
        List<String> expected = names(ConnectionOAuthRevoke.Status.class).stream().map(name -> name.toLowerCase(Locale.ROOT)).toList();

        assertThat(values(property("OAuthRevokeView", "status"))).containsExactlyInAnyOrderElementsOf(expected);
    }


    @Test
    @DisplayName("정기 작업 상태는 작업 줄 상태 enum 에 상한 도달 값을 더한 것과 같다")
    void scheduledTaskStateIsTaskStateWithLimit() {
        List<String> expected = new ArrayList<>(names(TaskState.class));
        expected.add(ScheduledTaskState.LIMIT_REACHED);

        assertThat(values(property("ScheduledTaskStateView", "state"))).containsExactlyInAnyOrderElementsOf(expected);
    }


    private static Schema<?> property(String schema, String property) {
        Schema<?> owner = ContractFiles.load().getComponents().getSchemas().get(schema);
        Schema<?> field = owner.getProperties().get(property);
        String ref = field.get$ref();
        assertThat(ref).as(schema + "." + property).startsWith("#/components/schemas/");
        return ContractFiles.load().getComponents().getSchemas().get(ref.substring(ref.lastIndexOf('/') + 1));
    }


    private static List<String> values(Schema<?> schema) {
        return schema.getEnum().stream().filter(Objects::nonNull).map(Object::toString).toList();
    }


    private static List<String> names(Class<? extends Enum<?>> type) {
        return Arrays.stream(type.getEnumConstants()).map(Enum::name).toList();
    }
}
