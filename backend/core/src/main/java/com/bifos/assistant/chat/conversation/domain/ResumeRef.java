package com.bifos.assistant.chat.conversation.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

/**
 * 화면의 단추로 보낸 글이 어디서 왔는지다. 아침 브리핑 답 항목의 [이어 하기](resume-yesterday 설계 「다시 시키기(PR2)」), 할 일 보드 대기 카드의 [이어 하기]
 * (task-catalog 설계 「이어 하기(PR3)」), 지켜보기 결과 메시지의 이어서 하기(condition-watch 설계 「이어서 하기」), 할 일의 「지금 하기」 와 「다르게 하기」(card-statement
 * 설계 「두 번 누르기 막기」) 가운데 하나다.
 *
 * <p>대기 글({@link PendingMessage})과 저장한 글의 경계({@link SentParts.Part})가 같은 값을 들고 간다. 사용자 글은 담지 않고 번호와 열쇠만 담는다. 저장된
 * 칸이 반쯤 깨졌을 수 있어 생성자는 검증하지 않고, 읽는 쪽이 {@link #complete()} 로 거른 뒤 버린다. 생성자에서 던지면 그 칸 하나 때문에 대기 줄 전체를 읽지
 * 못한다. 비어 있는 칸은 저장하지 않아 브리핑 참조의 저장 모양은 그대로다.
 *
 * @param messageId 브리핑 답이나 지켜보기 결과 메시지 번호. 탭이면 null
 * @param itemId 그 답의 결과 블록 항목 {@code resume} 속성 값({@code r1} 부터). 지켜보기면 {@code watch}. 탭이면 null
 * @param catalog 탭의 하다 만 일. 브리핑이면 null
 * @param followUp 시작한 할 일의 공개 번호. 할 일이 아니면 null
 * @param proposed 비서가 쓴 제안의 시작 글이나 할 일의 글이면 참. 바깥 글 판정이 본다. 그 밖에는 null 이다
 * @param direction 사용자가 할 일의 「다르게 하기」 에 직접 적은 글이면 참. 직접 쓴 글로 센다. 그 밖에는 null 이다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResumeRef(Long messageId, String itemId, Catalog catalog, String followUp, Boolean proposed, Boolean direction) {


    /** 지켜보기 결과 메시지를 가리키는 {@code itemId} 다. 브리핑 항목 번호({@code r1})와 겹치지 않는다. */
    private static final String WATCH = "watch";

    /** 브리핑 답 항목의 참조다. */
    public ResumeRef(Long messageId, String itemId) {
        this(messageId, itemId, null, null, null, null);
    }


    /** 탭 카드의 참조다. */
    public static ResumeRef catalog(String lead, List<String> stops) {
        return new ResumeRef(null, null, new Catalog(lead, stops), null, null, null);
    }


    /** 할 일의 「지금 하기」 로 보낸 시작 글의 참조다. */
    public static ResumeRef followUp(UUID publicId) {
        return new ResumeRef(null, null, null, publicId.toString(), null, null);
    }


    /** 비서가 스스로 낸 제안의 「지금 바로 진행하기」 로 보낸 시작 글의 참조다. 「다르게 하기」 로 보내는 할 일의 글도 비서가 썼으면 이것이다. */
    public static ResumeRef proposal(UUID publicId) {
        return new ResumeRef(null, null, null, publicId.toString(), true, null);
    }


    /** 할 일의 「다르게 하기」 에 사용자가 적은 글의 참조다. 할 일의 글과 다른 조각으로 보낸다. */
    public static ResumeRef direction(UUID publicId) {
        return new ResumeRef(null, null, null, publicId.toString(), null, true);
    }


    /** 지켜보기 결과 메시지의 참조다. */
    public static ResumeRef watch(Long messageId) {
        return new ResumeRef(messageId, WATCH, null, null, null, null);
    }


    /** 지켜보기 결과 메시지의 참조인가. */
    public boolean watch() {
        return catalog == null && WATCH.equals(itemId);
    }


    /** 브리핑 답 항목의 참조인가. */
    public boolean briefing() {
        return catalog == null && followUp == null && !watch();
    }


    /** 그 할 일의 「지금 하기」 나 「다르게 하기」 로 보낸 글인가. */
    public boolean startedFrom(UUID followUpId) {
        return followUpId.toString().equals(followUp);
    }


    /** 비서가 쓴 제안의 시작 글인가. 사용자가 눌러 보냈어도 사용자의 말로 보지 않는다. */
    public boolean writtenByAssistant() {
        return Boolean.TRUE.equals(proposed);
    }


    /** 사용자가 「다르게 하기」 에 직접 적은 글인가. */
    public boolean writtenByUser() {
        return Boolean.TRUE.equals(direction);
    }


    /** 종류에 맞는 칸이 모두 있고 종류는 하나뿐이다. */
    public boolean complete() {
        if (followUp != null) {
            return messageId == null && itemId == null && catalog == null && !followUp.isBlank();
        }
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
