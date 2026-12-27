package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.ToolDetailPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 도구의 {@code detail} 을 누구에게 싣는지 본다. */
class ToolDetailPolicyTest {

    private static final CurrentUser ADMIN = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser MEMBER = new CurrentUser(2L, "kid@example.com", "kid", 1L, UserRole.MEMBER);


    @Test
    @DisplayName("ADMIN 역할은 공개하지 않는 도구도 본다")
    void adminSeesEvenNonPublicTools() {
        assertThat(ToolDetailPolicy.visibleTo(ADMIN, "terminal", true)).isTrue();
    }


    @ParameterizedTest
    @DisplayName("MEMBER 역할은 공개한 도구가 아니면 보지 못한다")
    @NullSource
    @ValueSource(
        strings = {
            "terminal",
            "mcp__fos_assistant__browser_simple_auth_request",
            "read_file",
            "mcp__fos_assistant__artifact_write",
            // 다른 서버가 붙인 같은 이름은 공개한 도구가 아니다.
            "mcp__other__web_search"
        })
    void memberCannotSeeNonPublicTools(String toolName) {
        assertThat(ToolDetailPolicy.visibleTo(MEMBER, toolName, true))
            .as("MEMBER 역할에게 %s 의 detail 을 실으면 안 된다", toolName)
            .isFalse();
    }


    @ParameterizedTest
    @DisplayName("MEMBER 역할도 공개한 도구는 본다")
    // 브라우저 도구의 detail 은 사건 스트림이 버리고 서버가 적은 사이트 이름만 남는다(agent-browser 「PR4 도구 줄의 사이트 이름」)
    @ValueSource(strings = {"web_search", "vision_analyze", "browser_page_read", "mcp__fos_assistant__browser_page_screenshot"})
    void memberSeesPublicTools(String toolName) {
        assertThat(ToolDetailPolicy.visibleTo(MEMBER, toolName, true))
            .as("MEMBER 역할에게 %s 의 detail 을 실어야 한다", toolName)
            .isTrue();
    }


    @ParameterizedTest
    @DisplayName("읽은 페이지는 주소의 사이트 이름만 보이고 경로와 질의, 계정, port 는 보이지 않는다")
    @ValueSource(
        strings = {
            "https://shop.example.com",
            "https://shop.example.com/orders/20261227?token=abc#top",
            "HTTPS://user:secret@Shop.Example.com:8443/a@b",
            "https://shop.example.com/[가림]"
        })
    void pageReadShowsHostOnly(String address) {
        assertThat(ToolDetailPolicy.shown("web_extract", address, false)).isEqualTo("shop.example.com");
    }


    @ParameterizedTest
    @DisplayName("웹 주소가 아니거나 밖에서 열 수 없는 호스트, 잘린 호스트는 덧붙이지 않는다")
    @ValueSource(
        strings = {
            " ", "[가림]", "/srv/private/file", "file:///etc/hosts", "http://localhost/a", "http://10.0.0.1/a", "http://db.internal/a",
            "https://exam...", "https://exam…", "https://user:pass word@example.com/a"
        })
    void unreadableAddressShowsNothing(String address) {
        assertThat(ToolDetailPolicy.shown("web_extract", address, false)).isNull();
    }


    @Test
    @DisplayName("검색어는 개인 식별 값을 가려 보이고, 끝 사건에 실린 검색과 페이지 읽기의 결과는 보이지 않는다")
    void searchQueryIsMaskedAndResultsAreHidden() {
        assertThat(ToolDetailPolicy.shown("web_search", "dad@example.com 010-1234-5678 제주 날씨", false)).isEqualTo("[가림] [가림] 제주 날씨");
        assertThat(ToolDetailPolicy.shown("web_search", "검색 결과 글", true)).isNull();
        assertThat(ToolDetailPolicy.shown("web_extract", "https://example.com/a", true)).isNull();
    }


    @ParameterizedTest
    @DisplayName("저장할 때 통째로 가린 검색어는 가린 자리 글도 보이지 않는다")
    @ValueSource(strings = {"[가림]", "[도구 내용 가림: 12자]", "[긴 도구 내용 가림]", "[연결 도구 내용 가림]"})
    void wholeWithheldQueryShowsNothing(String stored) {
        assertThat(ToolDetailPolicy.shown("web_search", stored, false)).isNull();
    }


    @ParameterizedTest
    @DisplayName("명령과 파일 경로, 간편인증 판정, 다른 서버의 같은 이름 도구는 작업 과정 줄에 덧붙이지 않는다")
    @NullSource
    @ValueSource(
        strings = {
            "terminal", "read_file", "tool_call", "mcp__other__web_search", "mcp__other__web_extract",
            "mcp__fos_assistant__browser_simple_auth_request"
        })
    void hiddenToolsShowNothing(String toolName) {
        assertThat(ToolDetailPolicy.shown(toolName, "https://example.com/a", false)).isNull();
        assertThat(ToolDetailPolicy.shown(toolName, "https://example.com/a", true)).isNull();
    }


    @Test
    @DisplayName("브라우저 도구는 서버가 끝 사건에 적은 사이트 이름을 보인다")
    void browserShowsRecordedSite() {
        assertThat(ToolDetailPolicy.shown("mcp__fos_assistant__browser_page_read", "shop.example.com", true)).isEqualTo("shop.example.com");
        assertThat(ToolDetailPolicy.shown("mcp__fos_assistant__browser_page_read", "shop.example.com", false)).isNull();
    }


    @Test
    @DisplayName("역할에 맞춘 detail 은 ADMIN 에게 원문을, MEMBER 에게 개인 식별 값을 가린 공개 도구의 글만 준다")
    void detailForMasksForMemberOnly() {
        assertThat(ToolDetailPolicy.detailFor(ADMIN, "terminal", "mail dad@example.com", false)).isEqualTo("mail dad@example.com");
        assertThat(ToolDetailPolicy.detailFor(MEMBER, "web_search", "dad@example.com 날씨", false)).isEqualTo("[가림] 날씨");
        assertThat(ToolDetailPolicy.detailFor(MEMBER, "terminal", "ls", false)).isNull();
    }
}
