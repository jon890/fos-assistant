package com.bifos.assistant.connector.action.domain;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 플러그인이 그 호출에서 사람에게 「내 브라우저」 화면을 넘긴 기록이다(ADR-20261111 / connector-handoff). 판정 줄의
 * {@code handoff_*} 칸으로 저장하고, 넘기지 않은 줄은 칸이 모두 비어 있다(판정 줄의 {@code handoff} 가 null).
 *
 * <p>플러그인 알림이 낸 넘기기는 {@code ConnectorHandoffRepository} 의 조건부 갱신으로 쓰고, 금융 승인의 결과 판정이 낸 결제와 탭 확인은
 * 잠근 승인 줄에 {@link ConnectorAction#handOff} 로 쓴다. 뜻은 {@code backend/docs/data-schema.md} 의
 * 「connector_action」 이 갖는다.
 */
@Embeddable
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ActionHandoff {

    @Enumerated(EnumType.STRING)
    @Column(name = "handoff_need", length = 20)
    private HandoffNeed need;

    /** 플러그인이 남긴 탭의 CDP target id 다. */
    @Column(name = "handoff_tab", length = 128)
    private String tab;

    @Column(name = "handoff_at")
    private Instant at;

    /** 카드를 닫은 시각이다. 카드의 단추나 같은 플러그인의 다음 호출이 닫는다. 열려 있으면 null 이다. */
    @Column(name = "handoff_closed_at")
    private Instant closedAt;

    /** 닫은 까닭이다. 열려 있거나 이 칸이 생기기 전에 닫았으면 null 이다. 닫을 때 {@code closedAt} 과 같은 갱신으로 적는다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "handoff_outcome", length = 20)
    private HandoffOutcome outcome;

    /**
     * 카드에 보일 한 줄이다. 비서가 멈춘 단계를 쓴 글(purchase-flow 설계 「PR1 구매 탭 허락」)이나 Control Plane 이 정한 확인 안내다. 승인 줄의 결과 글처럼
     * 봉인해 두고 {@code ConnectorActionBodies#handoffNote} 로 읽는다. 없으면 null 이다.
     */
    @Column(name = "handoff_note", length = 2048)
    private String note;

    @Column(name = "handoff_note_key_id")
    private Long noteKeyId;

    /**
     * 넘겨받은 화면의 한 줄에 보일 비서 글이다. 비서가 로그인 알림에 쓴 글을 {@link HandoffGuides#clean} 으로 자른 것이다(docs/features/browser/
     * handoff-screen/design.md 의 「서버의 비서 글(3번)」). 카드 제목과 알림에는 쓰지 않는다. 봉인해 두고 {@code ConnectorActionBodies#handoffGuide} 로
     * 읽는다. 없으면 null 이다.
     */
    @Column(name = "handoff_guide", length = 2048)
    private String guide;

    @Column(name = "handoff_guide_key_id")
    private Long guideKeyId;


    private ActionHandoff(HandoffNeed need, String tab, Instant at) {
        this.need = need;
        this.tab = tab;
        this.at = at;
    }


    /** 결과 판정이 적는 열린 넘기기다. 탭은 응답을 잃은 탭 확인이면 null 이다. */
    public static ActionHandoff open(HandoffNeed need, String tab, Instant at) {
        return new ActionHandoff(need, tab, at);
    }


    /**
     * 사람에게 넘기지 않고 탭만 적어 둔다. 승인한 주문서 채우기가 비서를 기다리는 동안 그 탭이다(purchase-flow 설계 「PR1 구매 탭 허락」).
     * 단계가 없어 넘기기 카드와 알림에 나오지 않는다.
     */
    public static ActionHandoff tabOnly(String tab, Instant at) {
        return new ActionHandoff(null, tab, at);
    }


    /** 카드에 보일 봉인한 한 줄을 적는다. 잠근 승인 줄의 넘기기에만 쓴다. */
    public ActionHandoff note(String stored, Long keyId) {
        this.note = stored;
        this.noteKeyId = keyId;
        return this;
    }


    /** 화면에 보일 봉인한 비서 글을 적는다. 막 적은 줄의 넘기기에만 쓴다. 열린 카드를 다시 쓸 때는 저장소의 조건부 갱신으로 덮는다. */
    public ActionHandoff guide(String stored, Long keyId) {
        this.guide = stored;
        this.guideKeyId = keyId;
        return this;
    }


    /** 사람이 대화로 답해 비서가 이어 가며 열린 넘기기를 닫는다. 잠근 승인 줄의 넘기기에만 쓴다. 이미 닫혔으면 그대로다. */
    public void closeByReply(Instant now) {
        close(now, HandoffOutcome.DONE);
    }


    /** 잠근 승인 줄에서 열린 넘기기를 닫는다. */
    public void close(Instant now, HandoffOutcome reason) {
        if (need != null && closedAt == null) {
            this.closedAt = now;
            this.outcome = reason;
        }
    }
}
