package com.bifos.assistant.usecase.application.dto;

import java.util.List;

/**
 * 요청자의 사용 사례 탭이다. 나누는 기준은 {@code docs/features/chat/single-chat-ui/design.md} 의 「사용 사례(PR1, PR2)」 표가 갖는다.
 *
 * @param available 지금 쓸 수 있는 사례(위 묶음). 플러그인이 필요 없는 사례가 먼저다
 * @param connectable 연결하면 쓸 수 있는 사례(아래 묶음)
 */
public record UseCaseBoard(List<UseCaseCard> available, List<UseCaseCard> connectable) {

    public UseCaseBoard {
        available = List.copyOf(available);
        connectable = List.copyOf(connectable);
    }
}
