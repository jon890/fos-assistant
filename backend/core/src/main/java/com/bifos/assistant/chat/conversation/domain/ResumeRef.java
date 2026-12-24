package com.bifos.assistant.chat.conversation.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * [이어 하기] 로 보낸 글이 어디서 왔는지다. 아침 브리핑 답의 항목(resume-yesterday 설계 「다시 시키기(PR2)」)이거나 할 일 보드 대기 카드(task-catalog
 * 설계 「이어 하기(PR3)」)거나 지켜보기 결과 메시지(condition-watch 설계 「이어서 하기」)다.
 *
 * <p>대기 글({@link PendingMessage})과 저장한 글의 경계({@link SentParts.Part})가 같은 값을 들고 간다. 사용자 글은 담지 않고 번호와 열쇠만 담는다. 저장된
 * 칸이 반쯤 깨졌을 수 있어 생성자는 검증하지 않고, 읽는 쪽이 {@link #complete()} 로 거른 뒤 버린다. 생성자에서 던지면 그 칸 하나 때문에 대기 줄 전체를 읽지
 * 못한다. 비어 있는 칸은 저장하지 않아 브리핑 참조의 저장 모양은 그대로다.
 *
 * @param messageId 브리핑 답이나 지켜보기 결과 메시지 번호. 탭이면 null
 * @param itemId 그 답의 결과 블록 항목 {@code resume} 속성 값({@code r1} 부터). 지켜보기면 {@code watch}. 탭이면 null
 * @param catalog 탭의 하다 만 일. 브리핑이면 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResumeRef(Long messageId, String itemId, Catalog catalog) {


    /** 지켜보기 결과 메시지를 가리키는 {@code itemId} 다. 브리핑 항목 번호({@code r1})와 겹치지 않는다. */
    private static final String WATCH = "watch";

    /** 브리핑 답 항목의 참조다. */
    public ResumeRef(Long messageId, String itemId) {
        this(messageId, itemId, null);
    }


    /** 탭 카드의 참조다. */
    public static ResumeRef catalog(String lead, List<String> stops) {
        return new ResumeRef(null, null, new Catalog(lead, stops));
    }


    /** 지켜보기 결과 메시지의 참조다. */
    public static ResumeRef watch(Long messageId) {
        return new ResumeRef(messageId, WATCH, null);
    }


    /** 지켜보기 결과 메시지의 참조인가. */
    public boolean watch() {
        return catalog == null && WATCH.equals(itemId);
    }


    /** 브리핑 답 항목의 참조인가. */
    public boolean briefing() {
        return catalog == null && !watch();
    }


    /** 종류에 맞는 칸이 모두 있다. */
    public boolean complete() {
        if (catalog != null) {
            return messageId == null && catalog.complete();
        }
        return messageId != null && itemId != null && !itemId.isBlank();
    }


    /** 깨진 칸은 없는 것으로 읽는다. */
    public static ResumeRef readable(ResumeRef stored) {
        return stored != null && stored.complete() ? stored : null;
    }


    /**
     * 할 일 보드 대기 카드의 하다 만 일이다. 열쇠만 담는다.
     *
     * @param lead 대표 멈춤 열쇠
     * @param stops 그 일의 멈춤 열쇠
     */
    public record Catalog(String lead, List<String> stops) {

        boolean complete() {
            return lead != null && !lead.isBlank() && stops != null && !stops.isEmpty() && stops.stream().allMatch(key -> key != null
                && !key.isBlank());
        }
    }
}
