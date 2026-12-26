package com.bifos.assistant.mcp.tool.browserlogin.application.dto;

import com.bifos.assistant.browser.login.application.dto.ValueFillRequest;
import com.bifos.assistant.mcp.browser.domain.LoginResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * {@code browser_secret_fill} 의 인자다. 값은 받지 않는다. 어느 칸에 어떤 종류의 값을 넣을지만 받는다.
 *
 * @param submitRef 넣은 뒤 누를 단추. 없으면 넣기만 한다
 * @param keepRef 켤 로그인 상태 유지 선택
 * @param loginResult 앞에 넣은 로그인의 결과
 */
public record BrowserValueFillArguments(
    @ToolField(schema = "browser_secret_fill_fields") JsonNode fields,
    @ToolField(name = "submit_ref", value = "값을 넣은 뒤 누를 단추의 ref. 없으면 넣기만 한다", blankAsAbsent = true) @Nullable String submitRef,
    @ToolField(name = "keep_ref", value = "켤 로그인 상태 유지 선택의 ref. 약관이나 마케팅 동의는 고르지 않는다", blankAsAbsent = true) @Nullable String keepRef,
    @ToolField(name = "login_result", value = "앞에 넣은 로그인의 결과를 화면에서 읽었을 때만 준다. signed_in 은 로그인된 화면, rejected 는 아이디나 비밀번호가 틀렸다는 화면이다", blankAsAbsent = true) @Nullable String loginResult) {


    private static final Pattern REF = Pattern.compile("(?:f[1-9][0-9]{0,5})?e[1-9][0-9]{0,3}");
    private static final Set<String> KINDS = Set.of("username", "password");

    public BrowserValueFillArguments {
        boolean valid = fields != null && fields.isArray() && !fields.isEmpty() && fields.size() <= KINDS.size()
            && fields.valueStream().allMatch(field -> field.isObject() && field.size() == 2 && ref(field.path("ref").asString(""))
                && KINDS.contains(field.path("kind").asString("")))
            && fields.valueStream().map(field -> field.path("kind").asString()).distinct().count() == fields.size()
            && (submitRef == null || ref(submitRef)) && (keepRef == null || ref(keepRef)) && (loginResult == null || LoginResult.known(loginResult));
        if (!valid) {
            throw new McpArgumentsRejected();
        }
    }


    private static boolean ref(String text) {
        return REF.matcher(text).matches();
    }


    public List<ValueFillRequest.Field> picked() {
        return fields.valueStream().map(field -> new ValueFillRequest.Field(field.path("ref").asString(), field.path("kind").asString())).toList();
    }


    /** 비서가 고른 요소 번호 전부다. */
    public List<String> refs() {
        return Stream.concat(picked().stream().map(ValueFillRequest.Field::ref), Stream.of(submitRef, keepRef).filter(ref -> ref != null)).toList();
    }
}
