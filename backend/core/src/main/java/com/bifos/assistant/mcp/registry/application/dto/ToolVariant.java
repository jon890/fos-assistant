package com.bifos.assistant.mcp.registry.application.dto;

import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import java.util.List;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

/**
 * 지금 설정에서 도구 하나의 정의가 {@code McpTool} 과 인자 record 에서 달라지는 부분이다. 비운 칸은 그대로 쓴다.
 *
 * @param lead 대신 쓸 영어 요지
 * @param instructions 이 순서로 빈칸 하나를 두고 이을 지시문 파일 이름. 비우면 도구 이름의 파일 하나다. 설명을 DB 로 옮긴 도구는 쓰지 못한다
 * @param schema 대신 쓸 인자 스키마의 파일 이름. {@code resources/mcp/schemas/<이름>.json} 이다. 받지 않는 칸은 도구 메서드가 인자 오류로 거절한다
 * @param fills 지시문의 자리에 넣을 값. 파일의 자리는 {@code {이름}}, DB 로 옮긴 글의 자리는 {@code {{이름}}} 이다
 * @param shared DB 로 옮긴 설명의 자리에 넣을, 다른 도구와 함께 쓰는 지시문. 그 글의 자리도 {@code fills} 로 채운다
 * @param parts DB 로 옮긴 설명에서 이 순서로 이을 문장의 이름. 문장이 있는 선언은 꼭 고르고 없는 선언은 비운다
 * @param leadPart DB 로 옮긴 설명에서 머리의 요지 대신 영어 요지로 쓸 문장의 이름
 */
@Builder
public record ToolVariant(@Nullable String lead, List<String> instructions, @Nullable String schema, List<Fill> fills, List<Shared> shared, List<String> parts,
    @Nullable String leadPart) {


    /** 설정에 따라 달라지지 않는 도구의 값이다. */
    public static final ToolVariant FIXED = builder().build();

    /** 지시문의 자리 하나다. */
    public record Fill(String name, String value) {
    }

    /** 다른 도구와 함께 쓰는 지시문과 그 글을 넣을 자리다. */
    public record Shared(String name, InstructionDeclaration declaration) {
    }


    public ToolVariant {
        instructions = instructions == null ? List.of() : List.copyOf(instructions);
        fills = fills == null ? List.of() : List.copyOf(fills);
        shared = shared == null ? List.of() : List.copyOf(shared);
        parts = parts == null ? List.of() : List.copyOf(parts);
    }


    /** 자리에 초를 넣는다. */
    public static List<Fill> fill(String name, long value) {
        return List.of(new Fill(name, String.valueOf(value)));
    }
}
