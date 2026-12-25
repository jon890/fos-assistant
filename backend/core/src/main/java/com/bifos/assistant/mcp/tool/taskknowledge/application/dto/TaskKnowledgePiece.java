package com.bifos.assistant.mcp.tool.taskknowledge.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.LocalDate;
import java.util.List;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 읽은 작업 지식 하나다. */
public sealed interface TaskKnowledgePiece {

    @RequiredArgsConstructor
    enum Source {
        PERSONAL("personal"),
        SHARED("shared"),
        /** 공용 원문이 아직 없는 사이트다. */
        UNREGISTERED("unregistered");


        private final String wire;


        @JsonValue
        public String wire() {
            return wire;
        }
    }

    /**
     * 사이트가 없는 일의 개인 문서다.
     *
     * @param lastUsedOn 쓴 적이 없으면 null 이고 그대로 준다
     */
    record Topic(Source source, @JsonProperty("item_id") Long itemId, int revision, String ref, String title, String body, @Nullable LocalDate lastUsedOn)
        implements
            TaskKnowledgePiece {
    }

    /**
     * 사이트의 절 하나나 절 목록이다. 없는 칸은 빠진다.
     *
     * @param section 절의 key. 목록이면 null
     * @param overlay 이 사용자가 그 절에서 고른 것
     * @param pending 이 사용자가 찾았거나 말해 준 검토 전의 길
     * @param sections 절 목록. 절 하나를 읽었으면 null
     * @param overlays 본문 전체를 줄 때 절마다 고른 것
     * @param pendings 본문 전체를 줄 때 절마다 검토 전의 길
     * @param unplaced 공용 절이 없어진 고른 것
     * @param overlayUnavailable 고른 것을 지금 읽지 못했으면 참, 아니면 null
     */
    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Site(Source source, @Nullable String ref, String site, @Nullable String section, @Nullable String title, @Nullable String body,
        @Nullable Overlay overlay, @Nullable Pending pending, @Nullable List<Section> sections, @Nullable List<Overlay> overlays,
        @Nullable List<Pending> pendings, @Nullable List<Overlay> unplaced, @JsonProperty("overlay_unavailable") @Nullable Boolean overlayUnavailable)
        implements
            TaskKnowledgePiece {
    }

    /** 절 목록의 한 줄이다. 고른 것과 검토 전의 길은 있을 때만 참으로 표시한다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Section(String section, String title, @Nullable Boolean pending, @Nullable Boolean overlay) {
    }

    /** @param section 여러 절을 함께 줄 때만 있다 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Overlay(@Nullable String section, String ref, int revision, String body) {
    }

    /** @param section 여러 절을 함께 줄 때만 있다 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Pending(@Nullable String section, String ref, String body) {
    }
}
