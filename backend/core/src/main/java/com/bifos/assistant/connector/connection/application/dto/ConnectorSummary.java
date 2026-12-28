package com.bifos.assistant.connector.connection.application.dto;

import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorUseCase;
import java.util.List;

/**
 * 카탈로그의 커넥터 하나와 그것에 대한 내 연결 상태다.
 *
 * @param appearance 카드의 아이콘과 링크. 카탈로그에서 빠진 커넥터는 {@link ConnectorAppearance#NONE}
 * @param tools 도구마다의 위험도와 승인 방식. 도구를 선언하지 않는 판의 커넥터와 카탈로그에서 빠진 커넥터는 빈 목록
 * @param myStatus 등록한 적이 없으면 {@code DISCONNECTED}
 * @param available 지금 카탈로그에 있는가. 거짓이면 읽기와 해제만 되고 {@code fields} 와 {@code description} 이 비어 있다
 * @param bindings 내 연결이 붙은 에이전트들. 연결이 없으면 빈 목록
 * @param standardPlugin {@code assistant.json} 이 없는 표준 플러그인({@code schema: 3})인가. 그 도구는 모두 첫 호출에 승인을 받는다
 * (ADR-20261101 / plugin-without-assistant-json). 카탈로그에서 빠진 커넥터는 거짓
 * @param singleBinding 연결 하나를 에이전트 하나에만 붙인다고 선언했는가. 카탈로그에서 빠진 커넥터는 거짓
 * @param ownerBrowser 사용자 브라우저를 쓰는 플러그인인가({@code owner_browser_env} 선언). 대화의 「에이전트 화면 보기」 단추가 쓴다.
 * 카탈로그에서 빠진 커넥터는 거짓
 * @param useCases 그 플러그인이 선언한 사용 사례 카드. 선언하지 않았거나 카탈로그에서 빠진 커넥터는 빈 목록
 * @param startUseCase 연결 완료 안내의 시작 단추가 쓰는 사례. 고르지 않았거나 카탈로그에서 빠진 커넥터는 null
 * @param needsShell 셸이 필요한 플러그인인가. 연결 완료 안내가 전문 에이전트의 셸 상태를 읽을지 정한다.
 * 카탈로그에서 빠진 커넥터는 거짓
 * @param companions 함께 연결하면 좋은 플러그인 가운데 카탈로그에 있는 것. 선언하지 않았거나 카탈로그에서 빠진 커넥터는 빈 목록
 */
public record ConnectorSummary(
    String id,
    String title,
    String description,
    ConnectorAppearance appearance,
    List<ConnectorFieldSummary> fields,
    List<ConnectorToolSummary> tools,
    ConnectionStatus myStatus,
    boolean available,
    List<BoundAgentSummary> bindings,
    boolean standardPlugin,
    boolean singleBinding,
    boolean ownerBrowser,
    ConnectorOAuthSummary oauth,
    List<ConnectorUseCase> useCases,
    ConnectorUseCase startUseCase,
    boolean needsShell,
    List<ConnectorCompanionSummary> companions) {

    public ConnectorSummary {
        bindings = List.copyOf(bindings);
        useCases = useCases == null ? List.of() : List.copyOf(useCases);
        companions = List.copyOf(companions);
    }


    /** 시작 사례와 셸 필요 여부를 모르는 항목이다. */
    public ConnectorSummary(
        String id, String title, String description, ConnectorAppearance appearance, List<ConnectorFieldSummary> fields,
        List<ConnectorToolSummary> tools, ConnectionStatus myStatus, boolean available, List<BoundAgentSummary> bindings,
        boolean standardPlugin, boolean singleBinding, boolean ownerBrowser,
        ConnectorOAuthSummary oauth, List<ConnectorUseCase> useCases) {
        this(id, title, description, appearance, fields, tools, myStatus, available, bindings,
            standardPlugin, singleBinding, ownerBrowser, oauth, useCases, null, false, List.of());
    }


    /** 사용 사례를 선언하지 않은 항목이다. */
    public ConnectorSummary(
        String id, String title, String description, ConnectorAppearance appearance, List<ConnectorFieldSummary> fields,
        List<ConnectorToolSummary> tools, ConnectionStatus myStatus, boolean available, List<BoundAgentSummary> bindings,
        boolean standardPlugin, boolean singleBinding, boolean ownerBrowser,
        ConnectorOAuthSummary oauth) {
        this(id, title, description, appearance, fields, tools, myStatus, available, bindings,
            standardPlugin, singleBinding, ownerBrowser, oauth, List.of());
    }


    /** 단추 연결을 선언하지 않은 항목이다. */
    public ConnectorSummary(
        String id, String title, String description, ConnectorAppearance appearance, List<ConnectorFieldSummary> fields,
        List<ConnectorToolSummary> tools, ConnectionStatus myStatus, boolean available, List<BoundAgentSummary> bindings,
        boolean standardPlugin, boolean singleBinding, boolean ownerBrowser) {
        this(id, title, description, appearance, fields, tools, myStatus, available, bindings,
            standardPlugin, singleBinding, ownerBrowser, null);
    }


    /** 사용자 브라우저를 쓰지 않는 커넥터의 항목이다. */
    public ConnectorSummary(
        String id,
        String title,
        String description,
        ConnectorAppearance appearance,
        List<ConnectorFieldSummary> fields,
        List<ConnectorToolSummary> tools,
        ConnectionStatus myStatus,
        boolean available,
        List<BoundAgentSummary> bindings,
        boolean standardPlugin,
        boolean singleBinding) {
        this(id, title, description, appearance, fields, tools, myStatus, available, bindings,
            standardPlugin, singleBinding, false);
    }


    /** 연결 하나를 여러 에이전트에 붙일 수 있는 커넥터의 항목이다. */
    public ConnectorSummary(
        String id,
        String title,
        String description,
        ConnectorAppearance appearance,
        List<ConnectorFieldSummary> fields,
        List<ConnectorToolSummary> tools,
        ConnectionStatus myStatus,
        boolean available,
        List<BoundAgentSummary> bindings,
        boolean standardPlugin) {
        this(id, title, description, appearance, fields, tools, myStatus, available, bindings,
            standardPlugin, false);
    }


    /** 표준 플러그인이 아닌 커넥터의 항목이다. */
    public ConnectorSummary(
        String id,
        String title,
        String description,
        ConnectorAppearance appearance,
        List<ConnectorFieldSummary> fields,
        List<ConnectorToolSummary> tools,
        ConnectionStatus myStatus,
        boolean available,
        List<BoundAgentSummary> bindings) {
        this(id, title, description, appearance, fields, tools, myStatus, available, bindings, false);
    }
}
