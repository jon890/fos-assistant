## ADR-20261204 / media-observation-body-encryption: 사진 관찰 본문은 암호화에 성공한 뒤 커밋한다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-20261010 / media-observation-storage](archive/ADR-20261010-media-observation-storage.md)

### 결정

사진 관찰의 JSON 본문은 사용자별 기능 데이터 키로 암호화한다. 행 번호를 받은 뒤 같은 트랜잭션에서 암호문과 키 식별자를 채운다. 새 쓰기에서 암호화에 실패하면 저장을 되돌린다.

### 이유와 결과

평문으로 저장하면 관찰이나 OCR 본문이 데이터베이스와 백업에 드러난다. 키가 없는 기존 본문은 호환을 위해 읽을 수 있다. 복호화나 본문 검증에 실패하면 본문 없이 검토가 필요한 관찰로 응답한다.

현재 원본은 [관찰 본문 저장과 읽기](../../core/src/main/java/com/bifos/assistant/chat/attachment/infra/MediaObservationBodies.java)에 있다.
