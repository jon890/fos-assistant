package com.bifos.assistant.chat.search.application.dto;

/** 지난 대화의 줄에 담을 글과, 원문을 잘랐는지다. */
public record PastLineText(String text, boolean cut) {
}
