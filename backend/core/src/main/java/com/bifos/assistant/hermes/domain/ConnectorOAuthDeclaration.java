package com.bifos.assistant.hermes.domain;

import java.util.List;
import java.util.Objects;

/**
 * 대시보드가 카탈로그에 실은 단추 연결 선언이다. 제공자 호출 규칙은 대시보드가 갖는다.
 *
 * @param fields 단추가 대신 채우는 칸. 원격 플러그인은 채울 칸이 없어 비어 있다
 * @param settingsUrl 사용자가 준 허락을 보고 거두는 서비스의 화면. 같은 서비스의 제공자들은 이 주소가 같다
 * @param clientIdField 직접 입력한 연결의 앱 client ID 가 든 칸. 그런 칸이 없으면 null 이다
 */
public record ConnectorOAuthDeclaration(
    String provider,
    AppScope appScope,
    List<String> fields,
    String settingsUrl,
    String installSettingsUrl,
    String clientIdField) {

    public ConnectorOAuthDeclaration {
        fields = List.copyOf(fields);
    }


    /** 앱 client ID 를 직접 넣는 칸이 없는 선언이다. */
    public ConnectorOAuthDeclaration(
        String provider, AppScope appScope, List<String> fields, String settingsUrl, String installSettingsUrl) {
        this(provider, appScope, fields, settingsUrl, installSettingsUrl, null);
    }


    /** 두 선언의 허락이 같은 서비스에 있는가. 제공자 이름이 달라도 허락을 거두는 화면이 같으면 같은 서비스다. */
    public boolean sameService(ConnectorOAuthDeclaration other) {
        return Objects.equals(settingsUrl, other.settingsUrl);
    }


    /** 플러그인마다 앱이 하나인지, 같은 제공자가 하나를 공유하는지 나타낸다. */
    public enum AppScope {
        PLUGIN,
        SHARED
    }
}
