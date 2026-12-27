package com.bifos.assistant.browser.lock.application;

import java.util.function.IntSupplier;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * 한 사람의 브라우저 자리마다 하나씩 둔 차례 줄이다(docs/features/browser/browser-per-subtask/design.md 의 DECISION7). 자리가 하나면 줄도 하나다. 자리를 세지
 * 않는다. 자리를 몇 개 줄지는 배정기({@code BrowserSeats})가 정하고, 여기에는 받은 자리의 줄만 둔다.
 *
 * <p>모든 칸과 메서드는 이 객체를 잠그고 쓴다. 한 사람의 줄을 모두 이 잠금 하나로 묶어, 기다리는 일을 다른 줄로 옮기는 사이 같은 일이 두 줄에 서거나 두 자리를 받지
 * 않게 한다.
 *
 * <p>자리를 받은 적 있는 일은 그 자리의 줄에만 선다. 탭과 로그인이 그 브라우저에 있어서다. 다른 줄로 옮기는 것은 자리를 받은 적 없는 새 일뿐이다.
 */
final class BrowserSeatLines {

    /** 누구나 갖는 첫 자리다. */
    static final int FIRST_SEAT = 1;

    private final TreeMap<Integer, BrowserTurnLine> lines = new TreeMap<>();
    private final IntSupplier limit;
    /** 기다리는 쪽을 깨운 횟수다. 차례를 확인하고 기다리기 전에 늘었으면 그 신호를 놓치지 않도록 기다리지 않고 다시 확인한다 */
    long signals;


    /** @param limit 한 사람의 상한. 상한을 낮춘 뒤에도 남은 자리는 쓰던 일만 쓰고 새 일은 받지 않는다 */
    BrowserSeatLines(IntSupplier limit) {
        this.limit = limit;
        open(FIRST_SEAT);
    }


    /** 배정기가 준 자리의 줄을 연다. 이미 있으면 그대로다. */
    BrowserTurnLine open(int seatNo) {
        return lines.computeIfAbsent(seatNo, no -> new BrowserTurnLine(this, no));
    }


    Optional<BrowserTurnLine> line(int seatNo) {
        return Optional.ofNullable(lines.get(seatNo));
    }


    List<BrowserTurnLine> all() {
        return List.copyOf(lines.values());
    }


    /** 이 사람의 어느 줄에서든 기다리는 쪽을 깨운다. 아직 기다리기 전인 쪽도 알도록 횟수를 함께 올린다. */
    void wake() {
        signals++;
        notifyAll();
    }


    /** 그 열쇠가 서 있거나 마지막으로 받은 자리의 줄이다. 어느 줄도 모르는 열쇠면 첫 자리의 줄이다. */
    BrowserTurnLine of(String key) {
        return known(key).orElseGet(() -> lines.get(FIRST_SEAT));
    }


    /**
     * 차례를 청하는 열쇠가 설 줄이다. 자기 자리가 있으면 그 줄이고, 같은 대화의 앞 답이 맡아 둔 자리가 있으면 그 줄이다. 새 일은 빈 자리를 먼저 받고, 없으면 사람이나 확인을
     * 기다리지 않는 줄에 선다. 어디에 서도 받는 순서는 같다({@link #bringOldest}).
     *
     * @param human 그 줄의 자리를 사람이 쥐었는가. 줄이 비어 있어도 사람이 쥔 자리는 빈 자리가 아니다
     */
    BrowserTurnLine place(String key, Long conversationId, boolean parks, Predicate<BrowserTurnLine> human) {
        return known(key)
            .or(() -> parks ? Optional.empty() : find(line -> line.keepsSeatOf(conversationId)))
            .or(() -> find(line -> takesNew(line) && line.free() && !human.test(line)))
            .or(() -> find(line -> takesNew(line) && line.reserved.isEmpty() && !human.test(line)))
            .orElseGet(() -> lines.get(FIRST_SEAT));
    }


    /** 승인한 실행이 설 줄이다. 그 승인을 낸 일의 자리에서만 실행한다. */
    BrowserTurnLine placeApproval(String key, Optional<String> origin, Predicate<BrowserTurnLine> human) {
        return known(key).or(() -> origin.flatMap(this::known)).orElseGet(() -> place(key, null, false, human));
    }


