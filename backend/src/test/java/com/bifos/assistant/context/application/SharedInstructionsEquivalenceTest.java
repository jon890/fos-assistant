package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.testsupport.TestContextAssemblers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 고친 절이 없는 그룹의 공통 지침이 절 목록으로 바꾸기 전 main 의 글과 글자까지 같은지 본다. 기대값은 바꾸기 전 코드로 잰 SHA-256 이다.
 *
 * <p>기본값을 고치는 PR 마다 깨지므로 PR1 의 동등성 확인에만 쓰고 같은 PR 에서 지운다({@code docs/features/admin/shared-instructions/design.md} 의
 * 「검증 전략」).
 */
class SharedInstructionsEquivalenceTest {

    @ParameterizedTest
    @CsvSource({
        "CONVERSATION, d017ddd5033daacc8de56715eb01ec26959a0048d1ab759950b938086062ff01, 10160",
        "SCHEDULED, 2fc18250479df92ed4498044bcab2053854bcc57d03a37e0f3e6b9a7e31b9c33, 8022",
        "PROACTIVE, 69a5569704828389a89a3cb1c2091343f3b41bc6b8e3af38d9492e61eabd8284, 7448"})
    @DisplayName("줄이 없는 그룹의 세 범위 글이 바꾸기 전 글과 같다")
    void sameAsBeforeSplit(InstructionScope scope, String sha256, int chars) throws NoSuchAlgorithmException {
        // 공통 지침 조립은 기억 쪽 의존을 쓰지 않는다
        ContextAssembler assembler = new ContextAssembler(null, null, null, null, null, TestContextAssemblers.sharedDefaults());

        String instructions = assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();

        assertThat(instructions).hasSize(chars);
        assertThat(HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(instructions.getBytes(StandardCharsets.UTF_8)))).isEqualTo(sha256);
    }
}
