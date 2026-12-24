package com.bifos.assistant.proactive.check.domain;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Block;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;

/**
 * 브리핑 답의 결과 블록 항목을 제자리에서 고치고, 빠진 줄을 마지막 줄 목록 끝에 보탠다. 멈춘 일 줄({@code BriefingStopLines})과 웹 서비스 줄({@link BriefingWebLines})이
 * 함께 쓴다(docs/features/proactive/resume-yesterday/design.md 의 「브리핑 순서 개정」).
 *
 * <p>모델이 쓴 줄의 순서는 바꾸지 않고, 자리를 만들려고 기존 줄을 지우지 않는다. 블록은 웹과 같은 규칙({@link AnswerBlocks})으로 읽어, 코드 블록 안이나 모양이 틀린
 * 블록의 줄은 건드리지 않는다. 줄 번호는 답을 {@code \n} 으로 나눈 번호다.
 */
public final class BriefingAnswerEdit {

    private final List<String> lines;
    private final UnaryOperator<Item> prepare;
    private final List<Block> blocks;
    /** 지울 줄은 null, 바꿀 줄은 새 글이다. */
    private final Map<Integer, String> changed = new HashMap<>();
    /** 블록마다 남은 항목 수다. */
    private final Map<Block, Integer> remaining = new LinkedHashMap<>();


    /**
     * @param prepare 블록을 검사하기 전에 항목을 고친다. 값 칸이 남거나 이름이 비어 블록이 줄 목록으로 읽히지 않는 것을 막는다. 고칠 것이 없으면 받은 항목을 돌려준다
     */
    public BriefingAnswerEdit(String answer, UnaryOperator<Item> prepare) {
        this.lines = List.of(answer.split("\n", -1));
        this.prepare = prepare;
        List<String> prepared = lines.stream().map(line -> {
            Item item = Item.parse(line);
            return item == null ? line : rewritten(line, item, prepare.apply(item));
        }).toList();
        this.blocks = AnswerBlocks.blocks(String.join("\n", prepared)).stream().filter(block -> block.kind() == Kind.RESULT).toList();
    }


    /**
     * 결과 블록의 항목을 쓴 순서대로 고친다.
     *
     * @param edit 준비한 항목과, 그 블록이 값 없는 줄 목록인지를 받는다. null 을 돌려주면 그 줄을 지운다
     */
    public void each(BiFunction<Item, Boolean, Item> edit) {
        for (Block block : blocks) {
            int left = 0;
            for (int index = block.openLine() + 1; index < block.closeLine(); index++) {
                Item item = Item.parse(lines.get(index));
                if (item == null) {
                    continue;
                }
                Item edited = edit.apply(prepare.apply(item), block.result().lines());
                changed.put(index, edited == null ? null : rewritten(lines.get(index), item, edited));
                left += edited == null ? 0 : 1;
            }
            remaining.put(block, left);
            if (left == 0) {
                for (int index = block.openLine(); index <= block.closeLine(); index++) {
                    changed.put(index, null);
                }
            }
        }
    }


    /**
     * 고친 답이다. 빠진 줄은 마지막 줄 목록의 끝에 두고, 줄 목록이 없거나 찬 뒤의 나머지는 답 뒤의 새 블록에 둔다.
     *
     * @param missing 보탤 항목 줄
     * @param title 새 블록의 제목
     */
    public String finish(List<String> missing, String title) {
        Block target = blocks.stream().filter(block -> block.result().lines() && remaining.get(block) > 0)
            .reduce((first, second) -> second).orElse(null);
        int room = target == null ? 0 : Math.min(missing.size(), AnswerBlocks.MAX_ITEMS - remaining.get(target));
        List<String> out = new ArrayList<>();
        for (int index = 0; index < lines.size(); index++) {
            if (target != null && index == target.closeLine()) {
                out.addAll(missing.subList(0, room));
            }
            String line = changed.containsKey(index) ? changed.get(index) : lines.get(index);
            if (line != null) {
                out.add(line);
            }
        }
        String fixed = String.join("\n", out);
        return room == missing.size() ? fixed : withNewBlocks(fixed.strip(), missing.subList(room, missing.size()), title);
    }


    /**
     * 답 뒤에 새 블록을 붙인다. 답에 닫히지 않은 코드 펜스나 블록이 있으면 뒤에 붙인 블록이 그 안의 글로 읽히므로 그때만 맨 앞에 둔다.
     */
    private static String withNewBlocks(String answer, List<String> items, String title) {
        String added = newBlocks(items, title);
        if (answer.isEmpty()) {
            return added;
        }
        String appended = answer + "\n\n" + added;
        int expected = AnswerBlocks.blocks(answer).size() + AnswerBlocks.blocks(added).size();
        return AnswerBlocks.blocks(appended).size() == expected ? appended : added + "\n\n" + answer;
    }


    /** 항목 상한마다 나눈 새 결과 블록이다. */
    public static String newBlocks(List<String> items, String title) {
        List<String> made = new ArrayList<>();
        for (int from = 0; from < items.size(); from += AnswerBlocks.MAX_ITEMS) {
            List<String> part = items.subList(from, Math.min(items.size(), from + AnswerBlocks.MAX_ITEMS));
            made.add("<result title=\"" + title + "\">\n" + String.join("\n", part) + "\n" + AnswerBlocks.RESULT_CLOSE);
        }
        return String.join("\n\n", made);
    }


    /** 줄바꿈을 펴고 상한을 넘으면 상한 안에서 말줄임표로 끝낸다. 화면이 다시 자르지 않게 한다. */
    public static String limited(String text, int limit) {
        String line = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        if (line.codePointCount(0, line.length()) <= limit) {
            return line;
        }
        return line.substring(0, line.offsetByCodePoints(0, limit - 1)) + "…";
    }


    /** 바뀐 것이 없으면 모델이 쓴 줄을 글자 그대로 둔다. */
    private static String rewritten(String line, Item before, Item after) {
        return before.equals(after) ? line : after.line();
    }


    /**
     * 항목 한 줄이다.
     *
     * @param attributes 이스케이프를 푼 속성. 쓴 순서다
     * @param rawLabel 이스케이프를 풀지 않은 이름
     */
    public record Item(Map<String, String> attributes, String rawLabel) {

        private static Item parse(String line) {
            Matcher item = AnswerBlocks.ITEM.matcher(AnswerBlocks.trim(line));
            return item.matches() ? new Item(AnswerBlocks.attributes(item.group(1)), item.group(2)) : null;
        }


        public String get(String name) {
            return attributes.get(name);
        }


        public boolean blank(String name) {
            return attributes.get(name) == null || AnswerBlocks.trim(attributes.get(name)).isEmpty();
        }


        public boolean unnamed() {
            return AnswerBlocks.trim(rawLabel).isEmpty();
        }


        public Item with(String name, String value) {
            Map<String, String> next = new LinkedHashMap<>(attributes);
            next.put(name, value);
            return new Item(next, rawLabel);
        }


        public Item without(String... names) {
            Map<String, String> next = new LinkedHashMap<>(attributes);
            List.of(names).forEach(next::remove);
            return new Item(next, rawLabel);
        }


        /** @param label 이스케이프하지 않은 이름 */
        public Item named(String label) {
            return new Item(attributes, AnswerBlocks.escape(label));
        }


        /** 결과 블록에 넣을 한 줄이다. */
        public String line() {
            StringBuilder line = new StringBuilder("<item");
            attributes.forEach((name, value) -> line.append(' ').append(name).append("=\"").append(AnswerBlocks.escape(value)).append('"'));
            return line.append('>').append(rawLabel).append("</item>").toString();
        }
    }
}
