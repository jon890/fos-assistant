package com.bifos.assistant.instruction.domain;

import com.bifos.assistant.instruction.domain.InstructionDocument.Made;
import com.bifos.assistant.shared.util.Sha256;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 코드와 함께 바뀌는 글의 변경 파일 하나다. 앞 모양 번호의 지금 글에 바꿀 짝을 적용해 새 모양 번호의 글을 만든다. 꼴은 {@code db/instructions/README.md} 가 갖는다.
 *
 * @param document 변경 파일의 머리와 본문. 새 지시문이면 그 글이다. 새 지시문이 아니면 머리의 보호 문장은 지금 글에 이미 있는 문장에 더할 것이다
 * @param creates 앞 모양 번호가 없는 새 지시문인가
 */
public record InstructionChange(InstructionDocument document, boolean creates) {

    private static final String CREATE = "create: true";

    /** 보호 문장의 짝은 여는 줄이 다르고 바로 아래에 지키는 것을 적는다. 새 문장은 비울 수 있다. */
    private static final Pattern PAIR = Pattern.compile(
        "<<< 앞(?: guard\\nkeeps: ([^\\n]+))?\\n(.*?)\\n=== 뒤\\n(?:(.*?)\\n)??>>>(?:\\n+|$)", Pattern.DOTALL);


    /**
     * 바꿀 문장과 새 문장이다.
     *
     * @param keeps 보호 문장의 짝이면 새 문장이 지키는 것이고 아니면 null 이다
     */
    private record Pair(String before, String after, String keeps) {
    }


    /**
     * 변경 파일을 읽는다.
     *
     * @throws IllegalArgumentException 머리를 읽지 못했을 때
     */
    public static InstructionChange parse(String text) {
        InstructionDocument read = InstructionDocument.parse(text);
        List<String> others = read.others().stream().filter(line -> !line.equals(CREATE)).toList();
        return new InstructionChange(
            new InstructionDocument(read.id(), null, read.guards(), List.of(), others, read.body()), others.size() != read.others().size());
    }


    public InstructionId id() {
        return document.id();
    }


    /** 이 변경 파일의 해시다. 머리의 {@code #} 안내 줄은 넣지 않는다. */
    public String hash() {
        return Sha256.hex(creates + "\n" + document.render());
    }


    /** 새 지시문의 글이다. */
    public InstructionDocument created() {
        return new InstructionDocument(id(), new Made(null, null, hash()), document.guards(), List.of(), document.others(), document.body());
    }


    /**
     * 앞 모양 번호의 지금 글에 짝을 차례로 적용한 새 글이다. 서버가 비슷한 문장을 골라 바꾸지 않는다. 변경 파일의 머리에 {@code lead} 가 있으면 영어 요지도 바꾼다.
     *
     * <p>보호 문장의 짝은 코드 리뷰를 거친 것이라 확인된 것으로 보고, 머리의 보호 문장과 지키는 것도 함께 바꾼다. 그 짝 없이 이번 변경이 보호 문장을 없애면 거절한다. 앞 글에 이미
     * 없던 보호 문장은 관리자가 확인하고 뺀 것이라 막지 않는다.
     *
     * <p>변경 파일의 머리에 {@code guards} 가 있으면 새 글의 보호 문장에 더한다. 그때는 짝이 없어도 된다.
     *
     * @throws IllegalArgumentException "앞" 문장이 꼭 한 번 나오지 않거나, 더할 보호 문장이 새 글에 없거나, 짝의 모양이 틀렸을 때. 메시지에는 몇 번째인지만 적는다
     */
    public InstructionDocument apply(InstructionDocument previous, int previousRevision) {
        String body = previous.body();
        List<InstructionGuard> guards = new ArrayList<>(previous.guards());
        int number = 0;
        for (Pair pair : pairs()) {
            number += 1;
            int first = body.indexOf(pair.before());
            if (first < 0 || body.indexOf(pair.before(), first + 1) >= 0) {
                throw new IllegalArgumentException("변경 파일의 " + number + "번째 짝에서 바꿀 문장이 지금 글에 꼭 한 번 나오지 않는다");
            }
            body = body.substring(0, first) + pair.after() + body.substring(first + pair.before().length());
            if (pair.keeps() != null) {
                replaceGuard(guards, pair, number);
            }
        }
        for (InstructionGuard guard : guards) {
            if (InstructionGuard.isIn(guard.text(), previous.body()) && !InstructionGuard.isIn(guard.text(), body)) {
                throw new IllegalArgumentException("변경 파일이 guard 로 적지 않은 보호 문장을 바꾼다");
            }
        }
        addGuards(guards, body);
        Made made = new Made(previous.id().contract() + "@r" + previousRevision, previous.bodyHash(), hash());
        InstructionDocument changed = new InstructionDocument(id(), made, guards, previous.acceptedGuards(), previous.others(), "").withBody(body);
        return document.lead().map(changed::withLead).orElse(changed);
    }


    /** 머리에 적은 보호 문장을 더한다. 이미 보호하는 문장이면 지금 것을 그대로 둔다. */
    private void addGuards(List<InstructionGuard> guards, String body) {
        for (int i = 0; i < document.guards().size(); i++) {
            InstructionGuard added = document.guards().get(i);
            if (!InstructionGuard.isIn(added.text(), body)) {
                throw new IllegalArgumentException("변경 파일이 더할 " + (i + 1) + "번째 보호 문장이 지금 글에 없다");
            }
            if (guards.stream().noneMatch(guard -> guard.text().equals(added.text()))) {
                guards.add(added);
            }
        }
    }


    private static void replaceGuard(List<InstructionGuard> guards, Pair pair, int number) {
        List<InstructionGuard> found = guards.stream().filter(guard -> guard.text().equals(pair.before())).toList();
        if (found.size() != 1) {
            throw new IllegalArgumentException("변경 파일의 " + number + "번째 짝이 바꿀 보호 문장이 머리에 없다");
        }
        guards.set(guards.indexOf(found.getFirst()), new InstructionGuard(pair.after(), pair.keeps()));
    }


    private List<Pair> pairs() {
        List<Pair> pairs = new ArrayList<>();
        String text = document.body().strip();
        Matcher matcher = PAIR.matcher(text);
        int end = 0;
        while (end < text.length() && matcher.find(end) && matcher.start() == end) {
            pairs.add(new Pair(matcher.group(2), matcher.group(3) == null ? "" : matcher.group(3), matcher.group(1)));
            end = matcher.end();
        }
        boolean onlyGuards = text.isEmpty() && !document.guards().isEmpty();
        if (pairs.isEmpty() && !onlyGuards || end != text.length()) {
            throw new IllegalArgumentException("변경 파일의 짝을 읽지 못했다");
        }
        return pairs;
    }
}
