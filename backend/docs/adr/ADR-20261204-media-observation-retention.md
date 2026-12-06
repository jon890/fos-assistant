## ADR-20261204 / media-observation-retention: 사진 관찰은 원본 첨부의 수명을 따른다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `domain-policy`
- 이전 기록: [ADR-20261010 / media-observation-storage](archive/ADR-20261010-media-observation-storage.md)

### 결정

관찰을 읽고 쓸 때 원본의 접근 권한과 지문을 확인한다. 첨부나 대화 삭제를 요청하는 트랜잭션에서 해당 관찰을 지운다. 만료되거나 소유 조건이 어긋난 관찰은 정리 작업이 지운다.

### 이유와 결과

관찰이나 요청에 별도 보관 기간을 두면 원본에 접근할 수 없어진 뒤에도 그 내용을 다시 꺼낼 수 있다. 파일 처리나 Hermes 정리가 늦어져도 삭제 요청이 커밋되면 관찰에 접근할 수 없다.

현재 원본은 [관찰 읽기와 쓰기](../../core/src/main/java/com/bifos/assistant/chat/attachment/application/MediaObservationService.java)와 [관찰 정리](../../core/src/main/java/com/bifos/assistant/chat/attachment/application/MediaObservationCleaner.java)에 있다.
