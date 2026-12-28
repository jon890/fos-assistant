package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentToolPolicy;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 도구 등급과 비공개 제약을 한곳에서 판정하는지 본다. */
class AgentToolPolicyTest {

    private static final CurrentUser OWNER = new CurrentUser(1L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private static final CurrentUser ADMIN = new CurrentUser(2L, "admin@example.com", "관리자", 1L, UserRole.ADMIN);


    @Test
    @DisplayName("주인은 주인 등급을 켜고 기억 MCP는 항상 남는다")
    void ownerEnablesOwnerTierAndMemoryMcpAlwaysStays() {
        List<String> result = AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("web"), List.of(), Set.of());

        assertThat(result).containsExactly("web", AgentToolPolicy.CONTROL_PLANE_MCP);
    }


    @Test
    @DisplayName("내부 원본 조회 도구는 사용자 설정과 스킬 발행 뒤에도 유지한다")
    void internalOriginalInspectionSurvivesUserToolAndSkillPublishUpdates() {
        List<String> result = AgentToolPolicy.requestedForWrite(
            OWNER,
            agent(),
            List.of("web", "skills"),
            List.of("fos-assistant", "fos-attachments"),
            Set.of());
        assertThat(result).contains("fos-attachments");
        assertThat(AgentToolPolicy.isKnown("fos-attachments")).isFalse();
    }


    @Test
    @DisplayName("상품 페이지 toolset 은 요청에서 받지 않는다. 화면이 읽은 목록을 그대로 돌려보내도 거절하지 않는다")
    void productPageIsDerivedNotRequested() {
        List<String> result = AgentToolPolicy.requestedForWrite(
            OWNER,
            agent(),
            List.of(AgentToolPolicy.PRODUCT_PAGE),
            List.of("web", AgentToolPolicy.PRODUCT_PAGE),
            Set.of());

        assertThat(result).containsExactly(AgentToolPolicy.CONTROL_PLANE_MCP);
        assertThat(AgentToolPolicy.isKnown(AgentToolPolicy.PRODUCT_PAGE)).isFalse();
        assertThat(AgentToolPolicy.isInternal(AgentToolPolicy.PRODUCT_PAGE)).isTrue();
    }


