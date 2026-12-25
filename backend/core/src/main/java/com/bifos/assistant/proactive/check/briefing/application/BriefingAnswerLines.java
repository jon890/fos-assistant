package com.bifos.assistant.proactive.check.briefing.application;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.ResultBlock;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Span;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.End;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Login;
import com.bifos.assistant.proactive.check.domain.BriefingWebLines.Service;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 모델이 정한 줄의 위치를 살리고, 입력에서 확인한 멈춘 일과 웹 서비스 안내가 빠지면 끝에 보완한다. */
final class BriefingAnswerLines {

    /** 고를 것이 없을 때 모델이 답하는 표시다. 예약 작업의 「보고할 것 없음」 과 같은 글이다. */
    static final String SILENT = "[SILENT]";
    static final String EMPTY_LEAD = "어제 멈춘 일이 있어요.";
    private static final String STOP_TITLE = "멈춘 일";
    private static final String WEB_TITLE = "웹 서비스";
    private static final String RESUME = "resume";
    private static final Pattern DONE = Pattern.compile("<resume-done\\b([^>]*?)/?>(?:\\s*</resume-done>)?");
    private static final Pattern DONE_IDS = Pattern.compile("\\bids\\s*=\\s*\"([^\"]*)\"");

    private final Map<String, Stop> stops;
    private final Set<String> done;
    private final Map<String, Service> services;
    private final Map<String, Login> logins = new LinkedHashMap<>();
    private final Set<String> visibleResumes = new HashSet<>();
    private final Set<String> writtenWeb = new HashSet<>();
    private final List<String> chunks = new ArrayList<>();
    private int insertionPoint = -1;
    private int lastList = -1;
    private int itemCount;


    record Applied(String answer, List<Login> logins, Set<String> done) {
    }

    private record Line(String text, String resume, String web) {
    }


    private BriefingAnswerLines(String output, List<Stop> stops, List<Service> services) {
        this.stops = stops.stream().collect(Collectors.toMap(Stop::id, Function.identity(), (first, second) -> first, LinkedHashMap::new));
        this.done = doneIds(output, this.stops.keySet());
        this.services = services.stream()
            .collect(Collectors.toMap(Service::id, Function.identity(), (first, second) -> first, LinkedHashMap::new));
        int number = stops.size();
        for (Service service : this.services.values()) {
            if (service.end() == End.LOGIN) {
                logins.put(service.id(), new Login("r" + ++number, service.id()));
            }
        }
    }


    static Applied apply(String output, List<Stop> stops, List<Service> services, String pluginFallback) {
        return new BriefingAnswerLines(output, stops, services).apply(output, pluginFallback);
    }


    private Applied apply(String output, String pluginFallback) {
        String answer = withoutDone(output);
        boolean empty = answer.isBlank() || SILENT.equals(answer.strip());
        if (!empty) {
            read(answer);
        }
        List<String> missingStops = stops.values().stream()
            .filter(stop -> !done.contains(stop.id()) && !visibleResumes.contains(stop.id()))
            .map(BriefingAnswerLines::defaultStop).toList();
        List<String> missingLogins = logins.values().stream().filter(login -> !visibleResumes.contains(login.resumeId()))
            .map(login -> BriefingWebLines.loginLine(services.get(login.webId()), login, null)).toList();
        List<String> missingWeb = new ArrayList<>(missingLogins);
        services.values().stream().filter(service -> service.end() == End.FAILED && !writtenWeb.contains(service.id()))
            .map(BriefingWebLines::failedLine).forEach(missingWeb::add);
        if (empty && missingStops.isEmpty() && missingWeb.isEmpty()) {
            return new Applied(answer.strip(), List.of(), done);
        }
        if (empty) {
            chunks.add(missingStops.isEmpty() ? BriefingWebLines.EMPTY_LEAD : EMPTY_LEAD);
        }
        if (insertionPoint < 0) {
            insertionPoint = chunks.size();
        }
        append(STOP_TITLE, missingStops, true);
        append(WEB_TITLE, missingWeb, !missingLogins.isEmpty());
        if (empty && pluginFallback != null && !pluginFallback.isBlank()) {
            chunks.add("");
            chunks.add(pluginFallback);
        }
        return new Applied(String.join("\n", chunks), List.copyOf(logins.values()), done);
    }


