package com.bifos.assistant.hermes.domain;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * 대시보드 카탈로그가 내는 커넥터 하나의 선언이다(ADR-20261204 / connector-generic-connection).
 *
 * <p>계약은 {@code docs/features/connectors/connector/flow.md} 의 「대시보드 plugin 계약」 이 갖는다.
 *
 * @param verifyTool 등록 전에 후보 값으로 부르는 확인 도구. 표준 플러그인(`schema: 3`)은 확인 도구가 없어 null 이고, Control
 * Plane 이 중계하는 원격 플러그인도 선언하지 않으면 null
 * @param mcpServer 설치가 그 profile 에 더하는 MCP 서버 이름
 * @param schema manifest 의 schema. 2 는 도구마다 정책을 선언하고, 3 은 {@code assistant.json} 이 없어 도구를 선언하지 않는다
 * @param tools 도구마다의 정책 선언. 카탈로그가 내지 않았으면 빈 목록
 * @param skills 바인딩 설치가 그 profile 에 복사할 스킬 이름. 옛 대시보드 plugin 은 내지 않고, 없으면 빈 목록
 * @param appearance 카드의 아이콘과 링크. 옛 대시보드 plugin 은 내지 않고, 없으면 {@link ConnectorAppearance#NONE}
 * @param singleBinding 참이면 사용자의 그 연결은 에이전트 하나에만 붙는다(ADR-20261008 / connector-binding-guards). 옛 대시보드
 * plugin 은 내지 않고, 없으면 거짓
 * @param ownerBrowser 옛 사용자 브라우저 선언 여부다. 설치와 확인 호출은 중계 주소를 보내지 않는다. 옛 대시보드 plugin 은 내지 않고, 없으면 거짓
 * @param ownerBrowserLoginUrl 사용자가 브라우저에서 먼저 로그인할 곳. 선언하지 않았으면 null
 * @param unknownErrors 결과를 모르는 코드와 재시도 식별자 칸의 선언(ADR-20261013 unknown-retry-key). 옛 대시보드 plugin 은 내지 않고,
 * 없으면 {@link ConnectorUnknownErrors#NONE}
 * @param defaultToolPolicy {@code tools} 에 없는 도구의 처리. {@code "ask"} 만 있고 선언하지 않았거나 {@code deny} 이거나 옛 대시보드
 * plugin 이 이 칸을 내지 않으면 null 이며, 그때는 선언하지 않은 도구를 거절한다. {@code schema: 2} 에서만 뜻이 있다
 * @param eventWatch 사건 감지 선언(ADR-20261105 / event-watch). 선언하지 않았거나 옛 대시보드 plugin 이면 null
 * @param oauth 단추 연결 선언. 선언하지 않았거나 읽을 수 없으면 null
 * @param useCases 사용 사례 카드(docs/features/chat/single-chat-ui/design.md 의 「사용 사례(PR1, PR2)」). 선언하지 않았거나 옛 대시보드 plugin 이면 빈 목록
 * @param scheduledTasks 정기 작업 선언(docs/features/proactive/spending-review/design.md 의 「정기 작업 선언」). 선언하지 않았거나 옛 대시보드 plugin 이면 빈 목록
 * @param startUseCase 연결 완료 안내의 시작 단추가 쓰는 사례(docs/features/connectors/career-evidence/design.md 의 「시작 단추」). {@code useCases}
 * 가운데 하나이고, 선언하지 않았거나 찾지 못했거나 옛 대시보드 plugin 이면 null
 * @param needsShell 에이전트용 스킬 가운데 셸 env 를 요구하는 것이 있다. 참이면 전문 에이전트를 셸과 함께 만든다
 * (ADR-20261201 / specialist-sandbox). 기존 {@code sandbox_required} 와 뜻이 다르다
 * @param transport MCP 서버의 방식({@code stdio} 나 {@code http}). 칸을 내지 않는 옛 대시보드 plugin 이면 null
 * @param remoteServer 원격 플러그인의 주소와 헤더 틀. Control Plane 중계가 원격 서버에 붙을 때 쓴다(docs/features/platform/user-secret-store/design.md 의
 * 「PR3 원격 중계」). 로컬 플러그인이거나 칸을 내지 않는 옛 대시보드 plugin 이거나 모양이 틀리면 null
 * @param ownedSites 플러그인이 맡는 소문자 호스트. 적은 호스트와 그 아래 호스트를 맡는다(ADR-20261203 / plugin-owned-sites). 선언하지 않았거나 옛 대시보드
 * plugin 이면 빈 목록
 * @param fileSend 파일을 본인에게 보내는 선언. 선언하지 않았거나 모양이 틀리면 null
 * @param companions 함께 연결하면 좋은 플러그인. 카탈로그에 그 번호가 있는지는 보지 않는다. 선언하지 않았거나 모양이 틀리거나 옛 대시보드
 * plugin 이면 빈 목록
 */
public record ConnectorManifest(
    String id,
    String title,
    String description,
    List<ConnectorField> fields,
    String verifyTool,
    String mcpServer,
    int schema,
    List<ConnectorTool> tools,
    List<String> skills,
    ConnectorAppearance appearance,
    boolean singleBinding,
    boolean ownerBrowser,
    String ownerBrowserLoginUrl,
    JsonNode executionGuard,
    String executionGuardManifestSha256,
    ConnectorSnapshotDeclaration snapshot,
    ConnectorUnknownErrors unknownErrors,
    String defaultToolPolicy,
    ConnectorEventWatch eventWatch,
    ConnectorOAuthDeclaration oauth,
    List<ConnectorUseCase> useCases,
    List<ConnectorScheduledTask> scheduledTasks,
    Briefing briefing,
    ConnectorUseCase startUseCase,
    boolean needsShell,
    ConnectorTransport transport,
    ConnectorRemote remoteServer,
    List<String> ownedSites,
    ConnectorFileSend fileSend,
    List<ConnectorCompanion> companions) {

    /** 브리핑에 줄이나 안내를 주는 선언이다. */
    public record Briefing(String tool, String instruction) {
    }


    /** 선언하지 않은 도구를 호출마다 묻는 {@link #defaultToolPolicy} 값이다. */
    public static final String DEFAULT_TOOL_POLICY_ASK = "ask";

    /** 도구마다 정책을 선언하는 {@link #schema} 값이다. */
    private static final int TOOLS_SCHEMA = 2;


    public ConnectorManifest {
        description = description == null ? "" : description;
        unknownErrors = unknownErrors == null ? ConnectorUnknownErrors.NONE : unknownErrors;
        fields = List.copyOf(fields);
        tools = List.copyOf(tools);
        skills = List.copyOf(skills);
        appearance = appearance == null ? ConnectorAppearance.NONE : appearance;
        useCases = useCases == null ? List.of() : List.copyOf(useCases);
        scheduledTasks = scheduledTasks == null ? List.of() : List.copyOf(scheduledTasks);
        ownedSites = ownedSites == null ? List.of() : List.copyOf(ownedSites);
        companions = companions == null ? List.of() : List.copyOf(companions);
    }


    /** 원격 선언을 모르는 기존 생성자다. {@link #remoteServer()} 는 null 이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy,
        ConnectorEventWatch eventWatch, ConnectorOAuthDeclaration oauth, List<ConnectorUseCase> useCases,
        List<ConnectorScheduledTask> scheduledTasks, Briefing briefing, ConnectorUseCase startUseCase, boolean needsShell,
        ConnectorTransport transport) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, eventWatch, oauth, useCases, scheduledTasks, briefing, startUseCase, needsShell, transport,
            null, List.of());
    }


    /** 파일 보내기 선언을 모르는 기존 생성자다. 누락은 선언하지 않은 것이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy,
        ConnectorEventWatch eventWatch, ConnectorOAuthDeclaration oauth, List<ConnectorUseCase> useCases,
        List<ConnectorScheduledTask> scheduledTasks, Briefing briefing, ConnectorUseCase startUseCase, boolean needsShell,
        ConnectorTransport transport, ConnectorRemote remoteServer, List<String> ownedSites) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, eventWatch, oauth, useCases, scheduledTasks, briefing, startUseCase, needsShell, transport,
            remoteServer, ownedSites, null, List.of());
    }


    /** 맡는 사이트를 모르는 기존 생성자다. 누락은 선언하지 않은 것이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy,
        ConnectorEventWatch eventWatch, ConnectorOAuthDeclaration oauth, List<ConnectorUseCase> useCases,
        List<ConnectorScheduledTask> scheduledTasks, Briefing briefing, ConnectorUseCase startUseCase, boolean needsShell,
        ConnectorTransport transport, ConnectorRemote remoteServer) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, eventWatch, oauth, useCases, scheduledTasks, briefing, startUseCase, needsShell, transport,
            remoteServer, List.of());
    }


    /**
     * 방식을 모르는 기존 생성자다. 카탈로그에 {@code transport} 칸을 내기 전의 대시보드와 같다. {@link #transport()} 는 null 이다.
     */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy,
        ConnectorEventWatch eventWatch, ConnectorOAuthDeclaration oauth, List<ConnectorUseCase> useCases,
        List<ConnectorScheduledTask> scheduledTasks, Briefing briefing, ConnectorUseCase startUseCase, boolean needsShell) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, eventWatch, oauth, useCases, scheduledTasks, briefing, startUseCase, needsShell, null);
    }


    /** 대시보드가 로컬인지 원격인지 아는 값으로 알려 준 플러그인인가. 칸이 없거나 모르는 값이면 거짓이다. */
    public boolean transportKnown() {
        return transport != null;
    }


    /** 원격 MCP 서버의 플러그인인가. 방식을 모르면 거짓이다. */
    public boolean remote() {
        return transport == ConnectorTransport.REMOTE;
    }


    /**
     * Control Plane 중계로 붙는 원격 플러그인인가. 원격이고 카탈로그가 원격 주소와 헤더 틀을 냈으며, 연결 값(칸이나 단추 연결)이 있거나 도구를
     * 선언했다({@code schema: 2}). 로그인 없이 쓰는 서버는 지킬 값이 없지만, 선언한 도구만 여는 자리가 중계라 함께 중계한다. 원격 선언이 없거나 모양이 틀린 카탈로그면 중계가 붙을 곳을 몰라 지금처럼 값 사본으로 둔다
     * (docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」).
     */
    public boolean relayed() {
        return remote() && remoteServer != null && (holdsValues() || schema == TOOLS_SCHEMA);
    }


    /** 값의 사본을 에이전트 profile 에 두고 붙는 플러그인인가. 연결 값을 갖는 원격 플러그인인데 중계하지 못할 때다. */
    public boolean copiesValues() {
        return remote() && holdsValues() && !relayed();
    }


    /** 토큰을 중계가 헤더에 넣는 원격 플러그인인가. 단추로만 연결하고 직접 입력으로는 등록하지 않는다. */
    public boolean remoteOAuth() {
        return remote() && oauth != null;
    }


    /** 연결 값(칸이나 단추 연결)을 갖는 플러그인인가. 둘 다 없으면 지킬 값이 없다. */
    public boolean holdsValues() {
        return !fields.isEmpty() || oauth != null;
    }


    /** 시작 사례와 셸 필요 여부를 모르는 기존 생성자다. 누락은 선언하지 않은 것이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy,
        ConnectorEventWatch eventWatch, ConnectorOAuthDeclaration oauth, List<ConnectorUseCase> useCases,
        List<ConnectorScheduledTask> scheduledTasks, Briefing briefing) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, eventWatch, oauth, useCases, scheduledTasks, briefing, null, false, null);
    }


    /** 브리핑 선언을 모르는 기존 생성자다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy,
        ConnectorEventWatch eventWatch, ConnectorOAuthDeclaration oauth, List<ConnectorUseCase> useCases,
        List<ConnectorScheduledTask> scheduledTasks) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, eventWatch, oauth, useCases, scheduledTasks, null);
    }


    /** 정기 작업을 모르는 기존 생성자다. 누락은 선언하지 않은 것이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy,
        ConnectorEventWatch eventWatch, ConnectorOAuthDeclaration oauth, List<ConnectorUseCase> useCases) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, eventWatch, oauth, useCases, List.of());
    }


    /** 사용 사례를 모르는 기존 생성자다. 누락은 선언하지 않은 것이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy,
        ConnectorEventWatch eventWatch, ConnectorOAuthDeclaration oauth) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, eventWatch, oauth, List.of());
    }


    /** 단추 연결 선언을 모르는 기존 생성자다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy,
        ConnectorEventWatch eventWatch) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, eventWatch, null);
    }


    /** 사건 감지 선언을 모르는 기존 생성자다. 누락은 선언하지 않은 것이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors, String defaultToolPolicy) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, defaultToolPolicy, null);
    }


    /** 기본 도구 정책을 모르는 기존 생성자다. 누락은 선언하지 않은 도구를 거절하는 것이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot, ConnectorUnknownErrors unknownErrors) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            unknownErrors, null);
    }


    /** 결과 불명 선언을 모르는 기존 생성자다. 누락은 어느 코드도 받지 않는 것이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256,
        ConnectorSnapshotDeclaration snapshot) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, snapshot,
            ConnectorUnknownErrors.NONE);
    }


    /** snapshot 선언을 모르는 기존 생성자다. 누락은 미지원이다. */
    public ConnectorManifest(String id, String title, String description, List<ConnectorField> fields,
        String verifyTool, String mcpServer, int schema,
        List<ConnectorTool> tools, List<String> skills, ConnectorAppearance appearance, boolean singleBinding,
        boolean ownerBrowser, String ownerBrowserLoginUrl, JsonNode executionGuard, String executionGuardManifestSha256) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, skills,
            appearance, singleBinding, ownerBrowser, ownerBrowserLoginUrl, executionGuard, executionGuardManifestSha256, null);
    }


    /** 해시 칸을 모르는 기존 producer 소비 생성자다. */
    public ConnectorManifest(
        String id,
        String title,
        String description,
        List<ConnectorField> fields,
        String verifyTool,
        String mcpServer,
        int schema,
        List<ConnectorTool> tools,
        List<String> skills,
        ConnectorAppearance appearance,
        boolean singleBinding,
        boolean ownerBrowser,
        String ownerBrowserLoginUrl,
        JsonNode executionGuard) {
        this(
            id,
            title,
            description,
            fields,
            verifyTool,
            mcpServer,
            schema,
            tools,
            skills,
            appearance,
            singleBinding,
            ownerBrowser,
            ownerBrowserLoginUrl,
            executionGuard,
            null);
    }


    /** 보호 선언을 모르는 기존 카탈로그 생성자다. 누락은 미지원이다. */
    public ConnectorManifest(
        String id,
        String title,
        String description,
        List<ConnectorField> fields,
        String verifyTool,
        String mcpServer,
        int schema,
        List<ConnectorTool> tools,
        List<String> skills,
        ConnectorAppearance appearance,
        boolean singleBinding,
        boolean ownerBrowser,
        String ownerBrowserLoginUrl) {
        this(
            id,
            title,
            description,
            fields,
            verifyTool,
            mcpServer,
            schema,
            tools,
            skills,
            appearance,
            singleBinding,
            ownerBrowser,
            ownerBrowserLoginUrl,
            null);
    }


    /** 연결을 에이전트 하나로 제한하지 않고 사용자 브라우저를 쓰지 않는 선언이다. 새 칸을 모르는 대시보드 plugin 의 카탈로그와 검사가 쓴다. */
    public ConnectorManifest(
        String id,
        String title,
        String description,
        List<ConnectorField> fields,
        String verifyTool,
        String mcpServer,
        int schema,
        List<ConnectorTool> tools,
        List<String> skills,
        ConnectorAppearance appearance) {
        this(
            id,
            title,
            description,
            fields,
            verifyTool,
            mcpServer,
            schema,
            tools,
            skills,
            appearance,
            false,
            false,
            null);
    }


    /** 아이콘과 링크를 내지 않는 선언이다. 새 칸을 모르는 대시보드 plugin 의 카탈로그와 검사가 쓴다. */
    public ConnectorManifest(
        String id,
        String title,
        String description,
        List<ConnectorField> fields,
        String verifyTool,
        String mcpServer,
        int schema,
        List<ConnectorTool> tools,
        List<String> skills) {
        this(
            id,
            title,
            description,
            fields,
            verifyTool,
            mcpServer,
            schema,
            tools,
            skills,
            ConnectorAppearance.NONE);
    }


    /** 스킬을 내지 않는 선언이다. 옛 대시보드 plugin 의 카탈로그와 검사가 쓴다. */
    public ConnectorManifest(
        String id,
        String title,
        String description,
        List<ConnectorField> fields,
        String verifyTool,
        String mcpServer,
        int schema,
        List<ConnectorTool> tools) {
        this(id, title, description, fields, verifyTool, mcpServer, schema, tools, List.of());
    }
}
