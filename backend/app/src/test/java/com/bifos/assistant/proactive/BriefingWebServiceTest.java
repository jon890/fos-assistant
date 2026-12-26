package com.bifos.assistant.proactive;

import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.task.config.BriefingWebProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.task.infra.TaskRepository;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.BriefingWebReads;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.infra.BriefingItems;
import com.bifos.assistant.task.presentation.BriefingController;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * 아침 브리핑의 웹 서비스 항목을 더하고 바꾸고 지운다(docs/features/proactive/briefing-personalization/spec.md 의 REQ5, REQ10). 주소와 사이트는 모두
 * 지어낸 값이다.
 */
@BackendIntegrationTest
class BriefingWebServiceTest extends EventWatchTestSupport {

    private static final String SITE = "example.com";
    private static final String CALENDAR = "https://calendar.example.com/home";
    private static final LoginMethod PROVIDER = LoginMethod.provider("예시로 로그인", "예시",
        List.of(new LoginMethod.Option("예시", "예시로 로그인"))).confirmedByUser();

    @Autowired
    TaskRepository taskRows;

    @Autowired
    ProactiveCheckRepository checkRows;

    @Autowired
    LiveProperties<BriefingWebProperties> webLimits;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    BriefingWebReads webSettings;

    @Autowired
    TaskFiring firing;

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    BriefingItems items;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    TextCipher cipher;

    @Autowired
    JsonMapper json;

    private Task task;
    private CurrentUserProvider currentUser;
    private MockMvc mvc;


    @BeforeEach
    void prepareBriefing() {
        primaries.make(user, newAgent(user));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        task = briefings.ensure(user.id()).orElseThrow();
        currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(user);
        mvc = MockMvcBuilders.standaloneSetup(new BriefingController(currentUser, briefings, webSettings, firing))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();
    }


    @AfterEach
    void cleanLogins() {
        jdbc.update("DELETE FROM browser_saved_login WHERE user_id = ?", user.id());
    }


