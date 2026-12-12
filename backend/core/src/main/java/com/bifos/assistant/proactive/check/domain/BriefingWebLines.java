package com.bifos.assistant.proactive.check.domain;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Block;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 브리핑 답을 저장하기 전에 웹 서비스의 로그인 줄과 읽지 못한 줄을 둔다(docs/features/proactive/briefing-personalization/design.md 의 「답 고치기(PR3)」).
 *
 * <p>멈춘 일 줄 고치기({@code BriefingStopLines}) 다음에 부른다. 로그인이 필요한 서비스는 모델이 줄을 썼든 안 썼든 정해 둔 줄을 멈춘 일 줄 바로 뒤에 두고 [이어 하기] 번호를 멈춘
 * 일 번호 다음부터 붙인다. 읽지 못한 서비스에 모델 줄이 없으면 정해 둔 줄을 같은 블록 맨 뒤에 둔다. 읽은 서비스는 모델이 고른 대로 둔다. 모델이 쓴
 * {@code web} 속성과, 멈춘 일 번호가 아닌 {@code resume} 속성은 저장하기 전에 지운다. 블록은 웹과 같은 규칙({@link AnswerBlocks})으로 읽는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BriefingWebLines {

    /** 모델이 알릴 것이 없을 때 쓰는 답이다. 살펴보기 결과 처리의 값과 같다. */
    private static final String SILENT = "[SILENT]";

    public static final String NEW_BLOCK_TITLE = "웹 서비스";
    public static final String EMPTY_LEAD = "오늘 확인할 것이 있어요.";
    public static final String LOGIN_NOTE = "로그인이 풀려 읽지 못했어요";
    public static final String FAILED_NOTE = "읽지 못했어요";
    private static final String WEB = "web";
    private static final String RESUME = "resume";
    private static final String VALUE = "value";
    private static final List<String> OPENERS = List.of("```", "~~~", "<result", "<ask");


    /** 서비스 하나의 끝이다. */
    public enum End {
        READ,
        LOGIN,
        FAILED
    }

    /**
     * 웹 서비스 하나의 결과다.
     *
     * @param id 항목 번호. 모델이 줄의 {@code web} 속성에 적는다
     * @param name 사용자에게 보이는 이름
     * @param note 읽지 못한 까닭 글. 읽지 못했을 때만 쓴다
     */
    public record Service(String id, String name, End end, String note) {
    }

    /**
     * 답에 둔 로그인 줄이다.
     *
     * @param resumeId 그 줄의 {@code resume} 번호
     * @param webId 웹 서비스의 항목 번호
     */
    public record Login(String resumeId, String webId) {
    }

    /**
     * 고친 결과다.
     *
     * @param answer 고친 답
     * @param logins 답에 둔 로그인 줄. 줄 순서다
     * @param added 정해 둔 줄을 하나라도 두었는가. 빈 답이어도 대화에 남긴다
     */
    public record Applied(String answer, List<Login> logins, boolean added) {
    }


    /**
     * @param output 멈춘 일 줄까지 고친 답. 비었거나 {@code [SILENT]} 일 수 있다
     * @param services 그 브리핑의 웹 서비스 전부와 결과. 설정 순서다
     * @param stopIds 멈춘 일 번호. 로그인 줄의 번호는 이 수 다음부터 센다
     * @param pluginFallback 빈 답에 붙일 플러그인 줄 글. 없으면 빈 글이다
     */
    public static Applied apply(String output, List<Service> services, List<String> stopIds, String pluginFallback) {
        List<Login> logins = new ArrayList<>();
        List<String> loginLines = new ArrayList<>();
        int number = stopIds.size();
        for (Service service : services) {
            if (service.end() == End.LOGIN) {
                String resumeId = "r" + ++number;
                logins.add(new Login(resumeId, service.id()));
                loginLines.add("<item emoji=\"🔑\" note=\"" + AnswerBlocks.escape(LOGIN_NOTE) + "\" " + RESUME + "=\"" + resumeId + "\">"
                    + AnswerBlocks.escape(limited(service.name(), AnswerBlocks.MAX_LABEL)) + "</item>");
            }
        }
        String answer = output == null ? "" : output.strip();
        if (answer.isEmpty() || SILENT.equals(answer)) {
            List<String> lines = new ArrayList<>(loginLines);
            services.stream().filter(service -> service.end() == End.FAILED).map(BriefingWebLines::failedLine).forEach(lines::add);
            if (lines.isEmpty()) {
                return new Applied(answer, List.of(), false);
            }
            String fallback = pluginFallback == null || pluginFallback.isBlank() ? "" : "\n\n" + pluginFallback;
            return new Applied(EMPTY_LEAD + "\n\n" + newBlock(lines) + fallback, logins, true);
        }
        return new Rewrite(answer, services, Set.copyOf(stopIds), loginLines).run(logins);
    }


    private static String failedLine(Service service) {
        String note = service.note() == null || service.note().isBlank() ? FAILED_NOTE : service.note();
        return "<item emoji=\"⚠️\" note=\"" + AnswerBlocks.escape(limited(note, AnswerBlocks.MAX_NOTE)) + "\">"
            + AnswerBlocks.escape(limited(service.name(), AnswerBlocks.MAX_LABEL)) + "</item>";
    }


    private static String newBlock(List<String> items) {
        return "<result title=\"" + NEW_BLOCK_TITLE + "\">\n" + String.join("\n", items) + "\n" + AnswerBlocks.RESULT_CLOSE;
    }


    private static String limited(String text, int limit) {
        String line = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        if (line.codePointCount(0, line.length()) <= limit) {
            return line;
        }
        return line.substring(0, line.offsetByCodePoints(0, limit - 1)) + "…";
    }


    private static String itemLine(Map<String, String> attributes, String rawLabel) {
        StringBuilder line = new StringBuilder("<item");
        attributes.forEach((name, value) -> line.append(' ').append(name).append("=\"").append(AnswerBlocks.escape(value)).append('"'));
        return line.append('>').append(rawLabel).append("</item>").toString();
    }


    /** 답 한 번을 고친다. 줄 번호는 답을 {@code \n} 으로 나눈 번호다. */
    private static final class Rewrite {
        private final List<String> lines;
        private final Map<String, Service> byId = new LinkedHashMap<>();
        private final Set<String> stopIds;
        private final List<String> loginLines;
        private final List<Block> blocks;
        /** 지울 줄은 null, 바꿀 줄은 새 글이다. */
        private final Map<Integer, String> changed = new HashMap<>();
        /** 모델이 줄을 쓴 서비스다. */
        private final Set<String> written = new HashSet<>();
        /** 블록마다 남은 항목 줄 번호다. */
        private final Map<Block, List<Integer>> remaining = new LinkedHashMap<>();
        /** 블록마다 마지막 멈춘 일 줄의 번호다. 없으면 여는 줄이다. */
        private final Map<Block, Integer> lastStop = new HashMap<>();


        private Rewrite(String answer, List<Service> services, Set<String> stopIds, List<String> loginLines) {
            this.lines = List.of(answer.split("\n", -1));
            services.forEach(service -> byId.put(service.id(), service));
            this.stopIds = stopIds;
            this.loginLines = loginLines;
            this.blocks = AnswerBlocks.blocks(answer).stream().filter(block -> block.kind() == Kind.RESULT).toList();
        }


        private Applied run(List<Login> logins) {
            blocks.forEach(this::readItems);
            List<String> failed = byId.values().stream().filter(service -> service.end() == End.FAILED && !written.contains(service.id()))
                .map(BriefingWebLines::failedLine).toList();
            Block target = null;
            for (Block block : blocks) {
                List<Integer> items = remaining.get(block);
                if (items.isEmpty()) {
                    // 로그인 줄로 바꿀 모델 줄만 있던 블록이다. 빈 블록을 남기지 않는다
                    for (int index = block.openLine(); index <= block.closeLine(); index++) {
                        changed.put(index, null);
                    }
                } else if (target == null && items.stream().noneMatch(this::valued)) {
                    target = block;
                }
            }
            if (loginLines.isEmpty() && failed.isEmpty()) {
                return new Applied(render(Map.of()), logins, false);
            }
            if (target == null) {
                List<String> all = new ArrayList<>(loginLines);
                all.addAll(failed);
                int at = newBlockAt();
                List<String> inserted = at < 0 ? List.of(newBlock(all), "") : List.of("", newBlock(all));
                return new Applied(render(Map.of(at, inserted)), logins, true);
            }
            if (kept(remaining.get(target)) + loginLines.size() + failed.size() > AnswerBlocks.MAX_ITEMS) {
                // 멈춘 일 줄만으로 블록이 차서 뒤 항목을 빼도 자리가 없다. 블록의 항목 상한을 넘으면 블록 전체가 읽히지 않으므로 웹 서비스 줄은 바로 뒤의 새 블록에 둔다
                List<String> all = new ArrayList<>(loginLines);
                all.addAll(failed);
                return new Applied(render(Map.of(target.closeLine(), List.of("", newBlock(all)))), logins, true);
            }
            trimOverflow(remaining.get(target), loginLines.size() + failed.size());
            Map<Integer, List<String>> inserted = new HashMap<>();
            if (!loginLines.isEmpty()) {
                inserted.put(lastStop.get(target), loginLines);
            }
            if (!failed.isEmpty()) {
                inserted.merge(target.closeLine() - 1, failed, (left, right) -> {
                    List<String> both = new ArrayList<>(left);
                    both.addAll(right);
                    return both;
                });
            }
            return new Applied(render(inserted), logins, true);
        }


        /** 블록의 항목 줄에서 웹 서비스 줄을 알아보고 속성을 지운다. */
        private void readItems(Block block) {
            List<Integer> items = new ArrayList<>();
            lastStop.put(block, block.openLine());
            for (int index = block.openLine() + 1; index < block.closeLine(); index++) {
                Matcher item = AnswerBlocks.ITEM.matcher(AnswerBlocks.trim(lines.get(index)));
                if (!item.matches()) {
                    continue;
                }
                Map<String, String> attributes = AnswerBlocks.attributes(item.group(1));
                String resume = attributes.get(RESUME);
                if (resume != null && stopIds.contains(resume)) {
                    // 멈춘 일 줄이다. 그대로 두고 로그인 줄을 둘 자리만 기억한다
                    lastStop.put(block, index);
                    items.add(index);
                    if (attributes.remove(WEB) != null) {
                        changed.put(index, itemLine(attributes, item.group(2)));
                    }
                    continue;
                }
                Service service = byId.get(attributes.get(WEB));
                if (service != null && service.end() == End.LOGIN) {
                    changed.put(index, null);
                    continue;
                }
                if (service != null) {
                    written.add(service.id());
                }
                // 모델이 지어낸 [이어 하기] 번호가 로그인 줄의 번호와 겹치지 않게 지운다
                boolean stripped = attributes.remove(WEB) != null;
                stripped = attributes.remove(RESUME) != null || stripped;
                if (stripped) {
                    changed.put(index, itemLine(attributes, item.group(2)));
                }
                items.add(index);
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


        private boolean stop(String resume) {
            return resume != null && stopIds.contains(resume);
        }


        /** 그 블록에서 뺄 수 없는 멈춘 일 줄의 수다. */
        private int kept(List<Integer> items) {
            int count = 0;
            for (int index : items) {
                Matcher item = AnswerBlocks.ITEM.matcher(AnswerBlocks.trim(text(index)));
                if (item.matches() && stop(AnswerBlocks.attributes(item.group(1)).get(RESUME))) {
                    count++;
                }
            }
            return count;
        }


        /** 둘 블록의 항목이 상한을 넘으면 멈춘 일이 아닌 뒤 항목을 뺀다. */
        private void trimOverflow(List<Integer> items, int added) {
            int overflow = items.size() + added - AnswerBlocks.MAX_ITEMS;
            for (int at = items.size() - 1; at >= 0 && overflow > 0; at--) {
                Matcher item = AnswerBlocks.ITEM.matcher(AnswerBlocks.trim(text(items.get(at))));
                if (item.matches() && stop(AnswerBlocks.attributes(item.group(1)).get(RESUME))) {
                    continue;
                }
                changed.put(items.get(at), null);
                overflow--;
            }
        }


        /** 새 블록을 둘 줄 번호다. 첫 글 줄이 블록이나 코드 펜스를 여는 줄이면 맨 앞(-1)이고, 아니면 첫 글 줄(인사) 뒤다. */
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


        /** @param inserted 그 줄 뒤에 둘 줄들이다. -1 이면 맨 앞이다 */
        private String render(Map<Integer, List<String>> inserted) {
            List<String> out = new ArrayList<>(inserted.getOrDefault(-1, List.of()));
            for (int index = 0; index < lines.size(); index++) {
                String line = text(index);
                if (line != null) {
                    out.add(line);
                }
                out.addAll(inserted.getOrDefault(index, List.of()));
            }
            return String.join("\n", out);
        }


        private String text(int index) {
            return changed.containsKey(index) ? changed.get(index) : lines.get(index);
        }
    }
}
