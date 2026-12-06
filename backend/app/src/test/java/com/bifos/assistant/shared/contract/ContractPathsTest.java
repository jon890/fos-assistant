package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.parameters.PathParameter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 컨트롤러의 (메서드, 경로) 목록이 계약의 목록과 같은지, 그리고 서버가 API 문서를 내지 않는지 본다. */
@BackendIntegrationTest
class ContractPathsTest {

    /**
     * 메서드를 적지 않은 매핑 가운데 계약에 연산으로 적지 않는 것이다. 키는 `컨트롤러 클래스 이름 패턴` 이다.
     * 브라우저 중계의 `/**` 는 화면에서 온 요청이면 403, 아니면 404 를 내는 실패 전용 응답이라 외부가 기대고 부르는 연산이 아니다.
     */
    private static final Set<String> METHODLESS_ALLOWED = Set.of(
        "BrowserGatewayController /internal/browser-gateway/{token}/**");

    @Autowired
    WebApplicationContext context;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;


    @Test
    @DisplayName("컨트롤러의 경로와 메서드 목록이 계약과 같다")
    void codeAndContractPathsMatch() {
        Map<String, Operation> operations = ContractFiles.operations(ContractFiles.load());
        Set<String> contract = new TreeSet<>();
        operations.forEach((key, operation) -> {
            if (!Boolean.TRUE.equals(operation.getExtensions() == null ? null : operation.getExtensions().get("x-websocket"))) {
                int space = key.indexOf(' ');
                contract.add(ContractPaths.contractKey(key.substring(0, space), key.substring(space + 1), operation));
            }
        });

        Set<String> code = new TreeSet<>();
        List<String> methodless = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mapping.getHandlerMethods().entrySet()) {
            collect(entry.getKey(), entry.getValue(), code, methodless);
        }

        assertThat(methodless).as("메서드를 적지 않은 매핑은 허용 목록에만 둔다").isEmpty();
        assertThat(ContractPaths.diff(code, contract)).as("코드와 계약의 차이").isEmpty();
    }


    @Test
    @DisplayName("예전 API 문서와 Swagger UI 경로는 로그인한 요청에도 문서를 내지 않는다")
    void apiDocsAreGone() throws Exception {
        var mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (String path : List.of("/v3/api-docs", "/swagger-ui/index.html")) {
            mockMvc.perform(get(path).with(user("contract@example.test"))).andExpect(status().isNotFound());
        }
    }


    @Test
    @DisplayName("계약에 없는 경로를 코드에 더하면 차이로 잡는다")
    void detectsCodeOnlyPath() {
        assertThat(ContractPaths.diff(Set.of("GET /api/v1/a", "GET /api/v1/b"), Set.of("GET /api/v1/a")))
            .containsExactly("code-only GET /api/v1/b");
    }


    @Test
    @DisplayName("코드에서 지운 경로가 계약에 남으면 차이로 잡는다")
    void detectsContractOnlyPath() {
        assertThat(ContractPaths.diff(Set.of("GET /api/v1/a"), Set.of("GET /api/v1/a", "POST /api/v1/a")))
            .containsExactly("contract-only POST /api/v1/a");
    }


    @Test
    @DisplayName("경로 변수 이름은 비교하지 않고 자리만 비교한다")
    void ignoresVariableNames() {
        assertThat(ContractPaths.codeKey("GET", "/a/{id}")).isEqualTo(ContractPaths.codeKey("GET", "/a/{conversationId}"));
    }


    @Test
    @DisplayName("여러 조각을 받는 변수는 일반 변수와 다른 자리다")
    void multiSegmentIsDifferentFromSingle() {
        assertThat(ContractPaths.codeKey("GET", "/a/{*path}")).isNotEqualTo(ContractPaths.codeKey("GET", "/a/{path}"));
        var parameter = new PathParameter().name("path");
        parameter.addExtension("x-multi-segment", true);
        Operation operation = new Operation().addParametersItem(parameter);
        assertThat(ContractPaths.contractKey("GET", "/a/{path}", operation)).isEqualTo(ContractPaths.codeKey("GET", "/a/{*path}"));
        assertThat(ContractPaths.contractKey("GET", "/a/{path}", new Operation())).isNotEqualTo(ContractPaths.codeKey("GET", "/a/{*path}"));
    }


    private static void collect(RequestMappingInfo info, HandlerMethod handler, Set<String> code, List<String> methodless) {
        Set<String> patterns = info.getPathPatternsCondition() == null ? Set.of() : info.getPathPatternsCondition().getPatternValues();
        Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (String pattern : patterns) {
            if (!pattern.startsWith("/api/v1/") && !pattern.startsWith("/internal/")) {
                continue;
            }
            seen.put(pattern, true);
            if (methods.isEmpty()) {
                String key = handler.getBeanType().getSimpleName() + " " + pattern;
                if (!METHODLESS_ALLOWED.contains(key)) {
                    methodless.add(key);
                }
                continue;
            }
            for (RequestMethod method : methods) {
                code.add(ContractPaths.codeKey(method.name(), pattern));
            }
        }
    }
}
