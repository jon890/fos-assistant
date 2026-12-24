package com.bifos.assistant.memory.presentation;

import com.bifos.assistant.shared.contract.memory.ForgetProvenanceKind;
import com.bifos.assistant.shared.contract.memory.MemoryScopeView;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 기억 화면이 보내는 요청의 형태다. 응답은 계약에서 만든 record 를 쓰고 {@link MemoryViews} 가 채운다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryDtos {
    /** {@code scope} 는 계약의 범위 값만 받는다. 서비스 공용 범위는 이 API 로 만들지 못한다. */
    public record CreateMemoryRequest(
        MemoryScopeView scope,
        @NotBlank @Size(max = 200) String title,
        @NotBlank String content,
        Boolean alwaysInject) {
    }

    /** 기억을 고친다. {@code expectedRevision} 은 화면이 읽은 버전 번호다. */
    public record UpdateMemoryRequest(
        @NotBlank String content, @NotNull Boolean alwaysInject, @NotNull Integer expectedRevision) {
    }

    /** 출처별 한꺼번에 지우기의 요청이다. 사람이 고르는 표시는 바깥 글과 사람이 묻지 않은 실행 둘이다. */
    public record ForgetByProvenanceRequest(@NotNull ForgetProvenanceKind kind) {
    }

    /** 출처별 지우기를 되돌릴 번호다. 지운 응답의 번호를 그대로 준다. */
    public record UndoForgetByProvenanceRequest(@NotNull @Size(max = 10000) List<@NotNull Long> ids) {
    }

    /** 문서를 만든다. 꺼내는 방식은 받지 않는다. 늘 SEARCH 다(ADR-057). */
    public record CreateDocumentRequest(
        @NotBlank String collection,
        @NotBlank String documentKey,
        @NotBlank @Size(max = 200) String title,
        @NotBlank @Size(max = 12000) String content) {
    }

    /** 문서를 고친다. {@code expectedRevision} 은 화면이 읽은 판 번호다. */
    public record UpdateDocumentRequest(
        @NotBlank @Size(max = 12000) String content,
        @NotNull Integer expectedRevision) {
    }

    public record PlaceDocumentRequest(@NotNull Integer expectedRevision) {
    }

}
