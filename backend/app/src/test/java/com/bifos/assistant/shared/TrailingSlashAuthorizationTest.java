package com.bifos.assistant.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 관리자와 내부 API 의 경로 끝에 {@code /} 를 붙여 권한 규칙을 비켜 갈 수 없는지 실제 보안 필터와 함께 본다.
 *
 * <p>권한 규칙은 끝에 {@code /} 가 붙은 경로를 다른 경로로 본다. 컨트롤러가 그 경로까지 받으면 역할을 확인하는 규칙을 건너뛴다.
 * 경로 목록은 실제 매핑에서 꺼내므로 새 관리자와 내부 API 도 함께 본다.
 */
@BackendIntegrationTest
class TrailingSlashAuthorizationTest {

    private static final String ADMIN_PREFIX = "/api/v1/admin/";
    private static final String INTERNAL_PREFIX = "/internal/";
    private static final CurrentUser MEMBER = new CurrentUser(1L, "slash-member@example.com", "아이", 1L, UserRole.MEMBER);

    @Autowired
    WebApplicationContext context;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }


    @Test
    @DisplayName("관리자 API 는 끝에 / 를 붙여도 로그인하지 않은 요청과 MEMBER 의 요청이 컨트롤러에 닿지 않는다")
    void rejectsAdminPathsWithTrailingSlash() throws Exception {
        MvcResult withoutSlash = call(new Endpoint(HttpMethod.GET, ADMIN_PREFIX + "overview/monthly"), member());
        assertThat(withoutSlash.getHandler()).as("/ 가 없으면 컨트롤러까지 가서 역할로 거절된다").isInstanceOf(HandlerMethod.class);
        assertThat(withoutSlash.getResponse().getStatus()).isEqualTo(403);

        assertNeverReachesController(ADMIN_PREFIX);
    }


    @Test
    @DisplayName("내부 API 는 끝에 / 를 붙여도 로그인하지 않은 요청과 MEMBER 의 요청이 컨트롤러에 닿지 않는다")
    void rejectsInternalPathsWithTrailingSlash() throws Exception {
        assertNeverReachesController(INTERNAL_PREFIX);
    }


    private void assertNeverReachesController(String prefix) throws Exception {
        List<Endpoint> endpoints = endpointsWithTrailingSlash(prefix);
        assertThat(endpoints).isNotEmpty();
        List<String> reached = new ArrayList<>();
        for (Endpoint endpoint : endpoints) {
            for (RequestPostProcessor caller : List.of(anonymous(), member())) {
                MvcResult result = call(endpoint, caller);
                int status = result.getResponse().getStatus();
                if (result.getHandler() instanceof HandlerMethod || !List.of(401, 403, 404).contains(status)) {
                    reached.add(endpoint + " -> " + status);
                }
            }
        }
        assertThat(reached).as("끝에 / 를 붙여 컨트롤러에 닿거나 거절되지 않은 경로").isEmpty();
    }


    private MvcResult call(Endpoint endpoint, RequestPostProcessor caller) throws Exception {
        return mvc.perform(request(endpoint.method(), endpoint.path()).with(caller)).andReturn();
    }


    private List<Endpoint> endpointsWithTrailingSlash(String prefix) {
        List<Endpoint> endpoints = new ArrayList<>();
        mapping.getHandlerMethods().keySet().forEach(info -> {
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                if (!pattern.startsWith(prefix)) {
                    continue;
                }
                String target = pattern.replaceAll("\\{[^/]+}", "1") + "/";
                for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                    endpoints.add(new Endpoint(method.asHttpMethod(), target));
                }
            }
        });
        return endpoints;
    }


    private static RequestPostProcessor member() {
        return authentication(new UsernamePasswordAuthenticationToken(MEMBER, null, List.of()));
    }


    private record Endpoint(HttpMethod method, String path) {
    }
}
