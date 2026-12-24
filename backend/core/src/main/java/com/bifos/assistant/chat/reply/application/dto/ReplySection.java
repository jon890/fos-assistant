package com.bifos.assistant.chat.reply.application.dto;

import com.bifos.assistant.chat.attachment.application.dto.ExtraImage;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * 답장으로 집은 것을 실행 입력의 질문 앞에 넣을 구역이다(스펙 chat-reference REQ7).
 *
 * @param text 실제로 넣은 이미지의 이름표를 받아 구역 글을 만든다. 넣지 못한 것을 입력 이미지라고 적지 않게 하려는 것이다. 답장이 아니면
 * 빈 글이다
 * @param extras 함께 넣을 이미지
 * @param labels {@code extras} 의 같은 자리의 이름표
 */
public record ReplySection(Function<Set<String>, String> text, List<ExtraImage> extras, List<String> labels) {


    public static final ReplySection EMPTY = of("");

    /** 함께 넣을 이미지가 없는 구역이다. */
    public static ReplySection of(String text) {
        return new ReplySection(embedded -> text, List.of(), List.of());
    }


    /** 구역 뒤에 글을 붙인다. */
    public ReplySection append(String more) {
        return more.isEmpty() ? this : new ReplySection(embedded -> text.apply(embedded) + more, extras, labels);
    }
}