    @Test
    @DisplayName("주소와 읽을 것으로 웹 서비스를 더하면 켜진 채 목록에 보이고, 읽을 것은 봉인해 저장되며, 끄고 고치고 지울 수 있다")
    void addsUpdatesAndDeletesWebService() throws Exception {
        String id = json.readTree(add(null, CALENDAR, "  오늘 일정과 내일 일정  ").andExpect(status().isOk())
            .andExpect(jsonPath("$.webServices.length()").value(1))
            .andExpect(jsonPath("$.webServices[0].name").value(SITE))
            .andExpect(jsonPath("$.webServices[0].url").value(CALENDAR))
            .andExpect(jsonPath("$.webServices[0].read").value("오늘 일정과 내일 일정"))
            .andExpect(jsonPath("$.webServices[0].enabled").value(true))
            .andExpect(jsonPath("$.webServices[0].loginRequired").value(false))
            .andReturn().getResponse().getContentAsString()).path("webServices").get(0).path("id").asString();
        if (cipher.enabled()) {
            assertThat(String.valueOf(jdbc.queryForMap("SELECT briefing_items FROM task WHERE id = ?", task.id()).get("briefing_items")))
                .as("주소와 읽을 것은 봉인한다").doesNotContain("calendar.example.com").doesNotContain("오늘 일정");
        }
        add(null, "https://news.example.org/today", "머리기사 세 개").andExpect(status().isOk())
            .andExpect(jsonPath("$.webServices.length()").value(2))
            .andExpect(jsonPath("$.webServices[0].id").value(id))
            .andExpect(jsonPath("$.webServices[1].name").value("example.org"));

        mvc.perform(patch("/api/v1/briefing/web-services/{id}", id).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.webServices[0].enabled").value(false))
            .andExpect(jsonPath("$.webServices[0].read").value("오늘 일정과 내일 일정"));
        mvc.perform(patch("/api/v1/briefing/web-services/{id}", id).contentType(MediaType.APPLICATION_JSON)
            .content("{\"read\":\" 이번 주 일정 \"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.webServices[0].enabled").value(false))
            .andExpect(jsonPath("$.webServices[0].read").value("이번 주 일정"));
        mvc.perform(patch("/api/v1/briefing/web-services/{id}", id).contentType(MediaType.APPLICATION_JSON).content("{\"read\":\"  \"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BRIEFING_WEB_READ_REQUIRED"));
        mvc.perform(get("/api/v1/briefing")).andExpect(status().isOk()).andExpect(jsonPath("$.webServices.length()").value(2));

        mvc.perform(delete("/api/v1/briefing/web-services/{id}", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.webServices.length()").value(1)).andExpect(jsonPath("$.webServices[0].name").value("example.org"));
        mvc.perform(delete("/api/v1/briefing/web-services/{id}", id)).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BRIEFING_WEB_SERVICE_NOT_FOUND"));
        mvc.perform(patch("/api/v1/briefing/web-services/{id}", "w00000000").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":true}"))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BRIEFING_WEB_SERVICE_NOT_FOUND"));
    }


    @Test
    @DisplayName("저장한 로그인 사이트로 더하면 주소가 없어도 그 사이트 첫 화면이 되고, 주소를 함께 주면 같은 등록 도메인일 때만 받는다")
    void addsFromSavedLoginSite() throws Exception {
        savedLogins.rememberProvider(user.id(), SITE, "login.example.com", PROVIDER);

        add(SITE, null, "오늘 일정").andExpect(status().isOk())
            .andExpect(jsonPath("$.webServices[0].url").value("https://example.com/"))
            .andExpect(jsonPath("$.webServices[0].name").value(SITE));
        add(SITE, CALENDAR, "오늘 일정").andExpect(status().isOk()).andExpect(jsonPath("$.webServices[1].url").value(CALENDAR));
        add(SITE, "https://calendar.example.org/home", "오늘 일정").andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BRIEFING_WEB_SITE_MISMATCH"));
    }


    @Test
    @DisplayName("다른 사용자의 저장한 로그인으로는 웹 서비스를 만들지 못하고, 다른 사용자의 웹 서비스는 보이지도 바뀌지도 지워지지도 않는다")
    void otherUsersLoginAndServicesAreOutOfReach() throws Exception {
        CurrentUser other = newUser();
        primaries.make(other, newAgent(other));
        savedLogins.rememberProvider(other.id(), SITE, "login.example.com", PROVIDER);
        try {
            add(SITE, null, "오늘 일정").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SAVED_LOGIN_NOT_FOUND"));
            mvc.perform(get("/api/v1/briefing")).andExpect(status().isOk()).andExpect(jsonPath("$.webServices").isEmpty());

            String id = json.readTree(add(null, CALENDAR, "오늘 일정").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("webServices").get(0).path("id").asString();
            when(currentUser.require()).thenReturn(other);
            mvc.perform(get("/api/v1/briefing")).andExpect(status().isOk()).andExpect(jsonPath("$.webServices").isEmpty());
            mvc.perform(patch("/api/v1/briefing/web-services/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"read\":\"남이 고친 글\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BRIEFING_WEB_SERVICE_NOT_FOUND"));
            mvc.perform(delete("/api/v1/briefing/web-services/{id}", id)).andExpect(status().isNotFound());
            when(currentUser.require()).thenReturn(user);
            mvc.perform(get("/api/v1/briefing")).andExpect(status().isOk())
                .andExpect(jsonPath("$.webServices[0].read").value("오늘 일정"));
        } finally {
            jdbc.update("DELETE FROM browser_saved_login WHERE user_id = ?", other.id());
        }
    }


    @Test
    @DisplayName("읽을 것이 비었거나 https 가 아니거나 공개 주소가 아니거나 OAuth 승인 주소이거나 길이 상한을 넘으면 더하지 못한다")
    void rejectsAddressesTheBrowserWouldNotOpen() throws Exception {
        add(null, CALENDAR, "   ").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BRIEFING_WEB_READ_REQUIRED"));
        add(null, "http://calendar.example.com/home", "오늘 일정").andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BRIEFING_WEB_NOT_HTTPS"));
        add(null, "https://localhost/home", "오늘 일정").andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BRIEFING_WEB_NOT_PUBLIC"));
        add(null, "https://192.0.2.10/home", "오늘 일정").andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("BRIEFING_WEB_NOT_PUBLIC"));
        add(null, "https://auth.example.com/oauth/authorize?client_id=a&redirect_uri=https%3A%2F%2Fb.example.com&response_type=code", "오늘 일정")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BRIEFING_WEB_NOT_PUBLIC"));
        add(null, CALENDAR, "가".repeat(2_001)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        add(null, "https://calendar.example.com/" + "a".repeat(2_001 - "https://calendar.example.com/".length()), "오늘 일정").andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        add(null, null, "오늘 일정").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/briefing")).andExpect(status().isOk()).andExpect(jsonPath("$.webServices").isEmpty());
    }


    @Test
    @DisplayName("플러그인이 맡는 사이트의 주소는 웹 서비스로 더하지 못한다")
    void rejectsSiteOwnedByPlugin() throws Exception {
        ConnectorSiteOwners owners = mock(ConnectorSiteOwners.class);
        when(owners.owner(user, CALENDAR)).thenReturn(Optional.of(new SiteOwner("event-notes", "메모", true, "/connectors/event-notes")));
        mvc = MockMvcBuilders
            .standaloneSetup(new BriefingController(currentUser, briefings, new BriefingWebReads(taskRows, items, checkRows, webLimits, transactions, savedLogins, owners, clock), firing))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("proactive"))
            .build();

        add(null, CALENDAR, "오늘 일정").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BRIEFING_WEB_OWNED_SITE"));
        add(null, "https://news.example.org/today", "머리기사").andExpect(status().isOk());
    }


    private ResultActions add(String site, String url, String read) throws Exception {
        var body = json.createObjectNode();
        if (site != null) {
            body.put("site", site);
        }
        if (url != null) {
            body.put("url", url);
        }
        body.put("read", read);
        return mvc.perform(post("/api/v1/briefing/web-services").contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }
}
