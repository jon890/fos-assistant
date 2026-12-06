package com.bifos.assistant.shared.contract;

import com.atlassian.oai.validator.interaction.ApiOperationResolver;
import com.atlassian.oai.validator.interaction.response.ResponseValidator;
import com.atlassian.oai.validator.model.Request;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.LevelResolver;
import com.atlassian.oai.validator.report.MessageResolver;
import com.atlassian.oai.validator.report.ValidationReport;
import com.atlassian.oai.validator.schema.SchemaValidator;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.web.servlet.HandlerMapping;

/** MockMvc 응답의 상태와 본문을 Control Plane 계약에 대조한다. */
@Slf4j
public final class OpenApiResponseContract {

    private final Map<String, Operation> operations;
    private final ApiOperationResolver operationResolver;
    private final ResponseValidator responseValidator;
    private final OpenApiSseContract sseContract;


    OpenApiResponseContract(OpenAPI api) {
        var levels = LevelResolver.create()
            .withLevel("validation.response.body.schema.additionalProperties", ValidationReport.Level.WARN)
            .build();
        var messages = new MessageResolver(levels);
        if (api.getComponents() != null && api.getComponents().getSchemas() != null) {
            // 검증기는 응답 루트가 배열이면 배열 원소만 찾아가고 참조 대상 스키마의 추가 필드는 확인하지 않는다.
            api.getComponents().getSchemas().values().forEach(OpenApiResponseContract::checkExtraFields);
        }
        var schemaValidator = new SchemaValidator(api, messages);
        operations = ContractFiles.operations(api);
        operationResolver = new ApiOperationResolver(api, null, true);
        responseValidator = new ResponseValidator(schemaValidator, messages, api, List.of());
        sseContract = new OpenApiSseContract(schemaValidator);
    }


    private static void checkExtraFields(Schema<?> schema) {
        if (schema.getProperties() != null) {
            if (schema.getAdditionalProperties() == null && schema.getDiscriminator() == null) {
                schema.setAdditionalProperties(false);
            }
            schema.getProperties().values().forEach(OpenApiResponseContract::checkExtraFields);
        }
        if (schema.getItems() != null) {
            checkExtraFields(schema.getItems());
        }
    }


    public static ResultMatcher matchesContract(String tag) {
        return result -> ControlPlane.CONTRACT.check(result, tag);
    }


    private void check(MvcResult result, String tag) {
        List<String> warnings = validate(result.getRequest(), result.getResponse(), tag);
        warnings.forEach(warning -> log.warn("OpenAPI 응답에 계약 밖 필드가 있다: {}", warning));
    }


    List<String> validate(MockHttpServletRequest request, MockHttpServletResponse response, String tag) {
        String method = request.getMethod();
        String uri = request.getRequestURI().substring(request.getContextPath().length());
        String context = method + " " + uri + " (" + response.getStatus() + ")";
        var match = operationResolver.findApiOperation(contractPath(request, method, uri), Request.Method.valueOf(method));
        if (!match.isOperationAllowed()) {
            throw new AssertionError(context + "에 해당하는 계약 연산이 없다");
        }

        var operation = match.getApiOperation();
        var tags = operation.getOperation().getTags();
        if (tag != null && (tags == null || !tags.contains(tag))) {
            throw new AssertionError(context + "에 " + tag + " 계약 태그가 없다");
        }
        var adapted = SimpleResponse.Builder.status(response.getStatus());
        for (String name : response.getHeaderNames()) {
            adapted.withHeader(name, response.getHeaders(name));
        }
        byte[] body = response.getContentAsByteArray();
        if (body.length > 0) {
            if (response.getContentType() == null) {
                throw new AssertionError(context + " 응답에 Content-Type이 없다");
            }
            adapted.withBody(body);
        }

        List<String> warnings = new ArrayList<>();
        collect(responseValidator.validateResponse(adapted.build(), operation), context, warnings);
        if (response.getContentType() != null
            && MediaType.TEXT_EVENT_STREAM.isCompatibleWith(MediaType.parseMediaType(response.getContentType()))) {
            var content = responseFor(operation.getOperation(), response.getStatus()).getContent();
            var stream = content == null ? null : content.get(MediaType.TEXT_EVENT_STREAM_VALUE);
            sseContract.validate(stream, new String(body, StandardCharsets.UTF_8), context, warnings);
        }
        return warnings;
    }


    private String contractPath(MockHttpServletRequest request, String method, String uri) {
        // 여러 조각을 받는 Spring 변수는 실제 주소보다 계약의 경로 틀로 찾는다.
        if (request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String pattern
            && pattern.contains("{*")) {
            String key = ContractPaths.codeKey(method, pattern);
            for (var entry : operations.entrySet()) {
                String path = entry.getKey().substring(entry.getKey().indexOf(' ') + 1);
                if (entry.getKey().startsWith(method + " ")
                    && key.equals(ContractPaths.contractKey(method, path, entry.getValue()))) {
                    return path;
                }
            }
            throw new AssertionError(method + " " + pattern + "에 해당하는 계약 연산이 없다");
        }
        return uri;
    }


    private static ApiResponse responseFor(Operation operation, int status) {
        var responses = operation.getResponses();
        var exact = responses.get(Integer.toString(status));
        return exact != null ? exact : responses.getOrDefault(status / 100 + "XX", responses.getDefault());
    }


    static void collect(ValidationReport report, String context, List<String> warnings) {
        if (report.hasErrors()) {
            throw new AssertionError(context + " OpenAPI 응답 계약 위반: "
                + report.getMessages().stream().map(message -> message.getKey() + " " + message.getMessage()).toList());
        }
        report.getMessages().stream()
            .filter(message -> message.getLevel() == ValidationReport.Level.WARN)
            .map(message -> context + " " + message.getMessage())
            .forEach(warnings::add);
    }


    private static final class ControlPlane {
        private static final OpenApiResponseContract CONTRACT = new OpenApiResponseContract(ContractFiles.load());
    }
}
