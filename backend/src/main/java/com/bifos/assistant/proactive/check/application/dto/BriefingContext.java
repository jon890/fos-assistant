package com.bifos.assistant.proactive.check.application.dto;

import java.util.List;

/** 브리핑 한 번이 입력과 답을 만들 때 쓰는 줄, 안내, 제외 서비스다. */
public record BriefingContext(List<PluginLines> lines, List<Guide> guides, List<String> excluded) {


    public static final BriefingContext EMPTY = new BriefingContext(List.of(), List.of(), List.of());

    public BriefingContext {
        lines = List.copyOf(lines);
        guides = List.copyOf(guides);
        excluded = List.copyOf(excluded);
    }


    public record PluginLines(String title, List<String> agents, List<Line> lines) {
    }

    public record Line(String text, boolean reference) {
    }

    public record Guide(String title, List<String> agents, String instruction) {
    }

    public record Delegate(Long id, String code) {
    }
}
