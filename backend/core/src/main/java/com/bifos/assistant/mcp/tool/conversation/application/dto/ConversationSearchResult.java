package com.bifos.assistant.mcp.tool.conversation.application.dto;

import com.bifos.assistant.chat.search.application.dto.PastAttachment;
import com.bifos.assistant.chat.search.application.dto.PastLineView;
import com.bifos.assistant.chat.search.application.dto.PastSearchResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.util.List;

/**
 * {@code conversation_search} 가 찾은 줄이다.
 *
 * @param searchedFrom 찾아본 첫날. 찾아본 줄이 없으면 null 이고 결과에도 null 로 넣는다
 * @param unreadable 읽지 못한 글의 수
 * @param nextCursor 이어 볼 자리. 없으면 결과에서 뺀다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ConversationSearchResult(
    List<Found> items, @JsonInclude(JsonInclude.Include.ALWAYS) LocalDate searchedFrom, int unreadable, String nextCursor) {

    /** @param link 화면에서 그 자리로 가는 링크. 없으면 결과에서 뺀다 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Found(long message, LocalDate day, ConversationSpeaker speaker, String excerpt, List<PastAttachment> attachments, String link) {
    }


    public static ConversationSearchResult of(PastSearchResult result) {
        return new ConversationSearchResult(result.items().stream().map(ConversationSearchResult::found).toList(), result.searchedFrom(),
            result.unreadable(), result.nextCursor());
    }


    private static Found found(PastLineView line) {
        return new Found(line.message(), line.at().toLocalDate(), ConversationSpeaker.of(line.fromUser()), line.text(), line.attachments(), line.link());
    }
}