    /** 닫힌 결과 블록만 다듬는다. 모양이 아직 맞지 않아도 두 종류의 안내를 먼저 정규화한다. */
    private void read(String answer) {
        List<String> lines = List.of(answer.split("\n", -1));
        var scan = AnswerBlocks.scan(lines);
        int line = 0;
        for (Span span : scan.spans()) {
            if (span.kind() != AnswerBlocks.Kind.RESULT) {
                continue;
            }
            chunks.addAll(lines.subList(line, span.openLine()));
            rewriteBlock(lines.get(span.openLine()), lines.subList(span.openLine() + 1, span.closeLine()), lines.get(span.closeLine()));
            line = span.closeLine() + 1;
        }
        if (scan.unclosedLine() >= 0) {
            chunks.addAll(lines.subList(line, scan.unclosedLine()));
            insertionPoint = chunks.size();
            line = scan.unclosedLine();
        }
        chunks.addAll(lines.subList(line, lines.size()));
    }


    private void rewriteBlock(String open, List<String> body, String close) {
        Set<String> candidates = new HashSet<>();
        List<Line> lines = new ArrayList<>();
        for (String text : body) {
            Line line = normalize(text);
            if (line == null || line.resume() != null && (visibleResumes.contains(line.resume()) || !candidates.add(line.resume()))) {
                continue;
            }
            lines.add(line);
        }
        String raw = block(open, lines, close);
        ResultBlock parsed = AnswerBlocks.parseResult(raw).orElse(null);
        if (parsed != null && parsed.lines() && !candidates.isEmpty()) {
            open = withoutFocus(open);
            raw = block(open, lines, close);
            visibleResumes.addAll(candidates);
        } else if (!candidates.isEmpty()) {
            // 값이 남은 영수증이나 화면이 읽지 못하는 블록에 이어 하기 줄을 두면 단추가 없다.
            lines.removeIf(line -> line.resume() != null);
            raw = block(open, lines, close);
            parsed = AnswerBlocks.parseResult(raw).orElse(null);
        }
        if (lines.stream().allMatch(line -> line.text().isBlank())) {
            return;
        }
        if (parsed != null) {
            lines.stream().map(Line::web).filter(Objects::nonNull).forEach(writtenWeb::add);
            findList(open, parsed);
        }
        chunks.add(raw);
    }


    private void findList(String open, ResultBlock parsed) {
        Matcher header = AnswerBlocks.RESULT_OPEN.matcher(AnswerBlocks.trim(open));
        if (!header.matches() || !parsed.lines()) {
            return;
        }
        String focus = AnswerBlocks.attributes(header.group(1)).get("focus");
        if (!"list".equals(focus) && !("total".equals(focus) && parsed.total() != null)) {
            lastList = chunks.size();
            itemCount = parsed.items().size();
        }
    }


    private Line normalize(String text) {
        Matcher item = AnswerBlocks.ITEM.matcher(AnswerBlocks.trim(text));
        if (!item.matches()) {
            return new Line(text, null, null);
        }
        Map<String, String> attrs = AnswerBlocks.attributes(item.group(1));
        String resume = attrs.remove(RESUME);
        String login = attrs.remove("login");
        String web = attrs.remove("web");
        Stop stop = stops.get(resume);
        if (stop != null) {
            return done.contains(resume) ? null : stopLine(item.group(2), attrs, stop);
        }
        Login verified = logins.get(login);
        if (verified != null) {
            return new Line(BriefingWebLines.loginLine(services.get(login), verified, attrs.get("note")), verified.resumeId(), null);
        }
        Service service = services.get(web);
        // 확인되지 않은 로그인 안내는 지우되, 읽은 서비스의 소식에 잘못 붙은 login 때문에 소식까지 버리지 않는다.
        if (login != null && (service == null || service.end() != End.READ) || service != null && service.end() == End.LOGIN) {
            return null;
        }
        return new Line(resume == null && web == null ? text : itemLine(attrs, item.group(2)), null, service == null ? null : web);
    }


    private static Line stopLine(String label, Map<String, String> attrs, Stop stop) {
        attrs.remove("value");
        attrs.put(RESUME, stop.id());
        String fixed = AnswerBlocks.trim(AnswerBlocks.unescape(label)).isEmpty() ? stopLabel(stop) : label;
        return new Line(itemLine(attrs, fixed), stop.id(), null);
    }


