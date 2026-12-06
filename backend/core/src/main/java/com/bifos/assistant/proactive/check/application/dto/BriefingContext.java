package com.bifos.assistant.proactive.check.application.dto;

import java.time.Instant;
import java.util.List;

/**
 * 브리핑 한 번이 입력과 답을 만들 때 쓰는 줄, 안내, 제외 서비스, 멈춘 일이다.
 *
 * @param stops 사람을 기다리다 멈춘 일이다. 멈춘 때 순서이고 비면 멈춘 일 구역과 답 고치기가 없다(resume-yesterday 설계)
 */
public record BriefingContext(List<PluginLines> lines, List<Guide> guides, List<String> excluded, List<Stop> stops) {


    public static final BriefingContext EMPTY = new BriefingContext(List.of(), List.of(), List.of(), List.of());

    public BriefingContext {
        lines = List.copyOf(lines);
        guides = List.copyOf(guides);
        excluded = List.copyOf(excluded);
        stops = List.copyOf(stops);
    }


    public BriefingContext(List<PluginLines> lines, List<Guide> guides, List<String> excluded) {
        this(lines, guides, excluded, List.of());
    }


    public BriefingContext withStops(List<Stop> stops) {
        return new BriefingContext(lines, guides, excluded, stops);
    }


    public record PluginLines(String title, List<String> agents, List<Line> lines) {
    }

    public record Line(String text, boolean reference) {
    }

    public record Guide(String title, List<String> agents, String instruction) {
    }

    public record Delegate(Long id, String code) {
    }

    /**
     * 멈춘 일 하나다. 모델에 줄 글과 기록에 남길 열쇠를 함께 담는다.
     *
     * @param id 답의 결과 블록 항목에 적을 번호({@code r1} 부터)
     * @param name 이름 후보. 사용자가 쓴 글에서 왔다
     * @param place 멈춘 자리(예: 사이트 로그인, 플러그인 승인, 선택 카드의 첫 질문 이름표)
     * @param defaultChat 그 일이 기본 대화에서 멈췄는지
     * @param keys 그 일의 멈춤 열쇠. 기록할 때 모두 적는다
     * @param lead 대표 멈춤(가장 이른 것)의 열쇠
     * @param conversationId 대표 멈춤의 대화
     * @param work 일 열쇠
     */
    public record Stop(String id, String name, String place, Instant stoppedAt, boolean defaultChat, List<String> keys,
        String lead, Long conversationId, String work) {

        public Stop {
            keys = List.copyOf(keys);
        }
    }
}
