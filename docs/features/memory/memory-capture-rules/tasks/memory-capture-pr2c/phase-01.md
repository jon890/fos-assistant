# phase 1: /memory 한 목록 화면

설계의 "주제 문서 한 꼴(PR2)" 의 **화면** 과 "출처 표시" 의 "출처별 한꺼번에 지우기(PR2)" 를 web 에 구현한다. 서버 API 는 PR2a, PR2b 로 머지됐다.

## 할 일

1. 서버 라우트를 더한다(rule-55).
   - `GET /api/memories/[id]/revisions` 가 `GET /api/v1/memories/{id}/revisions` 를 부른다
   - `POST /api/memories/[id]/archive`, `restore` 가 같은 이름의 Control Plane API 를 부른다
   - `POST /api/memories/forget-by-provenance` 와 `/undo` 가 같은 이름의 Control Plane API 를 부른다
2. `web/src/lib/memory-list-api.ts` 에 위 라우트를 부르는 도우미를 둔다. 합치기 되돌리기는 `memory-capture-api.ts` 의 `undoMemoryCapture` 를 쓴다.
3. `MemoryList` 가 기억 탭과 문서 탭을 없애고 `GET /api/memories` 의 `ACCEPTED` 줄을 `state` 로 나눠 "알고 있는 것" 과 "보관한 것" 두 목록으로 그린다. 페이지는 `/api/v1/memory-documents` 를 더 읽지 않는다.
4. 한 줄(`MemoryItem`)이 기억과 문서를 함께 그린다.
   - 요약, 본문(본문의 `[[key]]` 는 같은 주인의 주제 문서 링크), key, 출처 표시
   - "이력 보기" 로 버전을 펼친다. 지운 버전은 값 없이 "지움" 과 날짜만 보인다
   - 주인의 개인 맥락 주제 문서에 "보관", 보관한 줄에 "되살리기"
   - `merge` 가 있으면 "n개를 합쳤어요 [합치기 되돌리기]"
   - 고치기는 기억이면 지금 양식, 문서면 문서를 열어 문서 편집기를 쓴다
5. 목록 위에 출처별 지우기 단추를 그 표시가 있는 줄이 있을 때만 보이고, 확인 창을 거쳐 지운 뒤 "n개를 지웠어요 [되돌리기]" 줄을 보인다.
6. `memory-tabs.tsx`, `document-section.tsx`, `document-item.tsx` 와 쓰지 않게 된 문서 목록과 문서 보관 도우미를 지운다.
7. 기억 흐름 문서(`docs/features/memory/memory/flow.md` 의 "기억 화면")와 기능 README 를 고친다.

## 테스트

- `test/browser/memory.spec.ts` 와 `memory-document.spec.ts` 를 한 목록에 맞춰 고치고 이력, 보관과 되살리기, 합치기 되돌리기, 출처별 지우기와 되돌리기 시나리오를 더한다
- `test/unit/memory-secrecy.test.ts` 가 새 도우미 파일도 서버 라우트만 부르는지 본다
- `test/screenshots/tour.shots.ts` 의 문서 탭 누르기를 지운다
