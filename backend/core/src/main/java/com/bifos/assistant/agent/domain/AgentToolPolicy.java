package com.bifos.assistant.agent.domain;

import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 에이전트가 쓸 수 있는 toolset과 변경 권한을 한곳에서 판정한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AgentToolPolicy {

    public static final String MEMORY = "memory";
    /** 기존 API 도구 목록에 남아 있을 수 있는 Hermes 내장 위임 toolset 이다. */
    public static final String DELEGATION = "delegation";
    /**
     * 올린 스킬을 모델이 읽는 toolset 이다. 올린 스킬이 있는 동안은 끄지 못한다(ADR-034).
     */
    public static final String SKILLS = "skills";
    /**
     * 사진을 읽는 toolset 이다.
     */
    public static final String VISION = "vision";
    /**
     * 「그림 만들기」 toolset 이다. 켜는 저장은 profile 에 이미지 서비스 설정을 함께 넣는다(ADR-20261119 / image-gen-defaults).
     */
    public static final String IMAGE_GEN = "image_gen";
    /**
     * 실행 공간의 셸 toolset 이다. {@code scripts/} 가 든 스킬은 이것이 켜진 에이전트에만 저장한다(ADR-20261009-skill-package).
     */
    public static final String TERMINAL = "terminal";
    /**
     * Control Plane 이 여는 MCP 서버의 Hermes 등록 이름이며, 도구 저장 때 허용 목록에 늘 남긴다.
     */
    public static final String CONTROL_PLANE_MCP = "fos-assistant";
    /**
     * 모델의 원본 재조회 도구다. 사용자에게 설정 항목으로 노출하지 않는다.
     */
    public static final String ATTACHMENT_INSPECTION = "fos-attachments";
    /**
     * 상품 페이지를 읽는 fos-ctx 도구의 toolset 이다. 사용자에게 설정 항목으로 노출하지 않는다.
     * {@code web} 을 켠 profile 에만 켜지도록 Hermes 쓰기({@code HttpHermesToolsetClient})가 목록을 맞춘다.
     */
    public static final String PRODUCT_PAGE = "fos-product-page";
    /** 실행 공간의 파일 toolset 이다. */
    public static final String FILE = "file";
    /** 실행 공간의 코드 실행 toolset 이다. */
    public static final String CODE_EXECUTION = "code_execution";
    /** 실행 공간에서 셸 명령과 파일에 닿는 toolset 이다. 운영 기본 목록에 항상 포함한다. */
    public static final List<String> SHELL_TOOLSETS = List.of(TERMINAL, FILE, CODE_EXECUTION);
    /** 「영상 만들기」 toolset 이다. */
    public static final String VIDEO_GEN = "video_gen";
    private static final String WEB = "web";

    /**
     * 주인이 켜고 끄는 toolset 이다. 실행 공간 안에서 돌거나 다른 사용자의 데이터에 닿지 않는다(ADR-20261203 / open-tool-tiers).
     */
    private static final Set<String> OWNER_TOOLSETS = Set.of(
        WEB, VISION, "todo", "clarify", SKILLS, TERMINAL, FILE, CODE_EXECUTION, IMAGE_GEN, VIDEO_GEN);
    /**
     * 격리 장치가 없어 다른 사용자의 데이터나 운영자 계정에 닿아 관리자만 켜는 toolset 이다.
     */
    // tts 는 출력 파일을 실행 공간 밖에서 Hermes 프로세스 권한으로 쓴다(docs/code-architecture.md 「경계 없음」 3).
    private static final Set<String> ADMIN_TOOLSETS = Set.of(
        "tts",
        "browser",
        "computer_use",
        "cronjob",
        "homeassistant",
        "spotify",
        "discord",
        "session_search");
    /**
     * 그룹 공개 에이전트에 켜지 못하는 toolset 이다. 셸 계열은 그룹 공개면 에이전트 전용 공간에서 돌아 여기 없다
     * ({@link Agent#sandboxOwner()}). 사진 계열은 에이전트 전용 공간에 사진 첨부를 붙이지 않아 남는다(스펙 open-agent-tools DECISION15).
     */
    // session_search 는 그 profile 의 모든 플랫폼 대화와, `profile` 인자로 다른 profile 의 대화까지 읽는다.
    private static final Set<String> PRIVATE_ONLY_TOOLSETS = Set.of(
        "vision",
        "image_gen",
        "video_gen",
        "browser",
        "computer_use",
        "session_search");
    /**
     * 사용자별 실행 공간에서 도는 toolset 이다. 주인이 바뀌면 새 주인의 공간으로 다시 저장한다(ADR-20261203 / open-tool-tiers).
     * 목록은 배포 묶음과 함께 {@link ToolsetGroups} 의 리소스 하나에서 읽는다.
     */
    private static final Set<String> SANDBOX_TOOLSETS = ToolsetGroups.SANDBOXED;

    /**
     * 기본 도구 가운데 켜지 못했을 때 Control Plane 이 기억해 두고 스스로 다시 켜는 것이다(스펙 generated-image REQ13).
     */
    private static final Set<String> RETRIED_DEFAULTS = Set.of(IMAGE_GEN);

    private static final Set<String> CONFIGURABLE_TOOLSETS;

    static {
        LinkedHashSet<String> names = new LinkedHashSet<>(OWNER_TOOLSETS);
        names.addAll(ADMIN_TOOLSETS);
        CONFIGURABLE_TOOLSETS = Set.copyOf(names);
    }


    public enum Tier {
        OWNER,
        ADMIN
    }


    public static boolean isKnown(String name) {
        return CONFIGURABLE_TOOLSETS.contains(name);
    }


    public static Tier tierOf(String name) {
        if (OWNER_TOOLSETS.contains(name)) {
            return Tier.OWNER;
        }
        if (ADMIN_TOOLSETS.contains(name)) {
            return Tier.ADMIN;
        }
        throw new IllegalArgumentException("unknown toolset");
    }


    public static boolean requiresPrivate(String name) {
        return PRIVATE_ONLY_TOOLSETS.contains(name);
    }


    public static boolean mayEdit(CurrentUser user, Agent agent, String name) {
        return tierOf(name) == Tier.OWNER
            ? (user.isAdmin() || Objects.equals(user.id(), agent.ownerUserId()))
            : user.isAdmin();
    }


    /**
     * 요청자가 보낸 전체 목록을 검사하고 Hermes에 저장할 목록을 계산한다.
     *
     * <p>그 에이전트에 붙은 커넥터의 MCP 서버 이름은 목록 끝에 늘 더한다(ADR-20261204 / connector-binding). 대시보드는 그 이름이 빠진 목록을 거절한다.
     * 요청에 그 이름이 들어와도 모르는 이름으로 거절하지 않는다. 화면이 읽은 목록을 그대로 돌려보낼 수 있다.
     * 이전 화면이나 숨김 설정이 남긴 내장 위임 이름은 저장할 목록에서 뺀다.
     *
     * @param connectorServers 그 에이전트에 붙은 커넥터의 MCP 서버 이름
     */
    public static List<String> requestedForWrite(
        CurrentUser user,
        Agent agent,
        List<String> requested,
        List<String> currentlyEnabled,
        Set<String> connectorServers) {
        if (requested == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "enabled toolsets are required");
        }
        LinkedHashSet<String> requestedSet = new LinkedHashSet<>();
        for (String name : requested) {
            if (name != null && (connectorServers.contains(name) || PRODUCT_PAGE.equals(name) || DELEGATION.equals(name))) {
                continue;
            }
            if (name == null
                || name.isBlank()
                || MEMORY.equals(name)
                || CONTROL_PLANE_MCP.equals(name)
                || !isKnown(name)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "the requested toolset is not allowed");
            }
            if (!requestedSet.add(name)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "a toolset was requested more than once");
            }
        }

        Set<String> current = Set.copyOf(currentlyEnabled);
        for (String name : ADMIN_TOOLSETS) {
            if (!mayEdit(user, agent, name) && requestedSet.contains(name) != current.contains(name)) {
                throw new ApiException(ErrorCode.FORBIDDEN, "this toolset requires an admin");
            }
        }

        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String name : requestedSet) {
            if (mayEdit(user, agent, name)) {
                result.add(name);
            }
        }
        for (String name : ADMIN_TOOLSETS) {
            if (!mayEdit(user, agent, name) && current.contains(name)) {
                result.add(name);
            }
        }
        if (agent.visibility() == AgentVisibility.GROUP && result.stream().anyMatch(AgentToolPolicy::requiresPrivate)) {
            throw new ApiException(
                ErrorCode.AGENT_TOOLS_REQUIRE_PRIVATE, "these toolsets require a private agent");
        }
        result.add(CONTROL_PLANE_MCP);
        if (agent.acceptsAttachments()
            && currentlyEnabled.contains(ATTACHMENT_INSPECTION)) {
            result.add(ATTACHMENT_INSPECTION);
        }
        result.addAll(connectorServers);
        result.remove(DELEGATION);
        return List.copyOf(result);
    }


    /**
     * Control Plane 이 정하는 내부 toolset 인가. 화면에 보이지 않고 분류하지 못한 도구로도 알리지 않는다.
     */
    public static boolean isInternal(String name) {
        return ATTACHMENT_INSPECTION.equals(name) || PRODUCT_PAGE.equals(name);
    }


    public static boolean hasPrivateOnlyToolset(List<String> enabled) {
        return enabled.stream().anyMatch(AgentToolPolicy::requiresPrivate);
    }


    /**
     * 사용자별 실행 공간에서 도는 셸·파일·사진 toolset 이 하나라도 켜졌는가(ADR-091).
     */
    public static boolean hasSandboxToolset(List<String> enabled) {
        return enabled.stream().anyMatch(SANDBOX_TOOLSETS::contains);
    }


    /**
     * 첫 로그인의 기본 도구로 둘 수 있는가. 주인 등급이거나 실행 공간에서만 도는 도구다.
     *
     * <p>{@code browser}, {@code session_search} 같은 나머지 관리자 등급은 실행 공간 밖에서 돌아 기본값이 될 수 없다.
     * {@code session_search} 는 다른 profile 의 대화까지 읽는다.
     */
    public static boolean allowedAsDefault(String name) {
        return OWNER_TOOLSETS.contains(name) || SANDBOX_TOOLSETS.contains(name);
    }


    /** 기본 도구 가운데 켜지 못하면 Control Plane 이 스스로 다시 켜는 것만 고른다. */
    public static List<String> retriedDefaults(List<String> defaults) {
        return defaults.stream().filter(RETRIED_DEFAULTS::contains).toList();
    }


    /**
     * 사용자별 실행 공간에서 도는 셸·파일·사진 toolset 을 뺀 목록이다. 실행 공간이 없는 profile 에 기본 도구를 켤 때 쓴다.
     */
    public static List<String> withoutSandboxToolsets(List<String> names) {
        return names.stream().filter(name -> !SANDBOX_TOOLSETS.contains(name)).toList();
    }


    /**
     * 연결을 붙일 때 셸과 파일 접근 위험을 알려야 하는 도구가 켜졌는가.
     */
    public static boolean hasShellOrFileToolset(List<String> enabled) {
        return enabled.stream().anyMatch(SHELL_TOOLSETS::contains);
    }


    /** 실행 공간에서 셸 명령과 파일에 닿는 셸 계열({@code terminal}, {@code file}, {@code code_execution})인가. */
    public static boolean isShellToolset(String name) {
        return SHELL_TOOLSETS.contains(name);
    }
}
