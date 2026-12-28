package com.bifos.assistant.mcp.tool.browserlogin.application.dto;

import com.bifos.assistant.browser.login.application.dto.ValueFillRequest;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import com.bifos.assistant.mcp.browser.domain.LoginResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolField;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** 브라우저에서 읽은 요소 번호와 값의 종류만 받는다. */
public record BrowserSecretFillArguments(
    @ToolField(minItems = 1, maxItems = 2) List<Field> fields,
    @ToolField(name = "submit_ref", pattern = REF) @Nullable String submitRef,
    @ToolField(name = "keep_ref", pattern = REF) @Nullable String keepRef,
    @ToolField(name = "login_result") @Nullable LoginResult loginResult,
    @ToolField("제출 또는 로그인 유지 단추를 누를 때의 결과다.") @Nullable MoneyPress money) {


    private static final String REF = "^e[1-9][0-9]{0,3}$";

    public BrowserSecretFillArguments {
        fields = List.copyOf(fields);
        var refs = refs(fields, submitRef, keepRef);
        if (refs.stream().distinct().count() != refs.size() || fields.stream().map(Field::kind).distinct().count() != fields.size()) {
            throw new McpArgumentsRejected();
        }
    }


    public List<ValueFillRequest.Field> picked() {
        return fields.stream().map(field -> new ValueFillRequest.Field(field.ref(), field.kind().wire)).toList();
    }


    public List<String> refs() {
        return refs(fields, submitRef, keepRef);
    }


    public List<PageStep> presses() {
        return Stream.of(submitRef, keepRef).filter(Objects::nonNull).map(PageStep::click).toList();
    }


    private static List<String> refs(List<Field> fields, String submit, String keep) {
        return Stream.concat(fields.stream().map(Field::ref), Stream.of(submit, keep).filter(Objects::nonNull)).toList();
    }


    public record Field(@ToolField(pattern = REF) String ref, Kind kind) {
    }

    public enum Kind {
        @JsonProperty("username")
        USERNAME("username"),
        @JsonProperty("password")
        PASSWORD("password");


        private final String wire;


        Kind(String wire) {
            this.wire = wire;
        }
    }
}
