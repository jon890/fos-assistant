package com.bifos.assistant.instruction.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * 이 코드의 선언에 맞는 한 벌을 만들려면 DB 에 무엇을 써야 하는지 정한다. 읽은 줄로 계산만 하고 쓰지 않는다. 기동은 이 계획대로 쓰고, 배포 전 확인은 계획이 서는지만 본다.
 *
 * <ol>
 * <li>지시문이 한 줄도 없으면 사본을 모두 넣는다. 줄이 하나라도 있으면 사본을 읽지 않는다.</li>
 * <li>선언의 모양 번호의 글이 없으면 앞 번호의 지금 글에 변경 파일을 적용해 만든다. 앞 이미지로 되돌린 동안 앞 글만 고쳐졌으면 다시 만든다. 옛 번호의 글은 지우지 않는다.</li>
 * <li>다 쓴 뒤의 글이 모든 선언에 맞는지 본다.</li>
 * </ol>
 *
 * @param seeds 빈 DB 라 사본으로 채우는가
 * @param steps 차례로 쓸 글. 사본이 변경 파일로 만든 글보다 앞이다
 * @param result 다 쓴 뒤의 한 벌
 */
public record InstructionPlan(boolean seeds, List<Step> steps, InstructionSet result) {

    /** 글 하나를 쓰는 방법이다. */
    public enum Action {
        /** 사본을 넣는다. */
        SEED,
        /** 변경 파일로 새 모양 번호의 글을 만든다. */
        CREATE,
        /** 있는 글을 변경 파일로 다시 만든다. */
        REMAKE
    }

    /** 쓸 글 하나다. */
    public record Step(Action action, InstructionId id, String title, InstructionDocument document) {

        /** 본문이 로그에 남지 않게 열쇠만 낸다. */
        @Override
        public String toString() {
            return action + " " + id;
        }
    }


    public InstructionPlan {
        steps = List.copyOf(steps);
    }


    /**
     * 계획을 세운다.
     *
     * @param rows 판 번호 문서와 옛 모양 번호까지의 모든 줄
     * @param copies 저장소의 사본. 빈 DB 일 때만 읽는다
     * @param changes 이미지에 실린 변경 파일
     * @param savedByPerson 그 줄에 사람이 저장하거나 되돌린 버전이 있는가
     * @throws IncompleteInstructionsException 온전한 한 벌을 만들 수 없을 때. 메시지에 본문을 담지 않는다
     */
    public static InstructionPlan of(
        InstructionCatalog catalog, Collection<StoredInstruction> rows, Supplier<Map<InstructionId, InstructionDocument>> copies,
        Map<InstructionId, InstructionChange> changes, Predicate<InstructionId> savedByPerson) {
        Planner planner = new Planner(changes, savedByPerson);
        rows.forEach(row -> planner.rows.put(row.documentKey(), row));
        if (!rows.isEmpty() && !planner.rows.containsKey(InstructionId.EDITION_DOCUMENT)) {
            throw new IncompleteInstructionsException(List.of("판 번호 문서가 없다"));
        }
        if (rows.isEmpty()) {
            planner.seed(catalog, copies.get());
        }
        catalog.declarations().forEach(planner::advance);
        return new InstructionPlan(rows.isEmpty(), planner.steps, InstructionSet.of(catalog, planner.rows.values()));
    }


    /** 쓴 셈 치고 바꿔 가는 줄과 그동안 모은 계획이다. */
    private static final class Planner {

        private final Map<InstructionId, InstructionChange> changes;
        private final Predicate<InstructionId> savedByPerson;
        private final Map<String, StoredInstruction> rows = new HashMap<>();
        private final List<Step> steps = new ArrayList<>();


        private Planner(Map<InstructionId, InstructionChange> changes, Predicate<InstructionId> savedByPerson) {
            this.changes = changes;
            this.savedByPerson = savedByPerson;
        }


        private void seed(InstructionCatalog catalog, Map<InstructionId, InstructionDocument> copies) {
            InstructionEdition edition = new InstructionEdition(new TreeMap<>());
            for (Map.Entry<InstructionId, InstructionDocument> copy : copies.entrySet()) {
                InstructionId id = copy.getKey();
                Step step = new Step(Action.SEED, id, titleOf(catalog, id), copy.getValue().seeded());
                steps.add(step);
                put(id.documentKey(), 1, step.document().render());
                edition = edition.with(id, 1);
            }
            put(InstructionId.EDITION_DOCUMENT, 1, edition.render());
        }


