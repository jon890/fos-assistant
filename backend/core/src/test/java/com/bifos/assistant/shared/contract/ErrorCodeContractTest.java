package com.bifos.assistant.shared.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.error.ErrorCode;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 계약의 오류 code 목록이 Java 의 오류 code 목록과 같은지 본다. */
class ErrorCodeContractTest {

    @Test
    @DisplayName("계약의 ErrorCode 값이 Java ErrorCode 의 이름 목록과 같다")
    void contractMatchesJavaErrorCodes() {
        Schema<?> schema = ContractFiles.load().getComponents().getSchemas().get("ErrorCode");
        List<String> contract = schema.getEnum().stream().map(Object::toString).toList();
        List<String> java = Arrays.stream(ErrorCode.values()).map(Enum::name).toList();

        assertThat(contract).containsExactlyInAnyOrderElementsOf(java);
    }
}