    @Test
    @DisplayName("MEMBER 주인은 셸, 파일, 코드 실행, 그림 만들기, 동영상 만들기를 켜고 다시 끈다")
    void memberOwnerTogglesSandboxTools() {
        List<String> sandboxTools = List.of("terminal", "file", "code_execution", "image_gen", "video_gen");
        for (String name : sandboxTools) {
            assertThat(AgentToolPolicy.tierOf(name)).as(name).isEqualTo(AgentToolPolicy.Tier.OWNER);
        }

        assertThat(AgentToolPolicy.requestedForWrite(
            OWNER, agent(), sandboxTools, List.of(), Set.of()))
                .containsExactly("terminal", "file", "code_execution", "image_gen", "video_gen", AgentToolPolicy.CONTROL_PLANE_MCP);
        assertThat(AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("web"), sandboxTools, Set.of()))
                .containsExactly("web", AgentToolPolicy.CONTROL_PLANE_MCP);
    }


    @Test
    @DisplayName("주인이 아닌 MEMBER 는 주인 등급도 바꾸지 못한다")
    void otherMemberCannotChangeOwnerTier() {
        CurrentUser other = new CurrentUser(3L, "other@example.com", "다른 사람", 1L, UserRole.MEMBER);

        assertThat(AgentToolPolicy.mayEdit(other, agent(), "terminal")).isFalse();
        assertThat(AgentToolPolicy.mayEdit(OWNER, agent(), "terminal")).isTrue();
        assertThat(AgentToolPolicy.mayEdit(ADMIN, agent(), "terminal")).isTrue();
    }


    @Test
    @DisplayName("주인은 격리 장치가 없는 관리자 등급을 새로 켤 수 없다")
    void ownerCannotNewlyEnableAdminTier() {
        for (String name : List.of(
            "session_search", "homeassistant", "spotify", "discord", "browser", "computer_use", "tts", "cronjob")) {
            assertThat(AgentToolPolicy.tierOf(name)).as(name).isEqualTo(AgentToolPolicy.Tier.ADMIN);
            assertThatThrownBy(() -> AgentToolPolicy.requestedForWrite(
                OWNER, agent(), List.of(name), List.of(), Set.of()))
                    .as(name)
                    .isInstanceOf(ApiException.class)
                    .extracting(ex -> ((ApiException)ex).code())
                    .isEqualTo(ErrorCode.FORBIDDEN);
        }
    }


    @Test
    @DisplayName("실행 공간 밖에서 파일을 쓰는 tts 는 관리자만 켜고, 이미 켜진 tts 는 주인이 다른 도구를 바꿔도 남는다")
    void textToSpeechIsAdminTierAndSurvivesOwnerSave() {
        assertThat(AgentToolPolicy.tierOf("tts")).isEqualTo(AgentToolPolicy.Tier.ADMIN);
        assertThat(AgentToolPolicy.allowedAsDefault("tts")).isFalse();
        assertThatThrownBy(() -> AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("tts"), List.of(), Set.of()))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("web", "tts"), List.of("tts"), Set.of()))
                .contains("web", "tts");
    }


    @Test
    @DisplayName("주인은 이미 켜진 관리자 등급도 끌 수 없다")
    void ownerCannotDisableAlreadyEnabledAdminTier() {
        assertThatThrownBy(() -> AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of(), List.of("browser"), Set.of()))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }


    @Test
    @DisplayName("관리자는 관리자 등급을 켤 수 있다")
    void adminCanEnableAdminTier() {
        assertThat(AgentToolPolicy.requestedForWrite(
            ADMIN, agent(), List.of("browser"), List.of(), Set.of()))
                .containsExactly("browser", AgentToolPolicy.CONTROL_PLANE_MCP);
    }


    @Test
    @DisplayName("memory와 모르는 이름은 거절한다")
    void rejectsMemoryAndUnknownNames() {
        assertThatThrownBy(() -> AgentToolPolicy.requestedForWrite(
            ADMIN, agent(), List.of("memory"), List.of(), Set.of()))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> AgentToolPolicy.requestedForWrite(
            ADMIN, agent(), List.of("unknown"), List.of(), Set.of()))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }


    @Test
    @DisplayName("새 profile 의 틀에 실행 공간 도구나 실행 공간 밖의 위험한 도구가 켜져 있으면 안전하지 않다")
    void unsafeTemplateToolsets() {
        for (String name : List.of("terminal", "file", "code_execution", "vision", "image_gen", "video_gen", "browser", "computer_use", "session_search")) {
            assertThat(AgentToolPolicy.hasUnsafeTemplateToolset(List.of("web", name))).as(name).isTrue();
        }
        assertThat(AgentToolPolicy.hasUnsafeTemplateToolset(List.of("web", "skills", "todo"))).isFalse();
    }


    @Test
    @DisplayName("지난 대화 검색은 관리자만 켠다")
    void pastConversationSearchIsAdminOnly() {
        assertThatThrownBy(() -> AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("session_search"), List.of(), Set.of()))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(AgentToolPolicy.requestedForWrite(
            ADMIN, agent(), List.of("session_search"), List.of(), Set.of()))
                .containsExactly("session_search", AgentToolPolicy.CONTROL_PLANE_MCP);
    }


    @Test
    @DisplayName("지난 대화 검색이 이미 켜져 있으면 주인은 끄지 못하고 관리자만 끈다")
    void onlyAdminDisablesPastSearch() {
        assertThat(AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("session_search", "web"), List.of("session_search"), Set.of()))
                .contains("session_search", "web");
        assertThatThrownBy(() -> AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("web"), List.of("session_search"), Set.of()))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(AgentToolPolicy.requestedForWrite(
            ADMIN, agent(), List.of("web"), List.of("session_search"), Set.of()))
                .containsExactly("web", AgentToolPolicy.CONTROL_PLANE_MCP);
    }


    @Test
    @DisplayName("붙은 커넥터 서버 이름은 목록 끝에 더하고 요청에 들어와도 거절하지 않는다")
    void appendsConnectorServersAndAcceptsThemInRequest() {
        Set<String> servers = Set.of("demo");

        assertThat(AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("web"), List.of("web"), servers))
                .containsExactly("web", AgentToolPolicy.CONTROL_PLANE_MCP, "demo");
        assertThat(AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("demo", "web"), List.of("web", "demo"), servers))
                .containsExactly("web", AgentToolPolicy.CONTROL_PLANE_MCP, "demo");
        assertThatThrownBy(() -> AgentToolPolicy.requestedForWrite(
            OWNER, agent(), List.of("other"), List.of(), servers))
                .as("붙지 않은 서버 이름은 지금처럼 모르는 이름이다")
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }


    private static Agent agent() {
        return Agent.of(
            "tool-agent",
            "도구",
            "tool-profile",
            "http://example.test/p/tool-profile",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            1L);
    }
}
