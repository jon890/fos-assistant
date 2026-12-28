package com.bifos.assistant.instruction.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 한 판의 지시문 전부다. 바뀌지 않는다. 실행 하나는 시작할 때 받은 한 벌로 끝까지 글을 만든다.
 *
 * <p>모든 선언에 맞는 글이 있을 때만 만들어진다. 일부만 든 한 벌이나 코드의 예비 글은 없다.
 */
public final class InstructionSet {

    private final int edition;
    private final Map<InstructionId, String> bodies;
    private final Map<InstructionId, String> leads;


    private InstructionSet(int edition, Map<InstructionId, String> bodies, Map<InstructionId, String> leads) {
        this.edition = edition;
        this.bodies = Map.copyOf(bodies);
        this.leads = Map.copyOf(leads);
    }


    /**
     * DB 에서 한 번에 읽은 줄로 한 벌을 만든다. 선언에 없는 줄은 보지 않는다.
     *
     * @param rows 판 번호 문서와 지시문의 줄
     * @throws IncompleteInstructionsException 판 번호 문서가 없거나, 없는 글이나 선언에 맞지 않는 글이 하나라도 있을 때
     */
    public static InstructionSet of(InstructionCatalog catalog, Collection<StoredInstruction> rows) {
        Map<String, StoredInstruction> stored = rows.stream().collect(Collectors.toMap(StoredInstruction::documentKey, Function.identity()));
        StoredInstruction editionRow = stored.get(InstructionId.EDITION_DOCUMENT);
        if (editionRow == null) {
            throw new IncompleteInstructionsException(List.of("판 번호 문서가 없다"));
        }
        InstructionEdition edition;
        try {
            edition = InstructionEdition.parse(editionRow.content());
        } catch (IllegalArgumentException ex) {
            throw new IncompleteInstructionsException(List.of(ex.getMessage()));
        }
        List<String> problems = new ArrayList<>();
        Map<InstructionId, String> bodies = new HashMap<>();
        Map<InstructionId, String> leads = new HashMap<>();
        for (InstructionDeclaration declaration : catalog.declarations()) {
            InstructionId id = declaration.id();
            StoredInstruction row = stored.get(id.documentKey());
            if (row == null) {
                problems.add(id + " 의 글이 없다");
                continue;
            }
            if (!Integer.valueOf(row.revision()).equals(edition.revisions().get(id))) {
                problems.add(id + " 의 버전이 판 목록과 다르다");
            }
            try {
                InstructionDocument document = InstructionDocument.parse(row.content());
                if (!document.id().equals(id)) {
                    problems.add(id + " 의 머리가 다른 지시문을 가리킨다");
                }
                declaration.problems(document.body()).forEach(problem -> problems.add(id + " " + problem));
                bodies.put(id, document.body());
                document.lead().ifPresent(lead -> leads.put(id, lead));
                if (ToolInstructions.all().contains(declaration) && document.lead().isEmpty()) {
                    problems.add(id + " 의 머리에 영어 요지가 없다");
                }
            } catch (IllegalArgumentException ex) {
                problems.add(id + " " + ex.getMessage());
            }
        }
        if (!problems.isEmpty()) {
            throw new IncompleteInstructionsException(problems);
        }
        return new InstructionSet(editionRow.revision(), bodies, leads);
    }


    /** 담은 지시문의 수다. */
    public int size() {
        return bodies.size();
    }


    /** 판 번호다. */
    public int edition() {
        return edition;
    }


    /** 실행 기록에 남기는 이 판의 이름이다. */
    public String sourceRef() {
        return "instructions@r" + edition;
    }


    /**
     * 그 지시문의 본문이다. 머리는 없다.
     *
     * @throws IllegalArgumentException 이 한 벌을 만든 목록에 없는 선언일 때
     */
    public String body(InstructionDeclaration declaration) {
        String body = bodies.get(declaration.id());
        if (body == null) {
            throw new IllegalArgumentException("이 한 벌에 없는 지시문이다: " + declaration.id());
        }
        return body;
    }


    /**
     * 그 도구 설명의 영어 요지다.
     *
     * @throws IllegalArgumentException 이 한 벌에 없거나 도구 설명이 아닌 선언일 때
     */
    public String lead(InstructionDeclaration declaration) {
        String lead = leads.get(declaration.id());
        if (lead == null) {
            throw new IllegalArgumentException("이 한 벌에 영어 요지가 없는 지시문이다: " + declaration.id());
        }
        return lead;
    }


    /** 자리가 없는 문장 하나다. */
    public String part(InstructionDeclaration declaration, String name) {
        return part(declaration, name, Map.of());
    }


    /**
     * 그 지시문에서 {@code ## 이름} 아래의 문장 하나에 값을 채운 글이다.
     *
     * @param values 자리의 이름에서 넣을 값으로의 표
     * @throws IllegalArgumentException 이 한 벌에 없는 선언이나 문장이거나 자리에 넣을 값이 없을 때. 자리가 빈 글을 모델에게 주지 않는다
     */
    public String part(InstructionDeclaration declaration, String name, Map<String, String> values) {
        return declaration.part(body(declaration), name, values);
    }
}
