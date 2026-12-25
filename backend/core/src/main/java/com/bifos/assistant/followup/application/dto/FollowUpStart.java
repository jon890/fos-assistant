package com.bifos.assistant.followup.application.dto;

import java.util.UUID;

/**
 * 할 일의 「지금 하기」 를 누른 결과다.
 *
 * @param started 시작 글을 새로 넣었으면 참, 앞서 시작한 일이 끝나지 않았으면 거짓이다
 * @param conversationId 시작 글을 넣은 대화의 공개 식별자
 */
public record FollowUpStart(boolean started, UUID conversationId) {
}
