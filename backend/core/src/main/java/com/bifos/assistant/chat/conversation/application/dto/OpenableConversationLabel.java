package com.bifos.assistant.chat.conversation.application.dto;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** 요청자가 화면에서 열 수 있는 대화의 공개 번호와 읽을 수 있는 제목이다. */
public record OpenableConversationLabel(UUID publicId, @Nullable String title) {
}
