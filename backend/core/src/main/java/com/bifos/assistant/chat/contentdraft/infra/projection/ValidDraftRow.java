package com.bifos.assistant.chat.contentdraft.infra.projection;

import com.bifos.assistant.chat.contentdraft.domain.entity.ContentDraft;
import com.bifos.assistant.chat.contentdraft.domain.entity.ContentDraftAsset;
import java.util.List;

/**
 * 유효한 revision 의 사진 참조와 그 원고다. 본문은 싣지 않는다.
 *
 * @param userId 지금 대화 주인
 */
public record ValidDraftRow(List<ContentDraftAsset> assets, ContentDraft draft, Long userId) {
}
