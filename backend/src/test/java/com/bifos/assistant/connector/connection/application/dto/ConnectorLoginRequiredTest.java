package com.bifos.assistant.connector.connection.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 확인 도구의 로그인 필요 결과를 읽는 모양이다(chat-service-connection 설계 「PR2 후반의 칸 없는 플러그인 로그인」). */
class ConnectorLoginRequiredTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("HUMAN_ACTION_REQUIRED 와 login 넘기기와 탭이 맞으면 탭을 담은 로그인 필요 오류가 된다")
    void readsLoginHandoff() {
        var found = ConnectorLoginRequired.of(JSON.readTree(
            "{\"status\":\"HUMAN_ACTION_REQUIRED\",\"handoff\":{\"code\":\"LOGIN_REQUIRED\",\"need\":\"login\",\"tab\":\"AB12\"}}"));

        assertThat(found).isPresent();
        assertThat(found.get().tab()).isEqualTo("AB12");
        assertThat(found.get().code()).isEqualTo(ErrorCode.CONNECTOR_LOGIN_REQUIRED);
    }


    @Test
    @DisplayName("결제 넘기기나 모양이 다른 결과, 일반 성공 결과는 로그인 필요로 읽지 않는다")
    void ignoresOtherShapes() {
        assertThat(ConnectorLoginRequired.of(JSON.readTree("{\"ok\":true}"))).isEmpty();
        assertThat(ConnectorLoginRequired.of(JSON.readTree(
            "{\"status\":\"HUMAN_ACTION_REQUIRED\",\"handoff\":{\"code\":\"X\",\"need\":\"payment\",\"tab\":\"AB12\"}}"))).isEmpty();
        assertThat(ConnectorLoginRequired.of(JSON.readTree(
            "{\"status\":\"HUMAN_ACTION_REQUIRED\",\"handoff\":{\"code\":\"X\",\"need\":\"login\",\"tab\":\"a b\"}}"))).isEmpty();
        assertThat(ConnectorLoginRequired.of(JSON.readTree(
            "{\"status\":\"HUMAN_ACTION_REQUIRED\",\"handoff\":{\"code\":\"X\",\"need\":\"login\",\"tab\":\"AB12\",\"x\":1}}"))).isEmpty();
        assertThat(ConnectorLoginRequired.of(null)).isEmpty();
    }


    @Test
    @DisplayName("로그인이 아닌 사람 화면에서 멈춘 결과도 사람이 해야 하는 멈춤으로 읽어 저장을 막게 한다")
    void detectsAnyHumanStop() {
        assertThat(ConnectorLoginRequired.stoppedForHuman(JSON.readTree(
            "{\"status\":\"HUMAN_ACTION_REQUIRED\",\"handoff\":{\"code\":\"X\",\"need\":\"device_check\",\"tab\":\"AB12\"}}"))).isTrue();
        assertThat(ConnectorLoginRequired.stoppedForHuman(JSON.readTree("{\"ok\":true}"))).isFalse();
    }
}
