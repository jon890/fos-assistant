## ADR-20261204 / interview-candidate-context: 면접 연습의 후보자 맥락은 정해진 칸의 계약 하나로 읽고, 공급자는 설정으로 명시한다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-130](archive/ADR-130-면접-연습의-후보자-맥락은-memory-공급자-경계로-읽는다.md)

### 결정

면접 연습이 쓰는 후보자 맥락은 칸이 정해진 계약 하나다. 현재 역할과 경력 수준, 경험의 경계(직접, 옆에서, 공부만), 현재 지원 대상이다.

계약을 채우는 공급자는 둘이고 `CAREER_MEMORY` 로 명시한다. 값이 없거나 다르면 명령이 실패하고 자동으로 고르지 않는다.

- `context`: 실행기가 작업 폴더 `context/` 의 후보자 맥락 문서(`career-status`, `application-state`)를 읽어 본문과 채울 칸 목록을 낸다. 본문을 해석해 칸을 채우는 일은 모델이 한다.
- `file`: 사용자가 템플릿을 채운 JSON(`CAREER_MEMORY_FILE`)을 실행기가 zod 로 검사해 낸다.

실행기는 개인 맥락 본문을 해석하지 않는다.

### 이유와 결과

칸을 고정하면 다른 사람도 템플릿 하나로 같은 스킬을 쓰고, 칸이 빠졌는지 검사할 수 있다. 자유 형식 Markdown 은 누락을 검사하지 못하고, YAML 은 파서 의존이 늘어 기각했다. 공급자를 자동으로 고르면 설정이 빠진 환경에서 다른 맥락으로 조용히 연습하게 되어 기각했다.

`context` 공급자는 모델이 칸을 채우므로 실행기가 값을 검사하지 못한다. 계약에 칸을 더하면 템플릿, zod 스키마, 칸 목록을 함께 고친다.

후보자 맥락 문서의 원본 자리와 기준 버전은 [ADR-20261202 / career-context-basis](ADR-20261202-career-context-basis.md) 가 갖는다. 현재 원본은 [맥락 읽기](../../scripts/interview-drill/memory.ts) 에 있다.
