## ADR-20261204 / media-observation-revision: 사진 관찰은 저장 요청마다 불변 revision으로 남긴다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-20261011 / media-observation-cache](archive/ADR-20261011-media-observation-cache.md), [ADR-20261010 / media-observation-storage](archive/ADR-20261010-media-observation-storage.md), [ADR-20261102 / media-observation-request-merge](archive/ADR-20261102-media-observation-request-merge.md)

### 결정

새 요청 UUID는 현재 revision이 요청자가 본 값과 같을 때 새 revision을 만든다. 모델 제출은 현재 사용자의 정정을 덮을 수 없다. 같은 첨부의 요청 UUID와 내용의 해시는 관찰 줄에 저장한다. 같은 UUID와 같은 내용은 최초 revision을 반환하고 내용이 달라졌으면 충돌로 처리한다. 서버 관측 시각은 마이크로초 단위로 저장하고 요청 해시에서 제외한다.

### 이유와 결과

최신 한 줄을 덮으면 사용자의 정정과 이전 요청의 응답이 사라진다. 별도 요청 테이블로 완료 결과를 재사용하는 방식은 쓰지 않는 저장 경로와 경합 검사를 남겼다. 요청과 revision을 한 줄로 두어 재시도를 처리하고, 새 UUID라면 분석 결과가 같아도 revision을 하나 더 만든다.

현재 원본은 [관찰 저장](../../core/src/main/java/com/bifos/assistant/chat/attachment/application/MediaObservationService.java)과 [관찰의 유일 제약](../../core/src/main/java/com/bifos/assistant/chat/attachment/domain/MediaObservation.java)에 있다.
