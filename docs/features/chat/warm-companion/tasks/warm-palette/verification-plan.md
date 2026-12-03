# 따뜻한 동반자 PR1 인수 검증 계획

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 시작한 대화 화면, 설정, 연결, 사용 사례, 관리자 화면 | `cd web && pnpm test:browser design-tokens` 의 "다섯 화면의 바탕과 주 단추가 그 밝기의 토큰 값이다" | 두 밝기에서 각 화면 body 바탕이 `--background`, 대화 보내기 단추가 `--primary` 와 같고 두 밝기의 값이 서로 다르다. 값 자체는 테스트에 박지 않으므로(ADR-051) `globals.css` diff 를 설계 "색 토큰(PR1)" 표와 대조한다 | 로컬 브라우저 테스트(가짜 Hermes, Control Plane) | worker | 없음 | PR 전 |
| REQ1 | 밝기 설정 라이트와 다크 | `pnpm test:browser design-tokens` 가 남긴 `warm-palette-*.png` 와 `orch paths root` 아래 `handoff/` 에 둔 휴대폰(360px), PC(1280px) 라이트와 다크 스크린샷을 눈으로 본다 | 라이트는 미색 바탕과 진한 살구빛 보내기 단추, 다크는 짙은 갈색 바탕과 밝은 살구빛 단추 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ2 | 없음 | `pnpm test:browser design-tokens` 의 "두 밝기 모드에서 글자와 선이 제 바탕과 기준 대비를 넘는다" | `CONTRAST_PAIRS` 의 모든 짝이 기준(본문 7, 글자 4.5, 선 3)을 넘는다 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ2 | 링크가 든 답 | `pnpm test:browser design-tokens` 의 "360px 에서 답 본문 링크는 밑줄이 있고 칠해진 바탕과 4.5 이상이다" | 두 밝기에서 링크 글자와 위로 올라가 처음 칠해진 바탕의 대비가 4.5 이상, `text-decoration-line` 이 `underline` | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ2 | 모델 단계 목록을 연 대화 화면 | `pnpm test:browser model-choice` 의 "두 밝기에서 고른 줄은 accent 바탕이고 그 안 모델 글자가 바탕과 대비 4.5 이상이다" | 고른 줄 바탕이 `--accent`, 그 안 모델 글자와 대비 4.5 이상 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ2 | 빈 입력의 대화 화면 | `pnpm test:browser design-tokens` 의 비활성 보내기 단추 검사 | 두 밝기에서 비활성 단추 바탕이 `--accent`, 글자가 `--muted-foreground`, 투명도 1 | 로컬 브라우저 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ2 | PR 의 CI 가 통과 | PR CI 산출물 목록에서 `warm-screenshots-*` 를 찾는다 | 통과한 브라우저 shard 의 `warm-*.png` 가 산출물로 올라간다. Playwright 는 실행마다 결과 폴더를 비우고 바뀐 spec 반복 단계가 같은 폴더를 다시 쓰므로, 사진은 바뀐 spec 이 든 shard 에서 반복 단계가 찍은 것만 남는다 | GitHub Actions | worker | push 와 PR 열기, `검사:전체` 라벨 | PR 뒤 |
