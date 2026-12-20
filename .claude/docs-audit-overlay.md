# docs-audit 저장소 설정

설치된 `docs-audit` 스킬에 이 저장소의 규칙을 더한다. 문서 자리와 검사 명령은 루트 `AGENTS.md` 와 `.claude/spec-overlay.md` 가 갖는다.

## 흐름 문서의 대조

흐름 문서는 기능 PR 마다 고치지 않고 문서 감사 때 모아서 맞춘다([ADR-20261206 / flow-docs](../docs/adr/ADR-20261206-flow-docs.md)).
대상은 기능 폴더의 `docs/features/<영역>/<id>/flow.md` 와 `docs/flows/` 의 흐름 파일이다.

흐름 문서 머리의 `대조: YYYY-MM-DD (main <짧은 SHA>)` 뒤에, 그 흐름이 링크한 기능 README 나 그 기능 README 의 `covers:` 경로가 바뀌었으면 발견으로 올린다.
흐름 문서에 대조 줄이 없으면 발견으로 올린다.
기능 `flow.md` 는 같은 폴더의 README 와 그 `covers:` 경로를 본다.

```bash
# cwd: 저장소 root. <SHA> 는 대조 줄의 커밋, <경로> 는 링크한 README 와 그 covers 경로다
git log --oneline <SHA>..origin/main -- <경로>
```

고치는 기준은 [`docs/flows/INDEX.md`](../docs/flows/INDEX.md#대조-날짜) 의 "대조 날짜" 를 따르고, 코드와 어긋난 기능 README 는 따로 발견으로 올린다.
맞춘 뒤 `대조:` 줄의 날짜와 커밋을 새로 적는다.
