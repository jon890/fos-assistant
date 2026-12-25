package com.bifos.assistant.memory.application.dto;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * 하루 정리 실행의 쓰기 범위다(ADR-20261204 / memory-job-runs, ADR-20261214 / memory-organize-all-areas). 보통 실행은 이 값 없이 쓴다. 규칙은
 * {@code docs/features/memory/memory-topic-thread/design.md} 의 「하루 정리(PR2)」 가 갖는다.
 *
 * @param collections 그 실행이 읽고 쓰는 collection 집합. 비어 있으면 쓰기를 모두 거절한다
 * @param executionIds 그 사용자의 오늘(서비스 시간대) 하루 정리가 쓸 수 있는 실행 번호. 자정을 넘겨 도는 어제 실행도 든다
 * @param since 하루 상한을 셀 기록의 시작 시각(오늘 자정). 이 시각 뒤에 이 실행들이 남긴 기록만 센다
 */
public record OrganizeScope(Set<String> collections, Set<Long> executionIds, Instant since) {

    public OrganizeScope {
        collections = Set.copyOf(collections);
        executionIds = Set.copyOf(executionIds);
    }


    /**
     * 하루 정리 쓰기 하나를 받을지의 판정이다.
     *
     * @param refusal 받지 않는 까닭. 받으면 null 이다
     * @param proposals {@code replaces} 가운데 그 collection 집합의 남은 제안 번호. 쓰기가 끝나면 지운다
     */
    public record Gate(Refusal refusal, List<Long> proposals) {

        public Gate {
            proposals = List.copyOf(proposals);
        }


        public boolean refused() {
            return refusal != null;
        }
    }

    /**
     * 하루 정리 쓰기의 출처다. 판정이 처음 읽을 때 잠근 줄이다.
     *
     * @param proposals {@code replaces} 가운데 그 collection 집합의 남은 제안 번호
     * @param olds {@code replaces} 가운데 지금 합칠 수 있는 옛 문서 번호
     */
    public record Sources(List<Long> proposals, List<Long> olds) {

        public Sources {
            proposals = List.copyOf(proposals);
            olds = List.copyOf(olds);
        }
    }

    /** 하루 정리 쓰기를 받지 않는 까닭이다. */
    public enum Refusal {
        /** 합칠 옛 문서나 옮길 제안 없이 새로 만들거나, 깨진 연결이 없는 문서를 고치려 했다. 정리는 새 기억을 만들지 않는다. */
        NO_SOURCE,
        /** 하루 정리 트리에서 예매와 딸린 기록의 묶음을 새로 쓰거나 고치거나 합치려 했다. 묶음은 읽고 보관만 한다. */
        LINKED_RECORD,
        /** 그날 그 사용자의 합치기와 보관이 하루 상한에 닿았다. */
        DAILY_LIMIT
    }
}