    private void append(String title, List<String> missing, boolean withResume) {
        int added = 0;
        if (lastList >= 0 && !missing.isEmpty() && itemCount < AnswerBlocks.MAX_ITEMS) {
            added = Math.min(missing.size(), AnswerBlocks.MAX_ITEMS - itemCount);
            String block = chunks.get(lastList);
            if (withResume) {
                int opening = block.indexOf('\n');
                block = withoutFocus(block.substring(0, opening)) + block.substring(opening);
            }
            int closing = block.lastIndexOf('\n');
            chunks.set(lastList, block.substring(0, closing) + "\n" + String.join("\n", missing.subList(0, added)) + block.substring(closing));
            itemCount += added;
        }
        while (added < missing.size()) {
            int end = Math.min(added + AnswerBlocks.MAX_ITEMS, missing.size());
            String block = "<result title=\"" + title + "\">\n" + String.join("\n", missing.subList(added, end)) + "\n" + AnswerBlocks.RESULT_CLOSE;
            int at = lastList < 0 ? insertionPoint : lastList + 1;
            if (at > 0 && !chunks.get(at - 1).isBlank()) {
                chunks.add(at++, "");
            }
            chunks.add(at, block);
            if (at + 1 < chunks.size() && !chunks.get(at + 1).isBlank()) {
                chunks.add(at + 1, "");
            }
            lastList = at;
            itemCount = end - added;
            added = end;
        }
    }


    private static String block(String open, List<Line> body, String close) {
        return open + "\n" + body.stream().map(Line::text).collect(Collectors.joining("\n")) + "\n" + close;
    }


    private static String withoutFocus(String open) {
        Matcher header = AnswerBlocks.RESULT_OPEN.matcher(AnswerBlocks.trim(open));
        if (!header.matches()) {
            return open;
        }
        Map<String, String> attrs = AnswerBlocks.attributes(header.group(1));
        return attrs.remove("focus") == null ? open : "<result" + attributes(attrs) + ">";
    }


    private static String itemLine(Map<String, String> attrs, String rawLabel) {
        return "<item" + attributes(attrs) + ">" + rawLabel + "</item>";
    }


    private static String attributes(Map<String, String> attrs) {
        StringBuilder out = new StringBuilder();
        attrs.forEach((name, value) -> out.append(' ').append(name).append("=\"").append(AnswerBlocks.escape(value)).append('"'));
        return out.toString();
    }


    private static String stopLabel(Stop stop) {
        String name = BriefingWebLines.limited(stop.name(), AnswerBlocks.MAX_LABEL);
        return AnswerBlocks.escape(name.isEmpty() ? STOP_TITLE : name);
    }


    /** 모델이 쓰지 않은 멈춘 일의 정해 둔 줄이다. 답에 저장되므로 모델에 준 자리만 쓰고, 사이트가 밝힌 이름은 넣지 않는다. */
    static String defaultStop(Stop stop) {
        String place = BriefingWebLines.oneLine(stop.place());
        String note = place.isEmpty() ? "사람을 기다리다 멈췄어요" : place + "에서 멈췄어요";
        return "<item emoji=\"⏸\" note=\"" + AnswerBlocks.escape(BriefingWebLines.limited(note, AnswerBlocks.MAX_NOTE)) + "\" resume=\""
            + AnswerBlocks.escape(stop.id()) + "\">" + stopLabel(stop) + "</item>";
    }


    static Set<String> doneIds(String output, Set<String> known) {
        if (output == null || output.isBlank()) {
            return Set.of();
        }
        return output.lines()
            .map(line -> DONE.matcher(AnswerBlocks.trim(line)))
            .filter(Matcher::matches)
            .map(done -> DONE_IDS.matcher(done.group(1)))
            .filter(Matcher::find)
            .flatMap(ids -> List.of(ids.group(1).split("[\\s,]+")).stream())
            .filter(known::contains)
            .collect(Collectors.toUnmodifiableSet());
    }


    private static String withoutDone(String output) {
        if (output == null) {
            return "";
        }
        return Arrays.stream(output.split("\n", -1))
            .filter(line -> !DONE.matcher(AnswerBlocks.trim(line)).matches())
            .collect(Collectors.joining("\n"));
    }
}