        /** 선언의 모양 번호까지 변경 파일을 차례로 적용한다. 만든 재료가 그대로인 글은 두고, 옛 번호의 글은 고치지 않는다. */
        private void advance(InstructionDeclaration declaration) {
            InstructionId wanted = declaration.id();
            SortedMap<Integer, StoredInstruction> existing = new TreeMap<>();
            for (int contract = 1; contract <= wanted.contract(); contract++) {
                StoredInstruction row = rows.get(wanted.withContract(contract).documentKey());
                if (row != null) {
                    existing.put(contract, row);
                }
            }
            for (int contract = existing.isEmpty() ? 1 : existing.firstKey(); contract <= wanted.contract(); contract++) {
                InstructionId id = wanted.withContract(contract);
                StoredInstruction row = rows.get(id.documentKey());
                StoredInstruction previous = contract == 1 ? null : rows.get(wanted.withContract(contract - 1).documentKey());
                InstructionChange change = changes.get(id);
                if (row != null && upToDate(id, row, previous, change)) {
                    continue;
                }
                InstructionDocument document = made(id, change, previous, row == null ? "" : revertHint(id));
                steps.add(new Step(row == null ? Action.CREATE : Action.REMAKE, id, declaration.title(), document));
                int revision = row == null ? 1 : row.revision() + 1;
                put(id.documentKey(), revision, document.render());
                StoredInstruction edition = rows.get(InstructionId.EDITION_DOCUMENT);
                put(InstructionId.EDITION_DOCUMENT, edition.revision() + 1, parseEdition(edition).with(id, revision).render());
            }
        }


        /**
         * 이미 있는 글이 앞 번호의 지금 글에서 만든 것인지 본다. 앞 이미지로 되돌린 동안 앞 글이 고쳐졌으면 거짓이고, 부르는 쪽이 다시 만든다.
         *
         * @throws IncompleteInstructionsException 적용한 변경 파일이 달라졌거나, 앞 글과 이 글을 사람이 모두 고쳐 서버가 합칠 수 없을 때
         */
        private boolean upToDate(InstructionId id, StoredInstruction row, StoredInstruction previous, InstructionChange change) {
            InstructionDocument.Made made = parse(id, row).made();
            if (made == null) {
                return true;
            }
            if (change != null && !change.hash().equals(made.changeHash())) {
                throw new IncompleteInstructionsException(List.of(id + " 에 이미 적용한 변경 파일이 달라졌다. 고치지 말고 모양 번호를 올린다"));
            }
            if (previous == null || made.fromHash() == null) {
                return true;
            }
            InstructionId from = id.withContract(id.contract() - 1);
            if (parse(from, previous).bodyHash().equals(made.fromHash())) {
                return true;
            }
            if (savedByPerson.test(id)) {
                throw new IncompleteInstructionsException(
                    List.of(id + " 를 만든 뒤 " + from + " 과 " + id + " 을 사람이 모두 고쳤다. " + from + " 을 앞 버전으로 되돌리면 뜬다"));
            }
            return false;
        }


        private void put(String documentKey, int revision, String content) {
            rows.put(documentKey, new StoredInstruction(documentKey, revision, content));
        }
    }


    private static InstructionDocument made(InstructionId id, InstructionChange change, StoredInstruction previous, String hint) {
        if (change == null) {
            throw new IncompleteInstructionsException(List.of(id + (previous == null ? " 의 글도 변경 파일도 없다" : " 를 만들 변경 파일이 없다") + hint));
        }
        if (change.creates() != (previous == null)) {
            throw new IncompleteInstructionsException(List.of(id + (previous == null
                ? " 의 앞 글이 없는데 변경 파일이 새 지시문이 아니다"
                : " 의 앞 글이 있는데 변경 파일이 새 지시문이다")));
        }
        if (previous == null) {
            return change.created();
        }
        try {
            return change.apply(parse(id.withContract(id.contract() - 1), previous), previous.revision());
        } catch (IllegalArgumentException ex) {
            throw new IncompleteInstructionsException(List.of(id + " " + ex.getMessage() + hint));
        }
    }


    /** 이미 만든 글을 다시 만들지 못할 때 덧붙인다. 적용한 변경 파일은 고칠 수 없으므로 앞 글을 되돌리라고 알린다. */
    private static String revertHint(InstructionId id) {
        InstructionId from = id.withContract(id.contract() - 1);
        return ". 변경 파일을 고치지 말고 " + from + " 을 앞 버전으로 되돌린 뒤 그 고침을 " + id + " 에 저장한다";
    }


    private static String titleOf(InstructionCatalog catalog, InstructionId id) {
        return catalog.declarations().stream()
            .filter(declaration -> declaration.id().key().equals(id.key()))
            .map(InstructionDeclaration::title)
            .findFirst()
            .orElseThrow(() -> new IncompleteInstructionsException(List.of(id + " 의 선언이 없는데 사본이 있다")));
    }


    private static InstructionDocument parse(InstructionId id, StoredInstruction row) {
        try {
            return InstructionDocument.parse(row.content());
        } catch (IllegalArgumentException ex) {
            throw new IncompleteInstructionsException(List.of(id + " " + ex.getMessage()));
        }
    }


    private static InstructionEdition parseEdition(StoredInstruction row) {
        try {
            return InstructionEdition.parse(row.content());
        } catch (IllegalArgumentException ex) {
            throw new IncompleteInstructionsException(List.of(ex.getMessage()));
        }
    }
}
