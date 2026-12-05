package com.bifos.assistant.proactive.check.application.dto;

import java.util.List;
import java.util.Set;

/**
 * 결과 메시지의 줄을 만드는 데 쓰는, Control Plane 이 기록한 사실이다(check-result-message 설계 「출처 사실」). 읽지 못한 사실은 빈 값이다.
 *
 * @param plugins 그 트리가 부른 플러그인. 처음 끝난 차례다
 * @param webRead 웹 읽기 도구가 한 번이라도 성공했는가
 * @param readUrls 성공한 {@code web_extract} 가 읽은 주소. {@code SourceReadSummaries.readKey} 모양이다
 * @param event 사건 실행이 살펴본 새 항목. 다른 계기는 null
 * @param suggestions 그 트리가 낸 {@code PROPOSED} 할 일 수
 * @param approvals 그 트리에서 사람의 답을 기다리는 승인 수
 * @param spotPublicId 점검 자리의 공개 번호. 승인 줄의 링크가 쓴다. 모르면 null
 * @param shellCalls 사람이 없는 실행의 트리가 부른 셸 계열 도구 호출 수. 사람이 연 살펴보기와 쓰지 않은 실행은 0 이다(스펙 open-agent-tools REQ7)
 */
public record CheckResultFacts(
    List<Plugin> plugins,
    boolean webRead,
    Set<String> readUrls,
    EventBatch event,
    long suggestions,
    long approvals,
    String spotPublicId,
    long shellCalls) {

    public CheckResultFacts {
        plugins = List.copyOf(plugins);
        readUrls = Set.copyOf(readUrls);
    }


    /**
     * 그 트리가 부른 플러그인 하나다.
     *
     * @param connectorId manifest id
     * @param title 플러그인 이름
     * @param succeeded 한 번이라도 성공했는가
     * @param failed 한 번이라도 실패했는가. 정책으로 막은 호출은 들지 않는다
     */
    public record Plugin(String connectorId, String title, boolean succeeded, boolean failed) {

        /** 실패만 했는가. 실패한 뒤 다시 불러 성공했으면 확인한 것이다. */
        public boolean onlyFailed() {
            return failed && !succeeded;
        }
    }
}
