package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeLedger;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 끝난 실행의 일 종류를 저장된 사실로 정하는 규칙을 본다(응답 시간 추이 스펙 REQ2, DECISION3, DECISION20). */
@BackendIntegrationTest
class ResponseKindsTest {

    private static final String PROFILE = "response-kinds";
    private static final Instant T0 = Instant.parse("2026-12-08T04:00:00Z");

    @Autowired
    ResponseTimeLedger ledger;
    @Autowired
    AppUserRepository users;
    @Autowired
    JdbcTemplate jdbc;

    private ResponseTimeRows rows;
    private Long userId;


    @BeforeEach
    void setUp() {
        rows = new ResponseTimeRows(jdbc, PROFILE);
        rows.clear();
        jdbc.update("DELETE FROM app_user WHERE email = ?", "rt-kinds@example.com");
        userId = users.save(AppUser.of("rt-kinds@example.com", "종류", 1L, UserRole.ADMIN)).id();
    }


    @Test
    @DisplayName("도구를 쓰지 않은 turn 은 짧은 대화다")
    void noToolIsChat() {
        assertThat(kindOf(root())).isEqualTo("CHAT");
    }


    @Test
    @DisplayName("웹 검색만 쓴 turn 은 도구를 쓰는 답이다")
    void webSearchIsTool() {
        Long id = root();
        rows.tool(id, "TOOL_STARTED", "web_search", null, null, "c1");
        rows.tool(id, "TOOL_COMPLETED", "web_search", null, null, "c1");

        assertThat(kindOf(id)).isEqualTo("TOOL");
    }


    @Test
    @DisplayName("브라우저 도구와 다른 도구를 함께 쓰면 브라우저 일이고, 붙은 서버의 등록 이름도 끝 이름으로 본다")
    void browserWithOtherToolIsBrowser() {
        Long id = root();
        rows.tool(id, "TOOL_COMPLETED", "web_search", null, null, "c1");
        rows.tool(id, "TOOL_COMPLETED", "mcp__fos__browser_page_read", null, null, "c2");

        assertThat(kindOf(id)).isEqualTo("BROWSER");
    }


    @Test
    @DisplayName("중계 도구로 부른 브라우저 도구는 실제로 부른 이름으로 브라우저 일이다")
    void relayedBrowserToolIsBrowser() {
        Long id = root();
        rows.tool(id, "TOOL_STARTED", "tool_call", null, null, "c1");
        rows.tool(id, "TOOL_COMPLETED", "tool_call", "mcp__fos__browser_page_open", null, "c1");

        assertThat(kindOf(id)).isEqualTo("BROWSER");
    }


    @Test
    @DisplayName("막힌 브라우저 호출과 탭 목록만 본 것은 브라우저 일이 아니고 도구를 쓰는 답이다")
    void blockedOrListingIsNotBrowser() {
        Long id = root();
        rows.tool(id, "TOOL_STARTED", "browser_page_act", null, null, "c1");
        rows.tool(id, "TOOL_COMPLETED", "browser_page_act", null, "policy_blocked", "c1");
        rows.tool(id, "TOOL_COMPLETED", "browser_tabs", null, null, "c2");

        assertThat(kindOf(id)).isEqualTo("TOOL");
    }


    @Test
    @DisplayName("다른 에이전트에 맡기고 브라우저도 쓰면 맡긴 큰 작업이고, 판단 실행은 맡기기로 세지 않는다")
    void delegationWinsAndJudgeIsIgnored() {
        Long delegated = root();
        rows.tool(delegated, "TOOL_COMPLETED", "browser_page_read", null, null, "c1");
        Long child = rows.delegatedChild(userId, delegated, "SUCCEEDED", T0.plusSeconds(5));
        rows.markDelivered(child, T0.plusSeconds(5), delegated);
        Long judged = root();
        Long judge = rows.delegatedChild(userId, judged, "SUCCEEDED", T0.plusSeconds(5));
        jdbc.update("UPDATE agent_execution SET login_judge = true WHERE id = ?", judge);

        assertThat(kindOf(delegated)).isEqualTo("DELEGATED");
        assertThat(kindOf(judged)).isEqualTo("CHAT");
    }


    @Test
    @DisplayName("대화를 지워도 실행 줄과 사건이 남아 같은 종류로 정해진다")
    void deletedConversationKeepsKind() {
        Long id = root();
        rows.tool(id, "TOOL_COMPLETED", "browser_page_read", null, null, "c1");
        jdbc.update("UPDATE agent_execution SET conversation_id = NULL WHERE id = ?", id);

        assertThat(kindOf(id)).isEqualTo("BROWSER");
    }


    private Long root() {
        return rows.root(userId, 9_000L, "CHAT", "SUCCEEDED", "HIGH", T0, T0.plusSeconds(10));
    }


    private String kindOf(Long id) {
        ledger.settle(id);
        return rows.column(id, "response_kind");
    }
}
