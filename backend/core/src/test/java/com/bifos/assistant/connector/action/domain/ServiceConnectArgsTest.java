package com.bifos.assistant.connector.action.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 사이트 연결 인자의 로그인 화면 호스트가 이전 줄의 해시를 지키는지 본다. */
@DisplayName("사이트 연결 인자의 로그인 화면 호스트")
class ServiceConnectArgsTest {

    @Test
    @DisplayName("로그인 호스트가 없으면 인자 글에 칸을 넣지 않아 이전 줄과 같은 글이 되고, 있으면 끝에 두며 이어 가기에도 남긴다")
    void omitsBlankLoginHostAndAppendsPresentHost() {
        var bare = new ServiceConnectArgs("naver.com", true);

        assertThat(bare.json()).isEqualTo(new ServiceConnectArgs("naver.com", true, "").json());
        assertThat(bare.json()).doesNotContain("loginHost");
        assertThat(bare.withLoginHost("  ")).isSameAs(bare);

        var withHost = bare.withLoginHost("nid.naver.com");
        assertThat(withHost.json()).isEqualTo("{\"site\":\"naver.com\",\"then\":true,\"loginHost\":\"nid.naver.com\"}");
        assertThat(withHost.withThen().loginHost()).isEqualTo("nid.naver.com");
        assertThat(withHost.withThen().then()).isTrue();
    }


    @Test
    @DisplayName("로그인한 줄이 아니면 저장한 로그인 호스트를 읽지 않고, 맞는 줄이면 비어 있지 않은 호스트만 읽는다")
    void readsLoginHostOnlyFromOwnedLoginRows() {
        assertThat(ServiceConnectArgs.loginHostOf(mock(ConnectorAction.class))).isEmpty();

        ConnectorAction login = owned(new ServiceConnectArgs("naver.com", false).withLoginHost("nid.naver.com").json());
        assertThat(ServiceConnectArgs.loginHostOf(login)).contains("nid.naver.com");

        ConnectorAction blank = owned(new ServiceConnectArgs("naver.com", false).json());
        assertThat(ServiceConnectArgs.loginHostOf(blank)).isEmpty();
    }


    private static ConnectorAction owned(String argsJson) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.BROWSER_LOGIN);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_LOGIN));
        when(action.argsJson()).thenReturn(argsJson);
        return action;
    }


    @Test
    @DisplayName("줄의 해시를 정하는 인자 글은 사이트, 이어 가기, 플러그인, 호스트 순서이고 없는 칸은 넣지 않는다")
    void keepsExactJson() {
        assertThat(new ServiceConnectArgs("naver.com", false).json()).isEqualTo("{\"site\":\"naver.com\",\"then\":false}");
        assertThat(ServiceConnectArgs.plugin("mail", true).json()).isEqualTo("{\"site\":\"\",\"then\":true,\"connector\":\"mail\"}");
        assertThat(new ServiceConnectArgs("naver.com", true, "mail", "nid.naver.com").json())
            .isEqualTo("{\"site\":\"naver.com\",\"then\":true,\"connector\":\"mail\",\"loginHost\":\"nid.naver.com\"}");
        assertThat(new ServiceConnectArgs(null, true).json()).isEqualTo("{\"site\":null,\"then\":true}");
    }
}
