package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.domain.ConnectorTransport;
import com.bifos.assistant.hermes.domain.ConnectorCompanion;
import com.bifos.assistant.hermes.domain.ConnectorEventWatch;
import com.bifos.assistant.hermes.domain.ConnectorFileSend;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorFieldGuide;
import com.bifos.assistant.hermes.domain.ConnectorFieldOptions;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration.AppScope;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import com.bifos.assistant.hermes.domain.ConnectorSnapshotDeclaration;
import com.bifos.assistant.hermes.domain.ConnectorUnknownErrors;
import com.bifos.assistant.hermes.domain.ConnectorScheduledTask;
import com.bifos.assistant.hermes.domain.ConnectorUseCase;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/** 카탈로그 항목의 선언과 기본값을 읽는다. HTTP 호출과 실행 판정은 client가 맡는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
@Slf4j
final class ConnectorCatalogDecoder {
    private static final int SCHEMA_WITHOUT_TOOLS = 1;
    /** 읽을 수 없는 선언에 주는 판이다. 받는 쪽이 아는 판이 아니라 그 커넥터만 카탈로그에서 빠진다. */
    private static final int SCHEMA_UNREADABLE = 0;
    /** {@code assistant.json} 이 없는 표준 플러그인의 schema 값이다. 확인 도구가 없다(ADR-20261101 / plugin-without-assistant-json). */
    private static final int SCHEMA_STANDARD = 3;
    /** 도구마다 정책을 선언하는 schema 값이다. {@code default_tool_policy} 는 이 schema 에서만 뜻이 있다. */
    private static final int SCHEMA_DECLARING = 2;
    /** 로그인 없는 원격 서버라고 적은 {@code remote.login} 값이다. */
    private static final String OPEN_LOGIN = "none";
    /** 칸의 「만드는 방법」 글의 상한이다. 카드에 짧게 보일 글이다. */
    static final int GUIDE_TEXT_MAX = 200;
    private static final Pattern REMOTE_TOOL_SELECTION = Pattern.compile("[A-Za-z0-9_-]{1,128}(?:,[A-Za-z0-9_-]{1,128})*");


    static ConnectorManifest read(JsonNode item) {
        JsonNode declared = item.get("fields");
        if (declared == null || !declared.isArray()) {
            throw new IllegalStateException();
        }
        List<ConnectorField> fields = new ArrayList<>();
        for (JsonNode field : declared) {
            fields.add(field(field));
        }
        JsonNode schema = item.get("schema");
        JsonNode tools = item.get("tools");
        // 판이나 도구 선언의 모양이 틀리면 둘을 함께 버린다. 도구만 비우면 도구를 선언하지 않는 판으로 읽혀 통과한다.
        boolean readable = readableSchema(schema) && ConnectorCatalogTools.readable(tools);
        boolean standard = readable && schema(schema) == SCHEMA_STANDARD;
        // 확인 도구는 표준 플러그인에 없고, 원격 플러그인은 선언하지 않을 수 있다. 로컬에서 빠지거나 모양이 틀리면 카탈로그 읽기를 실패로 다룬다.
        JsonNode verify = item.get("verify");
        boolean noVerify = standard || (verify == null || verify.isNull()) && transport(item) == ConnectorTransport.REMOTE;
        return new ConnectorManifest(
            requiredText(item, "id"),
            requiredText(item, "title"),
            text(item, "description"),
            fields,
            noVerify ? null : requiredText(verify, "tool"),
            requiredText(item, "mcp_server"),
            readable ? schema(schema) : SCHEMA_UNREADABLE,
            readable ? ConnectorCatalogTools.read(tools) : List.of(),
            names(item.get("skills")),
            ConnectorAppearances.read(item),
            optionalBoolean(item, "single_binding", false),
            optionalBoolean(item, "owner_browser", false),
            loginUrl(item),
            item.get("execution_guard"),
            text(item, "execution_guard_manifest_sha256"),
            ConnectorSnapshotDeclaration.read(item.get("snapshot"), readable ? ConnectorCatalogTools.read(tools) : List.of()),
            ConnectorUnknownErrors.read(item.get("unknown_errors")).withUpstreamCodes(item.get("upstream_errors")),
            readable && schema(schema) == SCHEMA_DECLARING ? defaultToolPolicy(item) : null,
            ConnectorEventWatch.read(item.get("event_watch")),
            oauth(item, fields, standard),
            ConnectorUseCase.read(item.get("use_cases")),
            ConnectorScheduledTask.read(item.get("scheduled_tasks")),
            readable && schema(schema) == SCHEMA_DECLARING ? briefing(item.get("briefing")) : null,
            startUseCase(item),
            needsShell(item.get("agent_skills")),
            transport(item),
            remote(item.get("remote"), fields),
            ownedSites(item.get("owned_sites")),
            ConnectorFileSend.read(item.get("file_send")),
            // 객체 배열이 아니면 valueStream 의 항목에 칸이 없어 accepted 가 버린다.
            ConnectorCompanion.accepted(requiredText(item, "id"), item.path("companions").valueStream()
                .map(companion -> new ConnectorCompanion(text(companion, "id"), text(companion, "reason")))
                .toList()));
    }


    /** {@code start_use_case} 가 가리키는 사례다. 대시보드가 검사했지만 같은 항목의 사례에서 다시 찾고, 없으면 null 이다. */
    private static ConnectorUseCase startUseCase(JsonNode item) {
        String id = text(item, "start_use_case");
        if (id == null) {
            return null;
        }
        return ConnectorUseCase.read(item.get("use_cases")).stream()
            .filter(found -> found.id().equals(id))
            .findFirst()
            .orElse(null);
    }


    /**
     * 에이전트용 스킬 가운데 셸 env 를 요구하는 것이 있는가(ADR-20261201 / specialist-sandbox). 모양이 틀리면 거짓이고 카탈로그의
     * 나머지는 그대로 읽는다.
     */
    private static boolean needsShell(JsonNode agentSkills) {
        if (agentSkills == null || !agentSkills.isArray()) {
            return false;
        }
        for (JsonNode skill : agentSkills) {
            JsonNode env = skill.isObject() ? skill.get("sandbox_env") : null;
            if (env == null || !env.isArray()) {
                continue;
            }
            for (JsonNode name : env) {
                if (name.isString() && !name.asString().isBlank()) {
                    return true;
                }
            }
        }
        return false;
    }


    /**
     * 원격 플러그인의 주소와 헤더 틀이다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」). 헤더의 {@code field} 는 그 항목
     * 칸의 key 여야 한다. 모양이 틀리면 null 이고 카탈로그의 나머지는 그대로 읽는다. 주소는 로그에 쓰지 않는다.
     */
    private static ConnectorRemote remote(JsonNode declared, List<ConnectorField> fields) {
        String url = text(declared, "url");
        JsonNode headers = declared == null ? null : declared.get("headers");
        if (url == null || headers == null || !headers.isArray()) {
            return null;
        }
        List<ConnectorRemote.Header> read = new ArrayList<>();
        HashSet<String> names = new HashSet<>();
        for (JsonNode header : headers) {
            String name = text(header, "name");
            if (name == null || !names.add(name.toLowerCase(Locale.ROOT))) {
                return null;
            }
            if (header.has("value")) {
                String value = text(header, "value");
                if (!"X-MCP-Tools".equalsIgnoreCase(name) || value == null || value.length() > 4096
                    || !REMOTE_TOOL_SELECTION.matcher(value).matches() || header.has("field") || header.has("prefix")) {
                    return null;
                }
                read.add(new ConnectorRemote.Header(name, null, null, value));
                continue;
            }
            String field = text(header, "field");
            JsonNode prefix = header.get("prefix");
            if (field == null || prefix == null || !prefix.isString()
                || fields.stream().noneMatch(declaredField -> declaredField.key().equals(field))) {
                return null;
            }
            read.add(new ConnectorRemote.Header(name, prefix.asString(), field));
        }
        return new ConnectorRemote(url, read, OPEN_LOGIN.equals(text(declared, "login")) && fields.isEmpty());
    }


    /** 아는 방식만 읽는다. 칸이 없거나 모르는 값이면 null 이라 방식을 모르는 것으로 둔다. */
    private static ConnectorTransport transport(JsonNode item) {
        return ConnectorTransport.fromWord(text(item, "transport")).orElse(null);
    }


    private static ConnectorManifest.Briefing briefing(JsonNode declared) {
        String tool = text(declared, "tool");
        String instruction = text(declared, "instruction");
        return tool == null && instruction == null ? null : new ConnectorManifest.Briefing(tool, instruction);
    }


    /** 대시보드가 검사한 선언을 읽고, 어긋난 OAuth 칸은 카탈로그의 나머지와 독립적으로 버린다. */
    private static ConnectorOAuthDeclaration oauth(JsonNode item, List<ConnectorField> fields, boolean standard) {
        JsonNode declared = item.get("oauth");
        if (declared == null || declared.isNull()) {
            return null;
        }
        try {
            if (standard) {
                throw new IllegalStateException("표준 플러그인은 단추 연결을 선언할 수 없다");
            }
            return readOAuth(declared, fields, "http".equals(text(item, "transport")));
        } catch (IllegalStateException ex) {
            // 선언 원문은 남기지 않는다. 아래 검사에서 정한 까닭만 출력한다.
            String reason = ex.getMessage() == null ? "비밀 칸 목록의 형식이 틀렸다" : ex.getMessage();
            log.warn("connector {} OAuth 선언을 읽지 못했다: {}", text(item, "id"), reason);
            return null;
        }
    }


    private static ConnectorOAuthDeclaration readOAuth(JsonNode declared, List<ConnectorField> fields, boolean remote) {
        String provider = text(declared, "provider");
        AppScope scope = switch (provider) {
            case "github" -> AppScope.PLUGIN;
            case "google", "google-agent" -> AppScope.SHARED;
            case null, default -> throw new IllegalStateException("지원하지 않는 제공자다");
        };
        String expectedScope = scope == AppScope.PLUGIN ? "plugin" : "shared";
        if (!expectedScope.equals(text(declared, "app_scope"))) {
            throw new IllegalStateException("제공자의 앱 범위와 app_scope 가 맞지 않는다");
        }
        List<String> keys = names(declared.get("fields"));
        // 공유 Google 앱의 client ID 처럼 단추가 대신하는 칸이 비밀이 아닐 수 있어 선언한 칸이면 받는다.
        List<String> declaredKeys = fields.stream().map(ConnectorField::key).toList();
        // 원격 플러그인은 중계가 토큰을 헤더에 넣어 단추가 대신할 칸이 없다.
        if (keys.isEmpty() != remote || new HashSet<>(keys).size() != keys.size() || !declaredKeys.containsAll(keys)) {
            throw new IllegalStateException("fields 는 로컬이면 겹치지 않는 선언 칸 목록이고 원격이면 비어 있어야 한다");
        }
        String clientIdField = text(declared, "client_id_field");
        if (clientIdField != null && !declaredKeys.contains(clientIdField)) {
            throw new IllegalStateException("client_id_field 는 선언한 칸이어야 한다");
        }
        String settings = https(text(declared, "settings_url"));
        JsonNode install = declared.get("install_settings_url");
        String installSettings = install == null || install.isNull() ? null : https(text(declared, "install_settings_url"));
        return new ConnectorOAuthDeclaration(provider, scope, keys, settings, installSettings, clientIdField);
    }


    private static String https(String value) {
        if (value != null) {
            try {
                URI uri = URI.create(value);
                if ("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null) {
                    return value;
                }
            } catch (IllegalArgumentException ignored) {
                // URI 파싱 예외에는 주소 원문이 있으므로 고정된 까닭으로 바꾼다.
            }
        }
        throw new IllegalStateException("설정 주소는 올바른 HTTPS 주소여야 한다");
    }


    /**
     * 선언하지 않은 도구를 호출마다 묻는 {@code ask} 만 읽는다. 칸이 없거나 다른 값이면 null 이라 지금처럼 거절한다.
     *
     * <p>이 칸을 모르는 옛 대시보드 plugin 은 내지 않으므로 느슨해지지 않는다. 모르는 값이나 글이 아닌 값도 카탈로그를 버리지
     * 않고 거절로 읽는다.
     */
    private static String defaultToolPolicy(JsonNode item) {
        return ConnectorManifest.DEFAULT_TOOL_POLICY_ASK.equals(text(item, "default_tool_policy"))
            ? ConnectorManifest.DEFAULT_TOOL_POLICY_ASK
            : null;
    }


    /** 로그인 안내 주소다. 문자열이고 {@code https://} 로 시작할 때만 읽고, 아니면 null 이다. 카탈로그 전체를 버리지 않는다. */
    private static String loginUrl(JsonNode item) {
        String value = text(item, "owner_browser_login_url");
        return value != null && value.startsWith("https://") ? value : null;
    }


    private static boolean readableSchema(JsonNode declared) {
        return declared == null || declared.isNull() || declared.isInt();
    }


    /** 옛 대시보드 plugin 은 이 칸을 내지 않는다. 없으면 도구를 선언하지 않는 판이다. */
    private static int schema(JsonNode declared) {
        return declared == null || declared.isNull() ? SCHEMA_WITHOUT_TOOLS : declared.asInt();
    }


    /** 스킬 이름 목록을 읽는다. 옛 대시보드 plugin 은 이 칸을 내지 않고, 없으면 빈 목록이다. */
    /**
     * 맡는 사이트다. 대시보드가 검사했지만 문자열이 아닌 항목은 버리고 소문자로 맞춘다. 칸 모양이 틀려도 카탈로그 전체를 버리지 않고 빈 목록이다.
     */
    private static final Pattern OWNED_SITE = Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$");


    private static List<String> ownedSites(JsonNode declared) {
        if (declared == null || !declared.isArray()) {
            return List.of();
        }
        List<String> sites = new ArrayList<>();
        for (JsonNode site : declared) {
            String host = site.isString() ? site.asString().strip().toLowerCase(Locale.ROOT) : "";
            // 대시보드가 검사했지만 라벨 하나(`com`)처럼 최상위 도메인 전체를 맡는 값은 여기서도 버린다
            if (OWNED_SITE.matcher(host).matches()) {
                sites.add(host);
            }
        }
        return List.copyOf(sites);
    }


    private static List<String> names(JsonNode declared) {
        if (declared == null || declared.isNull()) {
            return List.of();
        }
        if (!declared.isArray()) {
            throw new IllegalStateException();
        }
        List<String> names = new ArrayList<>();
        for (JsonNode name : declared) {
            if (!name.isString() || name.asString().isBlank()) {
                throw new IllegalStateException();
            }
            names.add(name.asString());
        }
        return List.copyOf(names);
    }


    /** manifest 에서 생략할 수 있는 칸의 기본값은 {@code connectors/README.md} 의 「assistant.json」 과 같다. */
    private static ConnectorField field(JsonNode field) {
        String key = requiredText(field, "key");
        String label = text(field, "label");
        String description = text(field, "description");
        return new ConnectorField(
            key,
            requiredText(field, "env"),
            label == null ? key : label,
            description == null ? "" : description,
            optionalBoolean(field, "secret", false),
            optionalBoolean(field, "required", true),
            text(field, "pattern"),
            options(field.get("options")),
            guide(field.get("guide")));
    }


    /**
     * 칸의 「만드는 방법」 이다. 주소가 {@code https://} 가 아니거나 글이 비었거나 {@link #GUIDE_TEXT_MAX} 자를 넘으면 그 칸의 방법만 버린다. 틀린 선언
     * 하나로 플러그인이 카탈로그에서 빠지지 않게 한다.
     */
    private static ConnectorFieldGuide guide(JsonNode guide) {
        if (guide == null || !guide.isObject()) {
            return null;
        }
        String url = text(guide, "url");
        String text = text(guide, "text");
        try {
            if (url != null && https(url) != null && text != null && text.length() <= GUIDE_TEXT_MAX) {
                return new ConnectorFieldGuide(url, text);
            }
        } catch (IllegalStateException ex) {
            // 아래에서 함께 버린다. 주소 원문은 남기지 않는다
        }
        log.warn("칸의 만드는 방법 선언이 틀려 버렸다");
        return null;
    }


    private static ConnectorFieldOptions options(JsonNode options) {
        if (options == null || options.isNull()) {
            return null;
        }
        return new ConnectorFieldOptions(
            requiredText(options, "tool"),
            requiredText(options, "items"),
            requiredText(options, "value"),
            requiredText(options, "label"),
            optionalBoolean(options, "auto_select_single", false));
    }


    private static boolean requiredBoolean(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || !value.isBoolean()) {
            throw new IllegalStateException();
        }
        return value.asBoolean();
    }


    private static boolean optionalBoolean(JsonNode node, String field, boolean fallback) {
        JsonNode value = node.get(field);
        // 칸이 있으면 필수 칸과 같게 읽는다. 불리언이 아니면 실패다.
        return value == null || value.isNull() ? fallback : requiredBoolean(node, field);
    }


    private static String requiredText(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null) {
            throw new IllegalStateException();
        }
        return value;
    }


    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
