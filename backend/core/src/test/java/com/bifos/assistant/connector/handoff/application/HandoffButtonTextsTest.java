package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 넘기기 단추가 남기는 글이 어느 사이트의 일인지 이름으로 가리키는지 본다. 대화에 다른 일이 함께 있어도 비서가 섞어 읽지 않게 하는 글이다. */
class HandoffButtonTextsTest {

    @Test
    @DisplayName("그만둔 알림 줄은 그 사이트 이름으로 그 일만 그만뒀다고 적고, 결제는 사지 않았다고 적는다")
    void stoppedNoticeNamesTheSite() {
        assertThat(HandoffButtons.stoppedNotice("네이버 쇼핑", HandoffNeed.LOGIN))
            .isEqualTo("네이버 쇼핑 일은 그만뒀어요. 다른 일은 그대로 이어 가요.");
        assertThat(HandoffButtons.stoppedNotice("네이버 쇼핑", HandoffNeed.PAYMENT))
            .isEqualTo("네이버 쇼핑 결제는 하지 않고 그만뒀어요. 다른 일은 그대로 이어 가요.");
    }


    @Test
    @DisplayName("서버가 이어 가는 글은 웹의 「다 했어요」 글처럼 사이트 이름을 앞에 두고 다른 일은 두라고 끝낸다")
    void continuationTextNamesTheSite() {
        assertThat(HandoffLoginContinuation.doneText("LinkedIn", HandoffNeed.LOGIN))
            .isEqualTo("[LinkedIn] 「내 브라우저」에서 로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. 다른 일은 그대로 두세요.");
        assertThat(HandoffLoginContinuation.doneText("LinkedIn", HandoffNeed.CONNECTION))
            .isEqualTo("[LinkedIn] 연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요. 다른 일은 그대로 두세요.");
    }


    @Test
    @DisplayName("그만둔 뒤 마무리 turn 의 안내는 사이트 이름을 앞에 두고, 도구를 부르지 말고 짧게 답하되 다른 일은 두라고 하며, 결제는 결제하지 않았다고 적는다")
    void stopReplyTextNamesTheSiteAndKeepsOtherWork() {
        assertThat(HandoffStopReplies.replyText("카카오", HandoffNeed.LOGIN))
            .isEqualTo("[카카오] 사용자가 카드에서 이 일을 그만뒀어요. " + HandoffStopReplies.REPLY_GUIDE)
            .endsWith("다른 일은 그대로 두세요.");
        assertThat(HandoffStopReplies.replyText("네이버 쇼핑", HandoffNeed.PAYMENT))
            .startsWith("[네이버 쇼핑] 사용자가 카드에서 결제하지 않고 이 일을 그만뒀어요. ");
    }


    @Test
    @DisplayName("품질 묶음의 그만둔 뒤 마무리 문항은 서버가 보내는 안내와 같은 글을 보낸다")
    void qualityBundleSendsTheSameStopReplyText() throws Exception {
        try (var bundle = getClass().getResourceAsStream("/quality/bundles/mobile-default-chat.json")) {
            assertThat(bundle).isNotNull();
            assertThat(new String(bundle.readAllBytes(), StandardCharsets.UTF_8))
                .contains(HandoffStopReplies.replyText("예시 쇼핑", HandoffNeed.LOGIN));
        }
    }
}
