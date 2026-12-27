package com.bifos.assistant.proactive.check.application.dto;

import com.bifos.assistant.proactive.check.domain.CheckNews;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

/**
 * 브리핑 한 번이 입력과 답을 만들 때 쓰는 줄, 안내, 제외 서비스, 멈춘 일이다.
 *
 * @param stops 사람을 기다리다 멈춘 일이다. 멈춘 때 순서이고 비면 입력에 멈춘 일 구역을 두지 않는다(resume-yesterday 설계)
 * @param userGuide 사용자가 쓴 브리핑 전체 지침이다. 없으면 null(briefing-personalization 설계 「브리핑 입력과 지시」)
 * @param userGuides 켜진 대상 서비스마다 사용자가 쓴 지침이다. 끈 서비스의 지침은 들지 않는다
 * @param web 기본 비서가 내 브라우저로 직접 읽을 켜진 웹 서비스다. 더한 순서다(briefing-personalization 설계 「브리핑 입력과 지시」)
 * @param webOff 발화 때 브라우저 스위치가 꺼져 읽을 것으로 주지 않은 켜진 웹 서비스다. 답 고치기가 까닭 줄을 붙인다
 * @param webOffNote {@code webOff} 의 까닭 글이다. {@code webOff} 가 비면 null
 * @param held 알리지 않고 이 브리핑에 넘긴 살펴보기 결과다. 끝난 순서이고 비면 입력에 구역을 두지 않는다(personal-knowledge 설계 「조용한 시간」)
 * @param lost 사용자가 연결했지만 권한이 만료돼 다시 연결할 때까지 읽지 못하는 서비스의 이름이다. 비면 입력에 구역을 두지 않는다(briefing-lines 스펙 DECISION30)
 */
public record BriefingContext(List<PluginLines> lines, List<Guide> guides, List<String> excluded, List<Stop> stops,
    String userGuide, List<UserGuide> userGuides, List<Web> web, List<Web> webOff, String webOffNote,
    List<Held> held, List<String> lost) {


    public static final BriefingContext EMPTY = new BriefingContext(List.of(), List.of(), List.of(), List.of());

    public BriefingContext {
        lines = List.copyOf(lines);
        guides = List.copyOf(guides);
        excluded = List.copyOf(excluded);
        stops = List.copyOf(stops);
        userGuides = List.copyOf(userGuides);
        web = List.copyOf(web);
        webOff = List.copyOf(webOff);
        held = List.copyOf(held);
        lost = List.copyOf(lost);
    }


    public BriefingContext(List<PluginLines> lines, List<Guide> guides, List<String> excluded) {
        this(lines, guides, excluded, List.of());
    }


    public BriefingContext(List<PluginLines> lines, List<Guide> guides, List<String> excluded, List<Stop> stops) {
        this(lines, guides, excluded, stops, null, List.of());
    }


    public BriefingContext(List<PluginLines> lines, List<Guide> guides, List<String> excluded, List<Stop> stops, String userGuide,
        List<UserGuide> userGuides) {
        this(lines, guides, excluded, stops, userGuide, userGuides, List.of(), List.of(), null, List.of(), List.of());
    }


    public BriefingContext withStops(List<Stop> stops) {
        return new BriefingContext(lines, guides, excluded, stops, userGuide, userGuides, web, webOff, webOffNote, held, lost);
    }


    public BriefingContext withUserGuides(String userGuide, List<UserGuide> userGuides) {
        return new BriefingContext(lines, guides, excluded, stops, userGuide, userGuides, web, webOff, webOffNote, held, lost);
    }


    /** 읽을 웹 서비스와, 스위치가 꺼져 읽지 않는 웹 서비스와 그 까닭 글을 넣는다. */
    public BriefingContext withWeb(List<Web> web, List<Web> webOff, String webOffNote) {
        return new BriefingContext(lines, guides, excluded, stops, userGuide, userGuides, web, webOff, webOffNote, held, lost);
    }


    public BriefingContext withHeld(List<Held> held) {
        return new BriefingContext(lines, guides, excluded, stops, userGuide, userGuides, web, webOff, webOffNote, held, lost);
    }


    public BriefingContext withLost(List<String> lost) {
        return new BriefingContext(lines, guides, excluded, stops, userGuide, userGuides, web, webOff, webOffNote, held, lost);
    }


    /** 이번 브리핑의 켜진 웹 서비스 전부다. 읽을 것과 스위치가 꺼져 읽지 않는 것을 더한 순서로 합친다. */
    public List<Web> allWeb() {
        return Stream.concat(web.stream(), webOff.stream()).toList();
    }


    /**
     * 브리핑이 읽는 웹 서비스 하나다. 모두 사용자가 더한 값이다.
     *
     * @param id 항목 번호. 답의 결과 블록에서 읽은 소식에는 {@code web}, 로그인 안내에는 {@code login} 속성으로 적는다
     * @param site 주소의 등록 도메인. 브라우저 범위 판정의 기준이다
     * @param read 사용자가 쓴 「무엇을 읽을지」
     */
    public record Web(String id, String name, String url, String site, String read) {
    }

    /**
     * 알리지 않고 넘긴 살펴보기 하나다.
     *
     * @param checkId 살펴보기 줄의 번호. 받았다고 적을 때 쓴다
     * @param agent 살펴본 에이전트의 이름. 지웠으면 null
     */
    public record Held(Long checkId, String agent, Instant finishedAt, CheckNews news) {
    }

    public record PluginLines(String title, List<String> agents, List<Line> lines) {
    }

    public record Line(String text, boolean reference) {
    }

    public record Guide(String title, List<String> agents, String instruction) {
    }

    public record Delegate(Long id, String code) {
    }

    /** 서비스 하나에 사용자가 쓴 지침이다. {@code title} 은 그 플러그인의 제목이다. */
    public record UserGuide(String title, String instruction) {
    }

    /**
     * 멈춘 일 하나다. 모델에 줄 글과 기록에 남길 열쇠를 함께 담는다.
     *
     * @param id 답의 결과 블록 항목에 적을 번호({@code r1} 부터)
     * @param name 이름 후보. 사용자가 쓴 글에서 왔다
     * @param place 브리핑 모델과 답에 저장하는 멈춘 일 줄의 자리. 이름표와 주소를 함께 적고, 없으면 주소만 적는다. 사이트가 밝힌 이름은 넣지 않는다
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
