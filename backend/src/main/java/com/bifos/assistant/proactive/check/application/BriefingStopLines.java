package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Block;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 브리핑 답을 저장하기 전에 멈춘 일 줄을 첫 줄 목록 결과 블록의 맨 앞에 둔다(resume-yesterday 설계 "답 고치기", DECISION2).
 *
 * <p>모델이 지시를 지켰으면 답은 그대로다. 모델이 멈춘 일을 뒤에 쓰거나 빠뜨리거나 번호를 틀려도 저장된 답의 첫 줄 목록 블록 맨 앞이 멈춘
 * 일이다. 값이 든 블록(영수증 모양)에는 넣지 않는다. 블록은 웹과 같은 규칙({@link AnswerBlocks})으로 읽는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BriefingStopLines {

    static final String NEW_BLOCK_TITLE = "멈춘 일";
    static final String EMPTY_LEAD = "어제 멈춘 일이 있어요.";
    private static final String RESUME = "resume";
    private static final String VALUE = "value";
    /** 블록이나 코드 펜스를 여는 줄의 앞머리다. 모양이 틀려도 화면은 그 줄부터 따로 읽는다. */
    private static final List<String> OPENERS = List.of("```", "~~~", "<result", "<ask");


    /**
     * @param output 모델의 답. 비었거나 {@code [SILENT]} 일 수 있다
     * @param stops 멈춘 일. 비지 않는다
     * @param pluginFallback 빈 답에 붙일 플러그인 줄 글. 없으면 빈 글이다
     */
    static String apply(String output, List<Stop> stops, String pluginFallback) {
        String answer = output == null ? "" : output.strip();
        if (answer.isEmpty() || ProactiveCheckResults.SILENT.equals(answer)) {
            String fallback = pluginFallback == null || pluginFallback.isBlank() ? "" : "\n\n" + pluginFallback;
            return EMPTY_LEAD + "\n\n" + newBlock(defaultLines(stops)) + fallback;
        }
        return new Rewrite(answer, stops).run();
    }


    /** 모델이 쓰지 않은 멈춘 일의 정해 둔 줄이다. */
    static String defaultLine(Stop stop) {
        String name = limited(stop.name(), AnswerBlocks.MAX_LABEL);
        String place = oneLine(stop.place());
        String note = place.isEmpty() ? "사람을 기다리다 멈췄어요" : place + "에서 멈췄어요";
        return "<item emoji=\"⏸\" note=\"" + AnswerBlocks.escape(limited(note, AnswerBlocks.MAX_NOTE)) + "\" " + RESUME
            + "=\"" + AnswerBlocks.escape(stop.id()) + "\">" + AnswerBlocks.escape(name.isEmpty() ? NEW_BLOCK_TITLE : name)
            + "</item>";
    }


    private static List<String> defaultLines(List<Stop> stops) {
        return stops.stream().map(BriefingStopLines::defaultLine).toList();
    }


    private static String newBlock(List<String> items) {
        return "<result title=\"" + NEW_BLOCK_TITLE + "\">\n" + String.join("\n", items) + "\n" + AnswerBlocks.RESULT_CLOSE;
    }


    /** 줄바꿈을 펴고 상한을 넘으면 상한 안에서 말줄임표로 끝낸다. 화면이 다시 자르지 않게 한다. */
    private static String limited(String text, int limit) {
        String line = oneLine(text);
        if (line.codePointCount(0, line.length()) <= limit) {
            return line;
        }
        return line.substring(0, line.offsetByCodePoints(0, limit - 1)) + "…";
    }


    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }


    /** 항목 줄을 속성과 이름으로 다시 쓴다. 속성 값은 이스케이프를 풀었으니 다시 이스케이프한다. 이름은 원문 그대로다. */
    private static String itemLine(Map<String, String> attributes, String rawLabel) {
        StringBuilder line = new StringBuilder("<item");
        attributes.forEach((name, value) -> line.append(' ').append(name).append("=\"").append(AnswerBlocks.escape(value))
            .append('"'));
        return line.append('>').append(rawLabel).append("</item>").toString();
    }


    /** 답 한 번을 고친다. 줄 번호는 답을 {@code \n} 으로 나눈 번호다. */
    private static final class Rewrite {
        private final List<String> lines;
        private final List<Stop> stops;
        private final Map<String, Stop> byId = new HashMap<>();
        private final List<Block> blocks;
        /** 지울 줄은 null, 바꿀 줄은 새 글이다. */
        private final Map<Integer, String> changed = new HashMap<>();
        /** 모델이 쓴 멈춘 일 줄이다. 값 칸을 뺐다 */
        private final Map<String, String> modelLines = new LinkedHashMap<>();
        /** 블록마다 남은 항목 줄 번호다 */
        private final Map<Block, List<Integer>> remaining = new LinkedHashMap<>();


        private Rewrite(String answer, List<Stop> stops) {
            this.lines = List.of(answer.split("\n", -1));
            this.stops = stops;
            stops.forEach(stop -> byId.put(stop.id(), stop));
            this.blocks = AnswerBlocks.blocks(answer).stream().filter(block -> block.kind() == Kind.RESULT).toList();
        }


        private String run() {
            blocks.forEach(this::takeStopLines);
            Block target = null;
            for (Block block : blocks) {
                List<Integer> items = remaining.get(block);
                if (items.isEmpty()) {
                    for (int index = block.openLine(); index <= block.closeLine(); index++) {
                        changed.put(index, null);
                    }
                } else if (target == null && items.stream().noneMatch(this::valued)) {
                    target = block;
                }
            }
            List<String> stopLines = stops.stream()
                .map(stop -> modelLines.getOrDefault(stop.id(), defaultLine(stop)))
                .toList();
            if (target != null) {
                trimOverflow(remaining.get(target), stopLines.size());
                return render(target.openLine(), stopLines, false);
            }
            return render(newBlockAt(), List.of(newBlock(stopLines), ""), true);
        }


        /** 블록의 항목 줄에서 멈춘 일 줄을 꺼내고 모르는 번호를 지운다. */
        private void takeStopLines(Block block) {
            List<Integer> items = new ArrayList<>();
            for (int index = block.openLine() + 1; index < block.closeLine(); index++) {
                Matcher item = AnswerBlocks.ITEM.matcher(AnswerBlocks.trim(lines.get(index)));
                if (!item.matches()) {
                    continue;
                }
                Map<String, String> attributes = AnswerBlocks.attributes(item.group(1));
                String resume = attributes.get(RESUME);
                if (resume == null) {
                    items.add(index);
                } else if (byId.containsKey(resume)) {
                    if (!modelLines.containsKey(resume)) {
                        attributes.remove(VALUE);
                        modelLines.put(resume, itemLine(attributes, item.group(2)));
                    }
                    changed.put(index, null);
                } else {
                    attributes.remove(RESUME);
                    changed.put(index, itemLine(attributes, item.group(2)));
                    items.add(index);
                }
            }
            remaining.put(block, items);
        }


        private boolean valued(int index) {
            Matcher item = AnswerBlocks.ITEM.matcher(AnswerBlocks.trim(text(index)));
            if (!item.matches()) {
                return false;
            }
            String value = AnswerBlocks.attributes(item.group(1)).get(VALUE);
            return value != null && !AnswerBlocks.trim(value).isEmpty();
        }


        /** 둘 블록의 항목이 상한을 넘으면 멈춘 일이 아닌 뒤 항목을 뺀다. */
        private void trimOverflow(List<Integer> items, int stopCount) {
            int overflow = items.size() + stopCount - AnswerBlocks.MAX_ITEMS;
            for (int drop = 0; drop < overflow && drop < items.size(); drop++) {
                changed.put(items.get(items.size() - 1 - drop), null);
            }
        }


        /**
         * 새 블록을 둘 줄 번호다. 첫 글 줄이 블록이나 코드 펜스를 여는 줄이면 모양이 맞든 틀리든 맨 앞이다. 그 뒤에 넣으면 새 블록이 그 안에 들어 코드 글로
         * 읽힌다. 아니면 첫 글 줄(인사) 뒤다.
         */
        private int newBlockAt() {
            int first = 0;
            while (first < lines.size() && lines.get(first).isBlank()) {
                first++;
            }
            if (first == lines.size()) {
                return -1;
            }
            String head = AnswerBlocks.trim(lines.get(first));
            return OPENERS.stream().anyMatch(head::startsWith) ? -1 : first;
        }


        /**
         * @param after 이 줄 뒤에 {@code inserted} 를 둔다. -1 이면 맨 앞이다
         * @param spaced 앞에 빈 줄을 둔다
         */
        private String render(int after, List<String> inserted, boolean spaced) {
            List<String> out = new ArrayList<>();
            if (after < 0) {
                out.addAll(inserted);
            }
            for (int index = 0; index < lines.size(); index++) {
                String line = text(index);
                if (line != null) {
                    out.add(line);
                }
                if (index == after) {
                    if (spaced) {
                        out.add("");
                    }
                    out.addAll(spaced ? inserted.subList(0, inserted.size() - 1) : inserted);
                }
            }
            return String.join("\n", out);
        }


        private String text(int index) {
            return changed.containsKey(index) ? changed.get(index) : lines.get(index);
        }
    }
}
