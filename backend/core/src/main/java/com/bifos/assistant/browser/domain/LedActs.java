package com.bifos.assistant.browser.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 한 브라우저에서 비서가 화면을 바꿀 수 있는 조작을 한 기록이다. 어떤 화면이 결제 제출에서 비서의 조작 없이 이어진 것인지 가린다. 어느 링크나 단추가 화면을 옮기는지는
 * 미리 고르지 않는다. 조작할 때의 문서를 적어 두고, 지금 문서가 그것과 다르면 그 조작이 옮긴 화면으로 본다. 결제를 제출한 적이 없는 브라우저에는 적지 않는다.
 *
 * @param watched 결제를 제출한 적이 있어 조작을 적는가
 * @param last 마지막으로 적은 번호
 * @param dropped 상한을 넘어 지운 것 가운데 가장 나중 번호
 */
public record LedActs(boolean watched, long last, long dropped, List<Act> acts) {


    public static final LedActs NONE = new LedActs(false, 0, 0, List.of());
    /** 옮긴 탭을 알 수 없는 이동의 자리다. 어느 탭이든 옮겨 갔을 수 있다. */
    public static final String ANY_TAB = "";
    private static final int MAX = 256;

    /**
     * 비서의 조작 하나다.
     *
     * @param document 누를 때의 문서 지문(주소와 문서가 열린 시각의 해시). 주소를 연 것이면 null 이다
     * @param open 조작하기 전에 열려 있던 탭. 읽지 못했으면 null 이다
     */
    public record Act(long seq, String tab, String document, Set<String> open) {

        private boolean moved(String current, String now) {
            return tab.equals(ANY_TAB) || tab.equals(current) && (document == null || document.isEmpty() || !document.equals(now));
        }


        /** 그 탭이 이 조작 뒤에 생겼는가. 모르면 참이다. */
        private boolean before(String opened) {
            return open == null || !open.contains(opened);
        }
    }

    /**
     * 결제 제출이 화면을 만든 탭이다.
     *
     * @param mark 제출하기 직전의 마지막 번호
     * @param sheet 주문서의 탭
     * @param window 제출이 연 탭. 없으면 주문서의 탭이다
     * @param tabsBefore 제출하기 전에 열려 있던 탭. 읽지 못했으면 null 이다
     */
    public record Origin(long mark, String sheet, String window, Set<String> tabsBefore) {

        public boolean has(String tab) {
            return tab.equals(sheet) || tab.equals(window);
        }
    }


    public LedActs watch() {
        return new LedActs(true, last, dropped, acts);
    }


    public LedActs with(String tab, String document, Set<String> open) {
        if (!watched) {
            return this;
        }
        List<Act> next = new ArrayList<>(acts);
        next.add(new Act(last + 1, tab, document, open));
        long gone = next.size() > MAX ? next.removeFirst().seq() : dropped;
        return new LedActs(true, last + 1, gone, List.copyOf(next));
    }


    /** 그 문서에서 마지막으로 누른 것을 비서의 조작에서 뺀다. 승인한 결제를 보내는 누르기가 쓴다. */
    public LedActs without(String tab, String document) {
        for (int i = acts.size() - 1; i >= 0; i--) {
            if (acts.get(i).tab().equals(tab) && document.equals(acts.get(i).document())) {
                List<Act> next = new ArrayList<>(acts);
                next.remove(i);
                return new LedActs(watched, last, dropped, List.copyOf(next));
            }
        }
        return this;
    }


    /**
     * 지금 화면이 그 제출에서 비서의 조작 없이 이어진 것이 아닌가. 제출이 화면을 만든 탭과 거기서 이어 열린 탭만 제출에서 이어진 것으로 보고, 확인하지 못하면 참이다.
     *
     * @param document 지금 문서의 지문
     * @param openers 탭마다 그 탭을 연 탭
     */
    public boolean led(Origin origin, String tab, String document, Map<String, String> openers) {
        List<Act> since = acts.stream().filter(act -> act.seq() > origin.mark()).toList();
        if (dropped > origin.mark() || since.stream().anyMatch(act -> act.moved(tab, document))) {
            return true;
        }
        if (origin.has(tab)) {
            return false;
        }
        Set<String> seen = new HashSet<>();
        for (String child = tab; seen.add(child);) {
            if (origin.tabsBefore() == null || origin.tabsBefore().contains(child)) {
                return true;
            }
            String parent = openers.get(child);
            if (parent == null || parent.isEmpty()) {
                // 연 탭을 모른다. 제출 뒤에 생겼고 그 전에 비서가 아무것도 하지 않았으면 제출이 만든 탭이다
                return since.stream().anyMatch(act -> act.before(tab));
            }
            String opened = child;
            if (since.stream().anyMatch(act -> act.tab().equals(parent) && act.before(opened))) {
                return true;
            }
            if (origin.has(parent)) {
                return false;
            }
            child = parent;
        }
        return true;
    }
}
