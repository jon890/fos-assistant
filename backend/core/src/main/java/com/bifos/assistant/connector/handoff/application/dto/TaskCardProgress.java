package com.bifos.assistant.connector.handoff.application.dto;

import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;

/**
 * 진행 중이거나 확인 필요인 맡긴 일 카드의 한 줄이다(spec mobile-default-chat REQ8, DECISION4).
 *
 * <p>맡은 에이전트의 마지막 중간 안내가 있으면 {@code text} 가 차고 화면은 「비서 안내」 라벨을 붙인다. 없으면 마지막으로 시작한 도구의
 * 이름이 차고 화면은 작업 과정 블록의 정해 둔 문구를 쓴다.
 *
 * @param text 마지막 중간 안내 한 줄. 없으면 null
 * @param toolName {@code text} 가 없을 때 마지막으로 시작한 도구의 등록 이름. 없으면 null
 * @param connector 그 도구가 플러그인 도구면 서비스 이름과 도구 제목. 아니면 null
 * @param browserWait 브라우저 대기 줄이면 기다리는 까닭과 앞에 선 수. 화면이 사람이 쥐었으면 「돌려주기」 단추를 붙인다(browser-lock 설계 「PR2 화면과 API」).
 * 아니면 null
 */
public record TaskCardProgress(String text, String toolName, ConnectorToolName connector, BrowserWait browserWait) {

    public TaskCardProgress(String text, String toolName, ConnectorToolName connector) {
        this(text, toolName, connector, null);
    }


    /**
     * 브라우저 대기 줄이 기다리는 까닭이다.
     *
     * @param reason {@code HUMAN} 은 사람이 브라우저를 쥐어서, {@code OTHER} 는 다른 작업이 쓰는 중이라서 기다린다
     * @param ahead 앞에 선 수. 사람을 기다리면 0
     */
    public record BrowserWait(String reason, int ahead) {

        public static final String HUMAN = "HUMAN";
        public static final String OTHER = "OTHER";
    }
}
