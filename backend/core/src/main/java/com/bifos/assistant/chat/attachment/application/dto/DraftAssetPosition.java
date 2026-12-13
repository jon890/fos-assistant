package com.bifos.assistant.chat.attachment.application.dto;

/**
 * 원고 revision 이 참조한 사진 하나의 자리다. 사진 처리 사건에 넣으려고 원고 쪽이 넘긴다.
 *
 * @param position 블록 목록 안의 순서
 * @param attachmentId 첨부 번호
 */
public record DraftAssetPosition(int position, Long attachmentId) {
}
