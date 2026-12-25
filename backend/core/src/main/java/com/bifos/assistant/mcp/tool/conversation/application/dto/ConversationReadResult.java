package com.bifos.assistant.mcp.tool.conversation.application.dto;

import com.bifos.assistant.chat.search.application.dto.PastAttachment;
import com.bifos.assistant.chat.search.application.dto.PastLineView;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.ZonedDateTime;
import java.util.List;

/** {@code conversation_read} 가 읽은 앞뒤 줄이다. 시간 순서다. */
public record ConversationReadResult(List<Line> lines) {

    /**
     * @param cut 긴 글을 잘랐으면 참이다. 자르지 않았으면 null 이고 결과에서 뺀다
     * @param link 화면에서 그 자리로 가는 링크. 없으면 결과에서 뺀다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Line(long message, @JsonFormat(pattern = "yyyy-MM-dd HH:mm") ZonedDateTime at, ConversationSpeaker speaker, String text, Boolean cut,
        List<PastAttachment> attachments, String link) {
    }


    public static ConversationReadResult of(List<PastLineView> lines) {
        return new ConversationReadResult(lines.stream().map(ConversationReadResult::line).toList());
    }


    private static Line line(PastLineView line) {
        return new Line(line.message(), line.at(), ConversationSpeaker.of(line.fromUser()), line.text(), line.cut() ? true : null, line.attachments(), line.link());
    }
}
