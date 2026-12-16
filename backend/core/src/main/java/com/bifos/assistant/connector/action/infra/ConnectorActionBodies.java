package com.bifos.assistant.connector.action.infra;

import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ActionWaiting;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionBodyOpener;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 기존 사용자 데이터 key로 승인 줄의 본문을 저장하고 푼다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class ConnectorActionBodies implements ConnectorActionBodyOpener {
    private final TextCipher cipher;


    public boolean enabled() {
        return cipher.enabled();
    }


    public void sealArgs(ConnectorAction action, String plain) {
        var sealed = seal(action, "args_json", plain);
        action.sealArgs(sealed.content(), sealed.keyId());
        action.attachOpener(this);
    }


    public void sealResult(ConnectorAction action) {
        if (action.storedResultText() == null || action.resultKeyId() != null) {
            return;
        }
        var sealed = seal(action, "result_text", action.storedResultText());
        action.sealResult(sealed.content(), sealed.keyId());
        action.attachOpener(this);
    }


    /** 상태를 바꾸기 전에 봉인을 끝내 매핑된 칸에 결과 평문이 들어가지 않게 한다. */
    public void succeed(ConnectorAction action, String plain, Instant now) {
        var sealed = seal(action, "result_text", plain);
        action.succeed(sealed.content(), sealed.keyId(), now);
        action.attachOpener(this);
    }


    public void confirmUnknownPaid(ConnectorAction action, Instant now) {
        var sealed = seal(action, "result_text", "{\"status\":\"PURCHASE_CONFIRMED\"}");
        action.confirmUnknownPaid(sealed.content(), sealed.keyId(), now);
        action.attachOpener(this);
    }


    public void fail(ConnectorAction action, String errorCode, String plain, Instant now) {
        var sealed = plain == null ? new SealedText(null, null) : seal(action, "result_text", plain);
        action.fail(errorCode, sealed.content(), sealed.keyId(), now);
        action.attachOpener(this);
    }


    /**
     * 승인한 주문서 채우기가 claim 뒤 탭을 비서에게 넘겼다(docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」). 승인을
     * 끝내지 않고 비서를 기다린다. 탭은 단계 없는 넘기기로 적어 카드를 띄우지 않고, Control Plane 이 정한 비서 안내를 결과 글로 봉인한다.
     */
    public void awaitAgent(ConnectorAction action, String tab, String guide, Duration life, Instant now) {
        var sealed = seal(action, "result_text", guide);
        action.awaitHuman(ActionWaiting.AGENT, life, now);
        action.handOff(ActionHandoff.tabOnly(tab, now));
        action.sealResult(sealed.content(), sealed.keyId());
        action.attachOpener(this);
    }


    /** 열린 넘기기에 카드에 보일 한 줄을 봉인해 적는다. 넘기기가 없으면 아무것도 하지 않는다. */
    public void noteHandoff(ConnectorAction action, String plain) {
        if (action.handoff() != null && plain != null) {
            var sealed = seal(action, "handoff_note", plain);
            action.handoff().note(sealed.content(), sealed.keyId());
        }
    }


    /** 넘기기 카드에 보일 한 줄을 푼다. 없거나 풀지 못하면 null 이다. */
    public String handoffNote(ConnectorAction action) {
        var handoff = action.handoff();
        if (handoff == null || handoff.note() == null) {
            return null;
        }
        return handoff.noteKeyId() == null ? handoff.note() : open(action, "handoff_note", handoff.noteKeyId(), handoff.note());
    }


    /**
     * 넘기기에 화면에 보일 비서 글을 봉인해 적는다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」 3). 글이 없으면 앞 글을
     * 지운다. 다른 실행이 다시 쓰는 열린 카드에 앞 실행의 안내가 남지 않게 하려는 것이다. 넘기기가 없으면 아무것도 하지 않는다.
     */
    public void guideHandoff(ConnectorAction action, String plain) {
        if (action.handoff() == null) {
            return;
        }
        var sealed = plain == null ? new SealedText(null, null) : seal(action, "handoff_guide", plain);
        action.handoff().guide(sealed.content(), sealed.keyId());
    }


    /** 넘겨받은 화면에 보일 비서 글을 푼다. 없거나 풀지 못하면 null 이다. */
    public String handoffGuide(ConnectorAction action) {
        var handoff = action.handoff();
        if (handoff == null || handoff.guide() == null) {
            return null;
        }
        return handoff.guideKeyId() == null ? handoff.guide() : open(action, "handoff_guide", handoff.guideKeyId(), handoff.guide());
    }


    /** 결과를 모르는 줄에 커넥터가 선언한 코드와 재시도 식별자를 봉인해 남긴다. 결과 본문은 아니다. */
    public void unknown(ConnectorAction action, String plain, Instant now) {
        var sealed = seal(action, "result_text", plain);
        action.unknown(sealed.content(), sealed.keyId(), now);
        action.attachOpener(this);
    }


    /** 내부 선택은 승인 상태 전이 없이 조건부 갱신에 넣을 값만 봉인한다. */
    public SealedText sealChoice(ConnectorAction action, String plain) {
        return seal(action, "result_text", plain);
    }


    private SealedText seal(ConnectorAction action, String column, String plain) {
        if (action.id() == null || plain == null) {
            throw new IllegalStateException("connector action body requires an id and content");
        }
        // 금융 줄과 구매 줄은 암호화가 꺼져 있으면 평문으로 남기지 않고 막는다(ADR-20261113 / purchase-checkout).
        if (!cipher.enabled() && action.risk() != ToolRisk.FINANCIAL && action.risk() != ToolRisk.PURCHASE) {
            return new SealedText(plain, null);
        }
        var sealed = cipher.seal(action.userId(), aad(action, column), plain)
            .orElseThrow(() -> new IllegalStateException("connector action body encryption unavailable"));
        if (sealed.keyId() == null || sealed.content() == null) {
            throw new IllegalStateException("connector action body encryption unavailable");
        }
        return sealed;
    }


    @Override
    public String open(ConnectorAction action, String column, Long keyId, String stored) {
        try {
            return cipher.open(keyId, action.userId(), aad(action, column), stored).orElse(null);
        } catch (RuntimeException ex) {
            log.warn("승인 본문 복호화 실패 actionId={} column={} kind={}", action.id(), column, ex.getClass().getSimpleName());
            return null;
        }
    }


    private static String aad(ConnectorAction action, String column) {
        return "connector_action:" + action.id() + ":column:" + column + ":user:" + action.userId();
    }
}
