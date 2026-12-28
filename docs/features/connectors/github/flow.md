# GitHub 연결과 사용 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart LR
  user[사용자가 GitHub 연결과 저장소 접근을 허락한다]:::person
  oauth[Control Plane이 연결 토큰을 갱신한다]:::server
  check[GitHub 공식 서버가 연결과 도구 목록을 확인한다]:::remote
  task[비서가 요청의 대상과 동작을 고른다]:::agent
  relay[Control Plane 중계가 선언과 인자를 검사한 뒤 실행한다]:::server
  result[비서가 결과를 확인해 링크를 알린다]:::agent
  user --> oauth --> check --> task --> relay --> result
  classDef person fill:#fef3c7,stroke:#a16207
  classDef server fill:#dbeafe,stroke:#1d4ed8
  classDef remote fill:#dcfce7,stroke:#15803d
  classDef agent fill:#f3e8ff,stroke:#7e22ce
```

- 연결이 끝나면 사용자가 에이전트에 GitHub 을 붙인다. 저장소를 더 열거나 빼려면 GitHub 앱 설치 화면에서 바꾼다.
- 쓰기 전에는 대상 이슈, PR 또는 파일을 읽는다. 사용자가 부탁한 범위에서 쓰고 결과가 불명확하면 먼저 다시 조회한다.
- 중계는 자격 표식을 꺼내기 전에 라벨과 리뷰의 허용 인자를 검사한다. 프로필 파일은 연결 확인에서 저장한 로그인 이름과 owner/repo 를 맞추고 `README.md` 와 `agent-usage.svg` 만 허용한다.
- 비서의 불편을 알릴 때는 [feedback 스킬](../../../../connectors/github/skills/feedback/SKILL.md)의 검색, 댓글 또는 새 이슈 순서를 따른다.
