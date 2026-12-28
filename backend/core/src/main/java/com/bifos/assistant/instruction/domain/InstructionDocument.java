package com.bifos.assistant.instruction.domain;

import com.bifos.assistant.shared.util.Sha256;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 저장한 지시문 하나다. {@code ---} 로 감싼 머리와 그 아래의 본문이다. 머리는 모델에 보내지 않는다.
 *
 * <p>모르는 머리 줄은 읽지 않고 그대로 두었다가 저장할 때 다시 쓴다. 뒤의 이미지가 칸을 더한 글을 앞 이미지가 읽고 저장해도 그 칸이 사라지지 않는다.
 *
 * @param made 변경 파일로 만든 글이면 만든 재료. 첫 채우기로 넣은 글이면 null 이다
 * @param acceptedGuards 관리자가 확인하고 뺀 보호 문장. {@code guards} 에는 그대로 남아 있다
 * @param others 모르는 머리 줄
 */
public record InstructionDocument(
    InstructionId id, Made made, List<InstructionGuard> guards, List<String> acceptedGuards, List<String> others, String body) {


    private static final Pattern DOCUMENT = Pattern.compile("---\\n(.*?)\\n---\\n(.*)", Pattern.DOTALL);

    private static final Pattern FROM = Pattern.compile("([1-9]\\d{0,5})@r([1-9]\\d{0,8})");

    private static final String KEY = "key: ";
    private static final String CONTRACT = "contract: ";
    private static final String FROM_FIELD = "from: ";
    private static final String FROM_HASH = "from-hash: ";
    private static final String CHANGE_HASH = "change-hash: ";
    private static final String GUARDS = "guards:";
    private static final String GUARD_TEXT = "  - text: ";
    private static final String GUARD_KEEPS = "    keeps: ";
    private static final String ACCEPTED_GUARDS = "accepted-guards:";
    private static final String LEAD = "lead: ";
    private static final String ITEM = "  - ";

    /**
     * 변경 파일로 만든 글의 재료다. 다시 배포할 때 재료가 달라졌는지 비교한다.
     *
     * @param from 앞 모양 번호의 버전({@code 1@r12}). 새 지시문이면 null 이다
     * @param fromHash 앞 본문의 해시. 새 지시문이면 null 이다
     * @param changeHash 변경 파일의 해시
     */
    public record Made(String from, String fromHash, String changeHash) {
    }


    public InstructionDocument {
        guards = List.copyOf(guards);
        acceptedGuards = List.copyOf(acceptedGuards);
        others = List.copyOf(others);
    }


    /**
     * 저장한 글이나 사본을 읽는다. 줄바꿈은 {@code \n} 으로 맞추고 본문 끝의 빈 줄은 뺀다. 머리에서 {@code #} 으로 시작하는 줄은 사본의 안내라 버린다.
     *
     * @throws IllegalArgumentException 머리를 읽지 못했을 때. 메시지에 본문을 담지 않는다
     */
    public static InstructionDocument parse(String text) {
        Matcher matcher = DOCUMENT.matcher(text.replace("\r\n", "\n"));
        if (!matcher.matches()) {
            throw new IllegalArgumentException("지시문의 머리를 읽지 못했다");
        }
        List<String> lines = new ArrayList<>(matcher.group(1).lines().filter(line -> !line.startsWith("#") && !line.isBlank()).toList());
        String key = take(lines, KEY).orElseThrow(() -> new IllegalArgumentException("지시문의 머리에 key 가 없다"));
        String contract = take(lines, CONTRACT).orElseThrow(() -> new IllegalArgumentException("지시문의 머리에 contract 가 없다"));
        Made made = takeMade(lines);
        List<InstructionGuard> guards = takeGuards(lines);
        List<String> accepted = takeBlock(lines, ACCEPTED_GUARDS).stream().map(line -> after(ITEM, line)).toList();
        return new InstructionDocument(InstructionId.parse(key + "@" + contract), made, guards, accepted, lines, matcher.group(2).stripTrailing());
    }


    /** 본문만 바꾼 글이다. 확인하고 뺀 보호 문장이 본문에 다시 들어왔으면 그 확인을 지운다. */
    public InstructionDocument withBody(String newBody) {
        List<String> accepted = acceptedGuards.stream().filter(text -> !InstructionGuard.isIn(text, newBody)).toList();
        return new InstructionDocument(id, made, guards, accepted, others, newBody);
    }


    /** 이 글에서 바뀌거나 빠진 보호 문장이다. 관리자가 확인하고 뺀 것도 든다. 뜻이 같은지는 보지 않는다. */
    public List<InstructionGuard> changedGuards() {
        return guards.stream().filter(guard -> !InstructionGuard.isIn(guard.text(), body)).toList();
    }


    /**
     * 바뀐 보호 문장 하나를 관리자가 확인한 글이다.
     *
     * @param newText 대신 보호할 본문의 문장. 이미 보호하던 문장이면 지키는 것을 하나로 합친다. null 이면 보호 문장 없이 저장하는 것이고, 지키던 것을 알 수 있게 목록에는 남긴다
     * @throws IllegalArgumentException 새 문장이 비었거나 본문의 온전한 문장이 아닐 때
     */
    public InstructionDocument confirmed(InstructionGuard guard, String newText) {
        List<InstructionGuard> nextGuards = new ArrayList<>(guards);
        List<String> accepted = new ArrayList<>(acceptedGuards);
        if (newText == null) {
            accepted.add(guard.text());
        } else {
            String text = InstructionGuard.sentenceIn(newText, body);
            List<InstructionGuard> same = guards.stream().filter(other -> other != guard && other.text().equals(text)).toList();
            String keeps = Stream.concat(same.stream(), Stream.of(guard)).map(InstructionGuard::keeps).distinct().collect(Collectors.joining(" / "));
            nextGuards.set(nextGuards.indexOf(guard), new InstructionGuard(text, keeps));
            nextGuards.removeAll(same);
        }
        return new InstructionDocument(id, made, nextGuards, accepted, others, body);
    }


    /** 그 버전의 본문으로 되돌린 글이다. 그때의 보호 문장이 본문에 돌아왔는데 지금 목록에 없으면 다시 보호한다. */
    public InstructionDocument restoredTo(InstructionDocument version) {
        List<InstructionGuard> back = version.guards().stream()
            .filter(guard -> InstructionGuard.isIn(guard.text(), version.body()) && guards.stream().noneMatch(now -> now.text().equals(guard.text()))).toList();
        return new InstructionDocument(id, made, Stream.concat(guards.stream(), back.stream()).toList(), acceptedGuards, others, body).withBody(version.body());
    }


    /** 사본을 빈 DB 에 처음 넣을 글이다. 내보낸 DB 에서 무엇으로 만들었는지는 이 DB 에 없는 줄을 가리키므로 뺀다. */
    public InstructionDocument seeded() {
        return new InstructionDocument(id, null, guards, acceptedGuards, others, body);
    }


    /** 도구 설명의 영어 요지다. 도구 설명이 아니거나 비었으면 빈 값이다. */
    public Optional<String> lead() {
        return others.stream().filter(line -> line.startsWith(LEAD)).map(line -> line.substring(LEAD.length()).strip()).filter(lead -> !lead.isEmpty())
            .findFirst();
    }


    /** 머리의 영어 요지만 바꾼 글이다. */
    InstructionDocument withLead(String lead) {
        List<String> changed = Stream.concat(others.stream().filter(line -> !line.startsWith(LEAD)), Stream.of(LEAD + lead)).toList();
        return new InstructionDocument(id, made, guards, acceptedGuards, changed, body);
    }


    /** 이 본문의 해시다. 다음 모양 번호의 글이 {@code from-hash} 로 갖는다. */
    public String bodyHash() {
        return Sha256.hex(body);
    }


    /** 저장할 글이다. */
    public String render() {
        List<String> header = new ArrayList<>(List.of(KEY + id.key(), CONTRACT + id.contract()));
        if (made != null) {
            if (made.from() != null) {
                header.addAll(List.of(FROM_FIELD + made.from(), FROM_HASH + made.fromHash()));
            }
            header.add(CHANGE_HASH + made.changeHash());
        }
        if (!guards.isEmpty()) {
            header.add(GUARDS);
            guards.forEach(guard -> header.addAll(List.of(GUARD_TEXT + guard.text(), GUARD_KEEPS + guard.keeps())));
        }
        if (!acceptedGuards.isEmpty()) {
            header.add(ACCEPTED_GUARDS);
            acceptedGuards.forEach(text -> header.add(ITEM + text));
        }
        header.addAll(others);
        return "---\n" + String.join("\n", header) + "\n---\n" + body;
    }


    private static Optional<String> take(List<String> lines, String field) {
        List<String> found = lines.stream().filter(line -> line.startsWith(field)).toList();
        if (found.size() > 1) {
            throw new IllegalArgumentException("지시문의 머리에 같은 칸이 둘이다: " + field.strip());
        }
        lines.removeAll(found);
        return found.stream().findFirst().map(line -> line.substring(field.length()).strip());
    }


    private static Made takeMade(List<String> lines) {
        String from = take(lines, FROM_FIELD).orElse(null);
        String fromHash = take(lines, FROM_HASH).orElse(null);
        String changeHash = take(lines, CHANGE_HASH).orElse(null);
        if (from == null && fromHash == null && changeHash == null) {
            return null;
        }
        if (changeHash == null || (from == null) != (fromHash == null) || (from != null && !FROM.matcher(from).matches())) {
            throw new IllegalArgumentException("지시문의 머리에서 from, from-hash, change-hash 를 읽지 못했다");
        }
        return new Made(from, fromHash, changeHash);
    }


    private static List<InstructionGuard> takeGuards(List<String> lines) {
        List<String> block = takeBlock(lines, GUARDS);
        if (block.size() % 2 != 0) {
            throw unreadableList();
        }
        List<InstructionGuard> guards = new ArrayList<>();
        for (int i = 0; i < block.size(); i += 2) {
            guards.add(new InstructionGuard(after(GUARD_TEXT, block.get(i)), after(GUARD_KEEPS, block.get(i + 1))));
        }
        return guards;
    }


    /** 그 칸의 이름 줄과 아래의 들여 쓴 줄을 꺼낸다. */
    private static List<String> takeBlock(List<String> lines, String field) {
        int start = lines.indexOf(field);
        List<String> block = new ArrayList<>();
        if (start >= 0) {
            lines.remove(start);
            while (start < lines.size() && lines.get(start).startsWith(" ")) {
                block.add(lines.remove(start));
            }
        }
        return block;
    }


    private static String after(String prefix, String line) {
        if (!line.startsWith(prefix)) {
            throw unreadableList();
        }
        return line.substring(prefix.length());
    }


    private static IllegalArgumentException unreadableList() {
        return new IllegalArgumentException("지시문의 머리에서 보호 문장을 읽지 못했다");
    }
}