    /**
     * 자리를 하나 더 열어야 하는가. 자리를 받은 적 없는 새 일이 기다리는데 바로 줄 빈 자리가 없을 때다.
     *
     * @return 그렇다면 이미 연 자리의 번호. 아니면 비어 있다
     */
    Optional<Set<Integer>> crowded(Predicate<BrowserTurnLine> human) {
        boolean waiting = lines.values().stream().anyMatch(line -> line.newcomers().findAny().isPresent());
        // 새 일이 서 있는 줄도 쥔 쪽이 없으면 곧 그 일이 받는다
        boolean room = lines.values().stream().anyMatch(line -> takesNew(line) && line.idle() && !human.test(line));
        return waiting && !room ? Optional.of(Set.copyOf(lines.keySet())) : Optional.empty();
    }


    /** 이 줄의 자리가 비었을 때 다른 줄에서 더 오래 기다린 새 일을 이 줄의 맨 앞으로 데려온다. 이 줄의 맨 앞이 더 오래 기다렸으면 그대로다. */
    void bringOldest(BrowserTurnLine to) {
        if (!takesNew(to)) {
            return;
        }
        record Waiter(BrowserTurnLine line, String key) {
            Instant since() {
                // 서버가 다시 뜬 뒤 다시 세운 하위 작업은 시각이 없다. 뜨기 전부터 기다렸으므로 가장 앞이다
                return line.since.getOrDefault(key, Instant.MIN);
            }
        }
        Optional<Waiter> oldest = lines.values().stream().filter(line -> line != to)
            .flatMap(line -> line.newcomers().map(key -> new Waiter(line, key)))
            .min(Comparator.comparing(Waiter::since));
        oldest.filter(found -> to.waiting.isEmpty() || found.since().isBefore(new Waiter(to, to.waiting.getFirst()).since()))
            .ifPresent(found -> to.takeFrom(found.line(), found.key()));
    }


    /** 그 일이 그 자리를 쓰는가. 어느 자리도 받지 않은 일이면 첫 자리로 본다. 그 일의 화면이 첫 자리의 브라우저로 열리기 때문이다. */
    boolean usesSeat(String key, int seatNo) {
        return of(key).seatNo == seatNo;
    }


    /** 자리를 받은 적 없는 새 일을 받는 줄인가. */
    private boolean takesNew(BrowserTurnLine line) {
        return line.seatNo == FIRST_SEAT || line.seatNo <= limit.getAsInt();
    }


    /** 연 자리의 수다. */
    int count() {
        return lines.size();
    }


    /** 그 일이 쓰는 자리의 번호다. 자리가 하나면 그 자리이고, 어느 자리도 받지 않은 일이면 비어 있다. */
    Optional<Integer> seatOf(String key) {
        return (lines.size() == 1 ? Optional.of(lines.get(FIRST_SEAT)) : known(key)).map(line -> line.seatNo);
    }


    /** 이 줄의 자리가 비면 받을 일이 있는가. 다른 줄에 선 새 일도 센다. */
    boolean awaited(BrowserTurnLine line) {
        return !line.waiting.isEmpty() || !line.approvals.isEmpty()
            || takesNew(line) && lines.values().stream().filter(other -> other != line).anyMatch(other -> other.newcomers().findAny().isPresent());
    }


    /** 앞 일의 자리를 이어받을 열쇠를 다른 줄에서 뺀다. 한 일이 두 자리를 쥐지 않게 한다. */
    void leaveOthers(String key, BrowserTurnLine keep) {
        lines.values().stream().filter(line -> line != keep && line.inLine(key)).forEach(line -> line.leave(key));
    }


    /** 같은 열쇠를 두 줄이 알면 지금 서 있는 줄이 앞선다. */
    private Optional<BrowserTurnLine> known(String key) {
        return find(line -> line.inLine(key)).or(() -> find(line -> line.remembers(key)));
    }


    private Optional<BrowserTurnLine> find(Predicate<BrowserTurnLine> matches) {
        return lines.values().stream().filter(matches).findFirst();
    }
}
