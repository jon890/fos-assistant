package com.bifos.assistant.mcp.tool.mediaobservation.application.dto;

import com.bifos.assistant.chat.attachment.application.dto.MediaObservationPage;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** @param nextAfterAssetId 더 있으면 다음에 넘길 첨부 번호 */
public record MediaObservationsFound(List<MediaObservationItem> items, @Nullable String nextAfterAssetId) {

    public static MediaObservationsFound of(MediaObservationPage page) {
        return new MediaObservationsFound(page.items().stream().map(MediaObservationItem::of).toList(), page.nextAfterAssetId());
    }
}
