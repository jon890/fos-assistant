package com.bifos.assistant.mcp.tool.mediaobservation.application.dto;

import com.bifos.assistant.chat.attachment.application.dto.MediaObservationView;
import com.bifos.assistant.chat.attachment.domain.type.ObservationProvenanceKind;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import org.jspecify.annotations.Nullable;

/**
 * 모델에게 주는 사진 관찰 하나다. 관찰의 칸에 출처를 얼마나 믿을 수 있는지를 더한다.
 *
 * @param sourceAssurance 관찰이 없거나 본문을 열 수 없으면 null
 */
@JsonPropertyOrder({"view", "sourceAssurance"})
public record MediaObservationItem(@JsonUnwrapped MediaObservationView view, @Nullable SourceAssurance sourceAssurance) {

    public static MediaObservationItem of(MediaObservationView view) {
        if (view.observation() == null || view.provenance() == null) {
            return new MediaObservationItem(view, null);
        }
        return new MediaObservationItem(view, view.provenance().kind() == ObservationProvenanceKind.USER_CORRECTION
            ? SourceAssurance.USER_CORRECTION : SourceAssurance.MODEL_UNVERIFIED);
    }


    public enum SourceAssurance {
        USER_CORRECTION,
        MODEL_UNVERIFIED
    }
}
