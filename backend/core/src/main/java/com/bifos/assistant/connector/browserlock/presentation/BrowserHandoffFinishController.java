package com.bifos.assistant.connector.browserlock.presentation;

import com.bifos.assistant.connector.browserlock.application.BrowserGiveBackResumer;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 화면 위 띠의 「다 했어요」 다(docs/features/browser/browser-lock/design.md 의 「PR2 화면과 API」, 스펙 REQ2 의 DECISION37 개정).
 *
 * <p>띠는 {@code /browser} 나 다른 대화의 패널에도 보이므로 대화 번호 없이 요청자와 카드 번호로 카드를 찾는다. 대화 화면의 카드 닫기 API 는 이어 가는 글을
 * 그 대화의 입력창이 보내므로 여기서 쓰지 못한다.
 */
@RestController
@RequiredArgsConstructor
public class BrowserHandoffFinishController {

    private final BrowserGiveBackResumer resumer;
    private final CurrentUserProvider currentUser;


    /** 띠에 보이는 부탁 카드 하나를 마친다. 남의 카드나 없는 카드, 이미 닫힌 카드는 없는 카드와 같은 응답이다. */
    @PostMapping("/api/v1/handoffs/{handoffId}/finish")
    public HandoffCloseView finish(@PathVariable UUID handoffId) {
        return resumer.finish(currentUser.require(), handoffId);
    }
}
