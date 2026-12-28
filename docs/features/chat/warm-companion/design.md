# 따뜻한 동반자 화면 기술 설계

스펙은 [`spec.md`](spec.md)(확인 2026-12-03)다. PR 마다 이 설계를 쓰고, 구현이 설계와 달라지면 그 PR 이 이 문서를 고친다.
시안 파일은 저장소 밖에 있고 저장소에 넣지 않는다(스펙 DECISION16). 아래 값과 기준만으로 구현한다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | PR1. `web/src/app/globals.css` 의 `:root` 와 `.dark` 값을 아래 "색 토큰" 표로 바꾼다. 토큰 이름은 그대로 두어 모든 화면이 한 번에 바뀐다. 밝기 설정(`next-themes`)은 건드리지 않는다 |
| REQ2 | PR1. 색 짝마다 대비를 브라우저 테스트가 계산한다. 누르는 자리 44px 는 PR2(선택지, 승인 단추)와 PR4(탭)가 각자 높이를 잰다 |
| REQ3 | PR2. `web/src/lib/ask.ts` 가 선택지의 `emoji`, `recommended` 를 읽고, 순수 함수 `askLayout` 이 질문마다 목록 행이나 알약 칩을 고른다. `ask-card.tsx` 는 고른 모양을 그리기만 한다 |
| REQ4 | PR2. 순수 함수 `quickAnswer(ask)` 가 참이면 선택지가 단추가 되어 누르면 바로 `onSubmit` 을 부른다 |
| REQ5 | PR2. 카드 상태를 열림, 답함, 닫힘, 읽기 전용 넷으로 나누고 메시지 목록이 닫힘 여부를 넘긴다. 아래 "선택 카드" |
| REQ6 | PR2. `approval-card.tsx` 의 단추 줄을 같은 폭의 두 칸으로 바꾸고 승인 단추 글을 `approveLabel(action)` 이 고른다. 구매 요약(`checkout-summary.tsx`)을 큰 상품 이름과 예상 합계, 초록 띠로 다시 그린다. 맡긴 일 그만두기 확인 창의 두 단추도 같은 폭으로 둔다 |
| REQ7 | PR3. 새 결과 블록 `<result>` 의 형식 안내를 Control Plane 이 모든 실행의 공통 지시에 넣고, 아침 브리핑 지시가 이 블록을 쓰게 한다. 공통 지시가 기록을 보여 주는 답에 `focus` 를 적게 한다. 웹은 블록을 결과 카드로 그린다. 품질 묶음 `warm-companion` 에 문항을 더한다 |
| REQ8 | PR3. `web/src/lib/result-block.ts` 가 블록을 읽고 `resultLayout` 이 `focus` 를 먼저 따라 내역 목록이나 접힌 총액을 고르고, 표기가 없거나 총액인데 합계가 없으면 항목 수로 영수증, 접힌 내역, 줄 목록을 고른다. 어긋난 블록과 닫히지 않은 블록은 코드 블록으로 보인다. 마크다운 표는 둥근 카드 안에 그린다 |
| REQ9 | PR4. 휴대폰 위 막대(`mobile-top-bar.tsx`)가 앱 이름을 보일 때만 그 앞에 얼굴 그림(`AssistantFace`)을 둔다. 기본 대화는 비서 이름을 짓기 전이면 대화 화면이 제목을 넘기지 않아 앱 이름이고, 지었으면 그 이름이다(비서 이름과 얼굴 스펙 DECISION6, DECISION24). 답 옆 이름표는 지금처럼 기본 비서 답에서 숨긴다. 얼굴 그림과 움직임, 상태 줄 동안 남는 얼굴, 넓은 화면 머리 줄 얼굴은 [에이전트 아바타 설계](../agent-avatar/design.md) 의 "화면 자리(PR2)" 가 바꿨다 |
| REQ10 | PR4. 사람 말풍선을 주색 면으로, 답의 글 문단을 흰 말풍선으로 묶는 rehype 플러그인을 더한다. 표, 코드, 그림, 카드는 말풍선 밖에 둔다. 도는 작업 과정의 접힌 줄을 청록 알약으로 그린다 |
| REQ11 | PR4. 입력창을 떠 있는 둥근 상자로, 탭 바와 옆 막대의 골라진 곳을 옅은 주색 알약으로 바꾼다. 키보드 위에 붙는 규칙은 그대로다 |

## 책임과 경계

이 기능은 화면의 모양과, 에이전트가 답에 쓰는 블록 형식 둘만 바꾼다. 새 API, 새 테이블, 새 저장은 없다.

| 무엇 | 소유 | 바뀌는 것 |
| --- | --- | --- |
| 색, 둥글기, 그림자 값 | 색과 그림자는 살구 팩 `web/src/themes/packs/apricot.ts`(2026-12-24 에 옮김), 둥글기는 `web/src/app/globals.css`(rule-56) | 값과 그림자 토큰 하나 |
| 선택 카드의 형식 | Control Plane 의 지시문 `ask-format`(안내. 붙이는 코드는 `AskFormat`)과 `web/src/lib/ask.ts`(파서). ADR-026 대로 두 곳이 같은 형식을 말한다 | 선택지 속성 둘 |
| 결과 블록의 형식 | Control Plane `InstructionCatalog.RESULT_BLOCK`(안내의 선언. 글은 DB)와 `web/src/lib/result-block.ts`(파서, 새 파일) | 새 블록 |
| 모양 판정 | 웹의 순수 함수(`askLayout`, `quickAnswer`, `resultLayout`, `approveLabel`) | 새 함수. 에이전트는 모양을 고르지 않는다(스펙 DECISION2, DECISION4) |
| 승인 줄과 그 요약 | Control Plane 승인 줄 응답(ADR-050). 바뀌지 않는다 | 화면이 이미 받는 칸으로 단추 글을 고른다 |

의존 방향은 그대로다. 웹은 에이전트 답을 믿지 않는 글로 읽고(ADR-009), 정해 둔 모양만 글자로 골라낸다. Control Plane 은 블록을 읽거나 고치지 않고 답을 그대로 저장한다.
답 본문을 조각으로 나누는 일(`splitAnswer`)은 지금 `lib/ask.ts` 에 있다. 결과 블록이 더해지면 두 블록을 함께 나눠야 하므로 PR3 이 나누는 함수를 `web/src/lib/answer-blocks.ts` 로 옮긴다. 옮기는 커밋과 결과 블록을 더하는 커밋을 나눈다. 블록마다의 파서는 각자 파일(`ask.ts`, `result-block.ts`)에 남고, 두 파서가 함께 쓰는 글자 읽기는 `block-text.ts` 에 둔다.

## 인터페이스와 데이터

### 색 토큰(PR1)

스펙 "팔레트" 표의 이름을 지금 토큰에 대응시킨다. 팔레트에 없는 값(스펙 DECISION25)은 시안의 값에서 이끌어 내고 아래 대비를 지키게 골랐다. 대비는 2026-12-03 에 WCAG 2 식으로 계산한 값이다.

| 토큰 | 라이트 | 다크 | 팔레트 이름이나 이끌어 낸 까닭 |
| --- | --- | --- | --- |
| `background` | `#FFF8F0` | `#1F1A17` | 바탕 |
| `card`, `popover` | `#FFFFFF` | `#2A2420` | 면 |
| `foreground` 와 `*-foreground` 의 본문 글자(`card`, `popover`, `accent`, `secondary`) | `#3A2E28` | `#F6EBE1` | 글자. 바탕 위 12.5:1, 14.7:1 |
| `primary-soft-foreground` | `#3A2E28` | `#F6EBE1` | 옅은 주색 위 글자는 본문 글자색이다(스펙 DECISION26). 10.9:1, 10.5:1 |
| `foreground-soft` | `#5B4C43` | `#DCCDC0` | 시안의 설명 글 색. 바탕 위 7.8:1, 11.1:1, 옅은 주색 위 6.9:1, 8.0:1. 고른 선택지 안의 설명 글은 이 색을 쓴다 |
| `muted-foreground` | `#7D6E65` | `#B5A598` | 보조 글자. 바탕 위 4.7:1, 7.2:1 |
| `muted` | `#FDF5EC` | `#26201C` | 낮은 표면. 보조 글자가 4.5:1 을 넘는 가장 진한 값이라 라이트는 바탕과 거의 같다(보조 글자 4.53:1, 6.7:1, 바탕과 1.03:1). 그래서 이 색만으로 상태를 보이던 곳은 PR1 이 `accent` 로 옮긴다. 아래 "낮은 표면으로 상태를 보이던 곳" |
| `accent`, `secondary` | `#F5E7D9` | `#352D28` | 마우스를 올린 자리와 강조된 줄. 본문 글자 10.8:1, 11.5:1 |
| `border` | `#EBDCCD` | `#3D342E` | 테두리 |
| `input` | `#A08C7E` | `#85766B` | 입력칸과 입력창의 테두리. 바탕 위 3.05:1, 3.9:1 로 누를 자리의 경계 기준 3:1 을 지킨다 |
| `primary`, `ring` | `#B4501F` | `#F2976A` | 주색 |
| `primary-foreground` | `#FFFFFF` | `#1F1A17` | 주색 면 위 글자. 5.1:1, 7.7:1(스펙 DECISION17) |
| `primary-strong` | `#9A4318` | `#F6B08D` | 누를 때와 마우스를 올릴 때. 그 위 글자 6.6:1, 9.5:1 |
| `primary-soft` | `#FFE6D6` | `#4A2E20` | 옅은 주색 |
| `signal` | `#437672` | `#82BDB8` | 보조색. 진행 중을 알리는 점과 회전 표시다. 라임 점을 대신한다 |
| `pill` | `#E6F2F0` | `#1E3533` | 옅은 청록. 작업 과정 알약의 바탕 |
| `pill-foreground` | `#2F5D59` | `#A6D6D1` | 알약 위 진한 청록 글자. 6.5:1, 8.2:1 |
| `success`, `success-soft` | `#357A54`, `#EAF6EE` | `#7CC79A`, `#1D3326` | 성공과 초록 띠. 띠 위 성공색 글자 4.7:1, 6.8:1 |
| `warning`, `warning-soft` | `#946118`, `#FFF4E0` | `#E3B35C`, `#3A2C14` | 주의. 4.8:1, 7.0:1 |
| `destructive`, `destructive-soft` | `#C2412F`, `#FEEFEB` | `#F08A78`, `#3D211C` | 위험. 4.6:1, 6.0:1 |
| `destructive-foreground` | `#FFFFFF` | `#1F1A17` | 지우기 단추 글자. 5.1:1, 7.1:1 |
| `info`, `info-soft` | `#5B4C43`, `#FDF5EC` | `#DCCDC0`, `#26201C` | 팔레트에 파랑이 없고 청록은 진행 중에만 쓰므로(스펙 DECISION10) 안내는 중립 갈색이다. 7.6:1, 10.4:1. 지금 링크도 이 색을 쓰므로 링크는 PR1 에서 밑줄로 구분한다. 아래 "링크" |

`code-*` 여섯과 `agent-*` 열여섯은 그대로 둔다. 에이전트 이름표 색은 에이전트를 구분하는 값이라 화면 팔레트와 따로 간다.
의미 색 글자는 바탕, 면, 자기 `-soft` 바탕 위에서만 4.5:1 을 넘는다. 옅은 주색과 `muted` 위에는 쓰지 않는다.
보조 글자(`muted-foreground`)는 바탕, 면, `muted` 위에만 둔다. 옅은 바탕(`primary-soft` 4.09:1, `pill` 4.27:1, `accent` 4.04:1) 위의 설명과 시각은 `foreground-soft` 로 쓴다. `accent` 는 마우스를 올린 동안만 보이는 바탕이라 그 사이 보조 글자는 바꾸지 않는다. 스펙 REQ2 가 꼽은 옅은 바탕(옅은 주색, 띠, 알약)에 들지 않는다.
입력칸 테두리(`input`)는 바탕과 면 위에만 둔다. `muted` 위에서는 2.97:1 이다.

**링크.** 답 본문의 링크(`markdown-components.tsx` 의 `a`)는 지금 `text-info` 에 마우스를 올릴 때만 밑줄이다. 새 `info` 는 본문 글자와 1.6:1 이라 색으로 구분되지 않으므로, PR1 이 링크를 본문 글자색에 늘 밑줄(`underline underline-offset-2`)로 바꾼다. 새 팔레트 ADR 에도 적는다. 지금 링크의 색은 [화면 테마 기능의 "정한 규칙"](../../platform/ui-redesign/README.md#정한-규칙) 이 갖는다(사용자 2026-12-27).

**낮은 표면으로 상태를 보이던 곳.** 새 `muted` 는 라이트 바탕과 거의 같아, 바탕 위에서 `bg-muted` 로 상태를 보이던 곳이 보이지 않는다. PR1 은 `hover:bg-muted`, `data-[...]:bg-muted`(원래 메시지로 갔을 때의 강조), 뼈대 표시, `components/ui/tabs.tsx` 의 탭 목록, `components/ui/button.tsx` 의 `ghost` 와 `outline` 마우스 올림과 비활성 단추의 바탕(`disabled:...:bg-muted`)을 `accent` 로 옮긴다. 비활성 단추 글자(`muted-foreground`)는 `accent` 위 4.04:1 이지만 비활성 요소라 대비 기준에서 빠진다. 카드 안의 낮은 상자(승인 인자 같은 것)는 흰 면 위 옅은 미색 상자로 그대로 둔다(1.08:1, 지금 1.13:1). 시안도 카드 안 구역을 바탕색 상자로 옅게 나눴고, 그 상자는 글을 묶을 뿐 상태를 알리지 않는다. 띠와 알약처럼 바탕이 보여야 하는 것은 `muted` 를 쓰지 않는다(아래 차이 알약).

| 토큰 | 값 | 쓰는 곳 |
| --- | --- | --- |
| `radius-sm` | 0.25rem | 코드 조각, 말풍선의 꼬리 쪽 모서리 |
| `radius-md` | 0.5rem | 단추, 입력칸, 목록 행 선택지, 알림 상자 |
| `radius-lg` | 0.875rem | 카드, 결과 카드, 작업 과정 상자, 대화상자 |
| `radius-xl` | 1rem | 말풍선 |
| `radius-2xl` | 1.125rem | 대화 입력창, 선택 카드의 칩 |
| `radius-full` | 9999px | 알약, 그 밖의 칩, 탭의 골라진 바탕, 원형 단추, 얼굴 |

| 그림자 토큰 | 라이트 | 다크 | 쓰는 곳 |
| --- | --- | --- | --- |
| `shadow-card`(`--card-shadow`) | `0 1px 2px rgba(80, 50, 30, 0.08), 0 6px 18px rgba(80, 50, 30, 0.06)` | 지금 값 그대로 | 카드 |
| `shadow-float`(`--float-shadow`, 새 토큰) | `0 6px 18px -10px rgba(120, 60, 20, 0.35)` | `0 6px 18px -10px rgba(0, 0, 0, 0.6)` | 입력창 |

입력칸이 너무 둥글다는 사용자 의견에 따라 2026-12-09에 B안을 골랐다. 입력칸과 단추부터 카드와 말풍선까지 같은 단계로 모서리를 줄였다.
움직임 토큰과 줄인 움직임 규칙은 그대로다.

### 선택 카드(PR2)

`AskFormat` 의 선택지 줄에 속성 둘을 더한다. 지금 파서는 모르는 속성을 버리므로 형식을 바꿔도 옛 화면이 깨지지 않는다.

```text
<option emoji="🍜" recommended="true" description="고르면 어떻게 되는지">선택지</option>
```

| 속성 | 읽는 법 |
| --- | --- |
| `emoji` | 글자 묶음(grapheme) 하나이고 그림 문자(`Extended_Pictographic` 이나 국기 문자)를 담을 때만 쓴다. 16자를 넘거나 어긋나면 그 이모지만 버리고 카드는 그린다. 꾸밈 칸 하나로 카드 전체를 코드 블록으로 바꾸지 않는다 |
| `recommended` | `"true"` 일 때만 추천이다 |

`AskOption` 에 `emoji: string | null`, `recommended: boolean` 을 더한다. 화면 판정은 `lib/ask.ts` 의 순수 함수가 갖는다.

| 함수 | 판정 |
| --- | --- |
| `askLayout(question)` | 선택지가 없으면 `free`(입력칸만). 설명이 하나라도 있으면 `rows`, 그 밖은 `chips`. 스펙 "선택 카드의 고르는 기준" 의 위 줄부터다 |
| `quickAnswer(ask)` | 질문이 하나이고, 여러 개 고르기가 아니고, 선택지가 있으면 참 |
| `orderedOptions(question)` | 추천 선택지를 원래 순서대로 맨 앞에, 나머지를 원래 순서대로 뒤에 둔다 |
| `initialChoices(ask)` | 하나 고르기 질문은 첫 추천 하나, 여러 개 고르기 질문은 추천 모두를 골라 둔다 |

보내는 글(`formatAnswers`)과 지난 답 되찾기(`recoverAnswers`)는 바꾸지 않는다. 이모지를 넣지 않으므로 다음 답을 읽는 에이전트 쪽이 바뀌지 않는다.

`ask-card.tsx` 의 그리는 규칙은 이렇다.

- 빠른 답 카드의 선택지는 `<button type="button">` 이다. 누르면 그 선택지로 `formatAnswers` 를 만들어 바로 보낸다. 보내기 단추가 없다. "직접 입력" 을 고르면 입력칸 옆에 보내기 단추(높이 44px)가 생긴다.
- 그 밖의 카드는 지금처럼 `radio` 와 `checkbox` 를 쓰고 보내기 단추를 둔다. 여러 개 고르기 질문 하나뿐인 카드의 보내기 단추 글은 "다 골랐어요 (N개)" 다.
- 고른 선택지는 `border-primary` 테두리, `bg-primary-soft` 바탕, 본문 글자색과 체크 표시(`lucide-react` 의 `Check`)를 함께 쓴다. 설명 글은 `foreground-soft` 다.
- 추천 선택지에는 "추천" 알약(`rounded-full border border-input bg-card text-foreground font-semibold`)을 붙인다. 주색 면은 쓰지 않는다(rule-56). 고른 선택지의 옅은 주색 위에서도 보이게 면 바탕과 테두리를 둔다.
- 선택지와 "직접 입력" 의 보이는 높이는 손가락으로 누르는 화면에서 44px 이상, 마우스 화면(`pointer: fine`)에서 36px 이상이다. 마우스 화면에서도 누르는 자리는 `touch-area` 로 44px 를 지킨다. "직접 입력" 은 선택지와 같은 모양에 점선 테두리로 선택지 뒤에 이어 놓는다.
- 칩의 이름이 길면 칩 안에서 줄을 바꾼다. 칩의 모서리는 여러 줄에서도 글자를 자르지 않게 `rounded-2xl` 이다.

카드 상태는 `AnswerBody` 가 정해 넘긴다.
열림과 닫힘의 조건과 닫힘 문구는 [지난 선택 카드 설계](../open-ask-cards/design.md) 가 바꿨다. 지금 조건은 그 설계의 상태 표가 갖고, 아래 표는 이 PR 때의 기록이다.

| 상태 | 조건 | 모양 |
| --- | --- | --- |
| 열림 | 지금처럼 `active`(마지막 답의 마지막 카드이고 답할 수 있다) | 누를 수 있다 |
| 답함 | `recoverAnswers` 가 다음 사용자 글에서 답을 되찾았다. 다음 사용자 글은 알림 줄(`SYSTEM`)을 건너뛰고 찾는다 | 질문 이름, 성공색 체크 표시와 "선택했어요", 보낸 답 한 줄. 누르면 원래 질문과 선택지를 글로 펼치고 고른 것에 체크를 둔다 |
| 닫힘 | 답하지 않았고, 이 답 뒤에 다른 비서 답이 있거나 같은 답 안에 뒤 카드가 있다 | 카드 전체를 흐리고, 흐린 영역 밖 카드 아래에 "새 질문이 와서 지난 카드는 닫혔어요"(`muted-foreground`) |
| 읽기 전용 | 그 밖(보관함 대화, 보내는 중) | 열림 모양에서 누를 수만 없다 |

뒤에 다른 비서 답이 있는지는 `message-list.tsx` 가 알고 있다. 새 속성 `superseded` 를 `MessageBubble` 을 거쳐 `AnswerBody` 에 넘긴다. `nextUserMessage` 도 지금은 바로 다음 줄만 보므로, 카드와 사용자 답 사이에 알림 줄(맡긴 결과 도착 같은 것)이 끼면 답을 되찾지 못해 답한 카드가 닫힘으로 보인다. PR2 는 알림 줄을 건너뛰고 다음 사용자 글을 넘긴다.
흐린 글은 비활성 요소라 대비 기준에서 빠진다. 당시 화면 규칙("비활성 단추는 투명하게 바래게 하지 않는다")과 다르지만, 고른 것과 고르지 않은 것을 한눈에 구분하라는 스펙의 모양(DECISION21)을 따른다. 아래 "결정" 의 DECISION7 이다.

### 승인 단추 묶음(PR2)

- 승인 카드의 단추 줄은 `grid grid-cols-2 gap-2` 이다. 왼쪽 "그만두기"(`variant="outline"`), 오른쪽 승인 단추(`primary`)이고 둘 다 높이 44px, 폭은 칸을 채운다. 승인할 수 없는 줄(`approvalBlocked`)은 "그만두기" 하나가 두 칸을 채운다.
- "이 대화에서 계속 허용 (24시간)" 과 "승인하고 묻지 않기" 는 그 아래 줄에 지금의 작은 글 단추(`variant="ghost"`)로 남기고 높이만 44px 로 둔다.
- 승인 단추 글은 `web/src/lib/approve-label.ts` 의 `approveLabel(action)` 이 지금 받는 칸으로 고른다(`connector-action.ts` 가 파일 길이 상한에 닿아 따로 둔다). 새 응답 칸은 없다.

| 줄 | 글 |
| --- | --- |
| 구매 요약(`checkout`)이 있다 | 주문서까지 채우기 |
| 금융 요약이 주문 만들기이고 `side` 가 `BUY` | 매수 주문 넣기 |
| 금융 요약이 주문 만들기이고 `side` 가 `SELL` | 매도 주문 넣기 |
| 금융 요약이 주문 취소 | 주문 취소하기 |
| 플러그인이 만든 카드 요약(`display`)만 있다 | 승인 |
| 그 밖 | 승인 |

주문 상한 변경 줄은 승인 줄 응답에 따로 오는 요약 칸이 없어(옛 상한 테이블은 지웠다) "그 밖" 의 "승인" 이다. 새 응답 칸을 만들지 않는다는 위 원칙을 따른다(PR2 에서 확인).
플러그인 도구마다 단추 글을 선언하는 칸(`assistant.json`)은 이번에 만들지 않는다. 플러그인 계약을 바꾸는 일이라 스펙의 "글을 정하지 않은 동작은 승인" 으로 둔다.

- 구매 요약(`checkout-summary.tsx`)은 상품 이름과 예상 합계를 큰 글자(상품 `text-base font-semibold`, 합계 `text-2xl font-bold tabular-nums`)로 맨 위에 두고, 판매처, 옵션, 수량, 상품 금액, 배송비를 그 아래 `dl` 에 작게 둔다. 지금의 결제 안내 문단은 초록 띠(`bg-success-soft`, `text-success`, 아이콘과 굵은 "결제는 직접 해 주세요" 뒤에 지금 안내 문장) 안으로 옮긴다. 띠는 이 부품에만 있으므로 금융 승인에는 붙지 않는다.
- 원고 저장 승인 카드(`content-draft-save-card.tsx`)는 지금 승인이 왼쪽, "거절" 이 오른쪽이다. 같은 두 칸 줄로 바꿔 "그만두기" 를 왼쪽, "승인" 을 오른쪽에 둔다. 원고를 읽지 못해 거절만 남는 경우는 한 단추가 두 칸을 채운다. 2026-12-20 개정: 원고 저장은 승인 없이 시작해 이 카드에 단추가 없다.
- 묶음 승인(`approval-group.tsx`)의 머리 단추는 높이만 44px 로 맞추고 배치는 그대로 둔다. 묶음 머리의 "모두 승인" 은 같은 도구의 여러 줄을 한꺼번에 다루는 단추라, 스펙의 두 단추 기준(줄 하나를 승인하거나 그만두는 결정)에 들지 않는다. 묶음 안의 줄 하나하나는 승인 카드라 위 두 칸 줄을 그대로 받는다.
- 맡긴 일 그만두기 확인 창(`task-card-menu.tsx`)의 바닥 줄에만 `grid grid-cols-2` 를 준다. 공용 부품(`components/ui/alert-dialog`)은 고치지 않는다. 대화 밖 확인 창은 모양을 바꾸지 않는다(스펙 DECISION22).

### 결과 블록(PR3)

에이전트는 결론 문장 뒤에 아래 블록을 쓴다. 형식은 선택 카드와 같은 꼴(태그 하나를 한 줄에, 속성은 큰따옴표, 이스케이프는 `&quot;` 같은 네 가지)이라 파서의 글자 읽기를 함께 쓴다.

```text
<result title="11월 올리브영 결제" focus="total" total="47,800원" delta="+12,300원" since="지난달">
<item emoji="🧴" note="11월 3일" value="23,400원">올리브영 강남점</item>
<item note="11월 12일" value="15,200원">올리브영 온라인몰</item>
<item note="11월 25일" value="9,200원">올리브영 역삼점</item>
</result>
```

| 칸 | 필수 | 상한 | 뜻 |
| --- | --- | --- | --- |
| `title` | 예 | 60자 | 카드 제목 |
| `focus` | 아니요 | `list`, `total` | 가져온 기록에서 질문의 요점. 모델이 내역이면 `list`, 총액이면 `total` 을 쓴다. 둘 다 물으면 `list` 다 |
| `total` | 아니요 | 40자 | 합계. 글자 그대로 보인다. 화면이 더하지 않는다 |
| `delta` | 아니요 | 40자 | 지난번과의 차이. `+` 로 시작하면 위 화살표, `-` 나 `−` 로 시작하면 아래 화살표, 그 밖은 화살표 없이 글자만 |
| `since` | 아니요 | 20자 | 무엇과 비교했는지. `delta` 가 있을 때만 알약에 붙는다 |
| `item` 글 | 예 | 120자 | 항목 이름. 1개부터 50개까지 |
| `item` 의 `note` | 아니요 | 160자 | 날짜나 설명. 브리핑은 한 문장 |
| `item` 의 `value` | 아니요 | 40자 | 값. 글자 그대로 |
| `item` 의 `emoji` | 아니요 | 선택 카드와 같다 | 어긋나면 그 이모지만 버린다 |
| `item` 의 `href` | 아니요 | 2000자 | 항목 이름의 주소. `http` 나 `https` 만 받는다. 넘거나 그 둘이 아니면 링크를 빼고 이름만 보인다. 주소를 자르지 않는다. 이름 전체가 마크다운 링크 하나이면 파서가 보이는 글과 주소로 나눈다 |
| `item` 의 `resume` | 아니요 | `r` 뒤 숫자 3자리 | 아침 브리핑의 멈춘 일 줄에 서버가 적는 항목 번호. 모양이 다르면 버린다. 기본 대화를 쓸 수 있는 저장된 답이면 줄 목록 카드가 그 줄에 [이어 하기] 단추를 그린다([어제 멈춘 일 짚기](../../proactive/resume-yesterday/README.md)) |

`lib/result-block.ts` 의 판정은 이렇다.

- `parseResult(raw)` 는 여는 줄, 닫는 줄, 그 사이 `item` 줄만 받는다. 다른 줄이 있거나, 필수 칸(`title`, 항목 이름)이 비었거나, 숫자 칸(`total`, `value`, `delta`)이 상한을 넘거나, 항목이 50개를 넘으면 `null` 이고 조각은 원문 코드 블록이 된다(스펙 DECISION13).
- 글 칸(`title`, 항목 이름, `note`, `since`)이 상한을 넘으면 상한에서 자르고 끝에 `…` 를 붙인다. 이 상한은 보이는 글에만 적용한다. 주소는 `href` 이거나 이름 전체가 마크다운 링크 하나일 때 그 주소이고, 글 상한으로 자르지 않는다. 2000자를 넘거나 `http` 와 `https` 가 아니면 링크를 빼고 이름만 보인다. 이모지가 어긋나면 그 이모지만 버린다. 매일 아침 보이는 브리핑이 설명 한 줄 때문에 통째로 코드 블록이 되지 않게 한다.
- `resultLayout(block)` 은 `focus="list"` 를 `list` 로, 합계가 있는 `focus="total"` 을 `folded` 로 그린다. `focus` 가 없거나 모르는 값이거나, `total` 을 골랐는데 합계가 빠지면 값이 있는 항목 수를 센다. 이때 값이 있는 항목이 없으면 `lines`, 5개 이하면 `receipt`, 6개 이상이면 `folded` 다.
- 두 파서가 함께 쓰는 글자 읽기(`readAttributes`, `unescape`, `asCodeBlock`, 이모지 판정 `emojiOf`)는 PR3 이 `web/src/lib/block-text.ts` 로 옮기고 `ask.ts`, `result-block.ts`, `answer-blocks.ts` 가 가져다 쓴다. `answer-blocks.ts` 가 두 파서를 가져오므로, 글자 읽기까지 그 파일에 두면 `ask.ts` 와 서로 가져오는 순환이 생긴다.
- `answer-blocks.ts` 의 `splitAnswer` 는 `<ask>` 와 `<result ...>` 를 같은 방법으로 찾는다. 코드 블록 안과 네 칸 들여쓴 줄은 예시로 보고, 흐르는 중에 닫히지 않은 블록과 여는 줄의 앞부분은 그리지 않는다. 흐름이 끝났는데 닫히지 않은 블록은 원문 코드 블록이다. 블록은 쓴 순서대로 그 자리에 조각으로 남는다.

결과 카드(`web/src/components/chat/result-card.tsx`, 새 파일)의 모양은 이렇다.

| 모양 | 그리는 것 |
| --- | --- |
| `list` | 제목과 전체 건수, 받은 순서대로 앞 5건. "나머지 M건 더 보기"로 나머지를 한 번에 열고 "접기"로 5건만 남긴다. 합계가 있으면 "전체 N건 합계"와 금액을 아래에 한 번 적는다. 차이가 있으면 합계 줄 아래에 차이 알약을 둔다 |
| `receipt` | 제목(작게), 합계가 있으면 큰 글자(`text-3xl font-bold tabular-nums`)와 그 옆 차이 알약, 점선 아래 항목 줄(이모지 동그라미, 이름, 설명, 오른쪽 값), 합계가 있으면 맨 아래 "합계" 줄 |
| `folded` | 제목, 큰 합계와 차이 알약, "내역 N건" 단추(`aria-expanded`). 누르면 `collapsible` 유틸리티로 항목 줄을 펼친다 |
| `lines` | 제목, 줄마다 이모지 동그라미(36px, `bg-primary-soft`), 굵은 이름, 그 아래 설명 한 줄. 이름에 주소가 있으면 그 주소로 가는 링크다 |

차이 알약은 `bg-accent` 바탕에 `foreground-soft` 글자(6.8:1, 8.7:1)와 화살표 아이콘이다. 바탕은 카드 면 위 1.21:1, 1.14:1 로 알약의 모양이 보인다. `muted` 는 카드 면과 거의 같아 쓰지 않는다. 늘고 줄음을 색으로 판단하지 않는다.
카드는 `rounded-lg border bg-card shadow-card` 이고 말풍선 밖 대화 폭에 둔다. 마크다운 표의 감싸개(`markdown-components.tsx`)는 `rounded-md border` 에서 `rounded-lg border bg-card` 로 바꾼다. 표는 감싸개 폭 안에서 칸 글을 줄바꿈하고, 칸 최소 폭의 합이 감싸개보다 넓을 때만 가로로 넘긴다(answer-quality 스펙 DECISION45).

Control Plane 의 안내는 이렇게 둔다.

- 「정리된 결과」 절(`InstructionCatalog.RESULT_BLOCK`)을 두고 `ContextAssembler.withResponseInstructions` 가 "답변 형식" 절 바로 뒤에 넣는다. 모든 실행(대화, 전문 에이전트, 살펴보기, 브리핑)에 같은 글이 들어가므로 프롬프트 캐시와 `instructions_hash` 가 실행마다 같다.
- 「답변 형식」 절의 "셋 이상을 두 기준 이상으로 비교하면 표로 쓴다" 줄에 "가져온 기록을 세고 더하는 답은 표 대신 결과 블록을 쓴다" 는 예외를 같은 PR 에서 더한다. 그러지 않으면 결제 3건을 날짜와 금액으로 보이는 답이 두 지시에 함께 걸린다.
- 안내 글은 형식, 상한, 쓰는 자리(도구로 가져오거나 사용자가 대화에 준 기록을 세고 더하는 답과 아침 브리핑), 쓰지 않는 자리(계획 답의 비용 표, 비교 표, 바뀐 내용 표는 지금처럼 표), 결론 문장을 블록 앞에 쓴다는 것, 합계와 차이는 계산한 값을 쓴다는 것을 담는다. 기준은 이 기능의 스펙이고, 답 모양의 나머지 규칙은 지금처럼 「답변 형식」 절이 갖는다.
- 기록을 보여 주는 답의 `focus` 는 모델이 블록마다 적고 서버가 답 원문으로 전달한다. 아침 브리핑과 상품 후보에는 `focus` 를 두지 않는다.
- `briefing` 지시문 의 답 줄을 "짧은 인사 한 줄 뒤에 고른 것을 결과 블록 하나에 중요한 순서로 담는다. 항목은 값 없이 이모지, 이름, 왜 지금 봐야 하는지 한 문장이다" 로 바꾼다. 모델이 비우거나 `[SILENT]` 로 답해 Control Plane 이 브리핑 줄로 만드는 답은 지금처럼 글 목록이다.
- 옮긴 줄(`system-message.tsx`)의 펼친 본문은 지금 `Markdown` 을 바로 쓴다. PR3 은 이 본문도 `AnswerBody` 를 답할 수 없는 상태로 써서 결과 카드와 선택 카드가 원문 태그로 보이지 않게 한다. PR3 은 `AnswerBody` 에 `density` 속성만 더하고 옮긴 줄은 지금처럼 `compact` 로 그린다. 말풍선을 고르는 `bubbles` 속성은 PR4 가 더하고 옮긴 줄에서는 켜지 않는다. 관리자 품질 화면의 대화(`quality-eval-conversation.tsx`)는 모델이 쓴 원문을 보는 곳이라 그대로 둔다.

### 대화 화면(PR4)

| 부분 | 바꾸는 곳 | 모양 |
| --- | --- | --- |
| 위 막대 | `shell/mobile-top-bar.tsx`, `shell/app-shell.tsx`, `chat/conversation-session.tsx`, 새 `shell/assistant-face.tsx` | 기본 대화는 `conversation-session` 이 `chosenAssistantName`(`lib/agent.ts`, 아바타 스펙의 `assistantNameOf` 와 같은 기본 이름 판단)으로 제목을 정한다. 이름이 처음 이름 "비서" 면 넘기지 않아 앱 이름이고, 사용자가 지은 이름이면 그 이름이다. `app-shell` 은 대화 곳(`onChat`)이고 보관함 대화가 아니며, 기본 대화이거나 화면이 정한 제목이 없을 때만 `face` 를 넘긴다. 할 일, 사용 사례, 연결, 설정 화면의 위 막대도 앱 이름을 보이지만 얼굴은 두지 않는다(스펙 DECISION8). 얼굴(28px 원, `bg-primary-soft`, 눈과 웃는 입을 `currentColor` 선으로 그린 인라인 SVG, `aria-hidden`)과 앱 이름을 한 묶음으로 두어, 상태 줄이 있을 때 지금 규칙(`group-has-[[data-status-line]]`)으로 함께 숨는다. 넓은 화면 머리 줄과 보관함에는 두지 않는다 |
| 사람 말풍선 | `chat/user-bubble.tsx`(저장된 행과 대기 말풍선이 함께 쓰는 상자), `chat/outgoing-message.tsx`(첨부를 올리는 동안), `chat/message-bubble.tsx`(스킬 칩), `chat/version-switcher.tsx`, `chat/document-chip.tsx` | `bg-primary text-primary-foreground rounded-xl rounded-br-sm`. 문서 칩은 칩 바탕 위 글자색(`text-foreground`)을 스스로 정한다. 폭 70% 는 그대로. 말풍선 안의 요소는 주색 면 위 글자색을 쓴다. 스킬 칩은 `bg-card text-foreground`, 버전을 넘기는 단추와 그 글자는 `text-primary-foreground`, 그 단추의 마우스 올림은 `bg-primary-strong` 이다(`version-switcher` 의 `onPrimary`. 초점 테두리도 `primary-foreground` 다). 초점 테두리는 말풍선과 같은 색이라 `outline-offset-2` 로 말풍선 밖 바탕 위에 그린다(바탕 위 4.9:1, 7.7:1). 보낸 시각은 지금처럼 말풍선 밖이다 |
| 답 말풍선 | `chat/markdown-plugins.ts` 에 `rehypeAnswerBubbles`, `chat/markdown.tsx` 에 `bubbles` 속성, `chat/answer-body.tsx` 가 켠다 | 아래 "말풍선으로 묶기" |
| 작업 과정 한 줄 | `chat/activity/activity-block.tsx`, `chat/activity/activity-line.tsx`(도는 줄, 400줄 상한 때문에 나눴다), `globals.css` | 도는 동안에는 바깥 상자의 테두리와 바탕을 없애고 머리 줄을 `rounded-full bg-pill text-pill-foreground` 알약으로 그린다. 앞에 `signal` 색 회전 표시, 지금 하는 일 문장, 대상 글, 걸린 시간이고 알약 안 글자는 모두 `pill-foreground` 다(지금 `text-muted-foreground` 인 대상 글과 시간도 바꾼다). 글자가 반짝이는 효과는 알약 안에서 `pill-foreground` 와 `foreground` 사이를 오가는 `.activity-shimmer-pill` 을 쓴다. 두 색 모두 알약 위 4.5:1 을 넘어 어느 순간에도 기준 아래로 내려가지 않는다. 누르면 알약 아래에 지금의 펼친 목록을 `rounded-lg border bg-card` 상자로 보인다. 끝나면 접힌 상자 줄로 돌아간다. 사용자 요청(2026-12-10) 개정: 같은 일이 이어지면 알약에 그 줄의 차례를 붙이고, 펼친 목록은 바로 이은 같은 일을 한 줄로 센다. 답의 첫 글이 오면 한 번 접는다. 끝난 머리줄은 걸린 시간과 많이 한 일을 적고, 실행 트리는 펼칠 때 읽는다. |
| 입력창 | `chat/composer.tsx` | `rounded-2xl border-input bg-card shadow-float`. 테두리는 3:1 을 지키려고 `input` 을 그대로 쓴다. 보내기 단추는 지금처럼 원형 주색 |
| 메뉴 | `shell/places.tsx` | 골라진 곳의 링크 전체가 `rounded-full bg-primary-soft` 알약, 글자는 본문 글자색과 `font-semibold`. 고르지 않은 곳은 `muted-foreground`. 곳 하나의 높이는 44px 이상이다. 바탕은 유리 클래스(`.glass`)다(2026-12-26 화면 개편, [화면 테마 설계](../../platform/ui-redesign/design.md)) |

**말풍선으로 묶기.** `rehypeAnswerBubbles` 는 마크다운 트리의 맨 위 자식을 차례로 보며, 이어진 글 요소를 `<div data-answer-bubble>` 하나로 감싼다.

| 말풍선 안 | 말풍선 밖 |
| --- | --- |
| 문단, 제목, 목록, 인용, 가로줄, 출처 절(`section.answer-sources`) | 표, 코드 블록(mermaid 포함), 그림 하나뿐인 문단 |

맨 위 자식만 본다. 목록이나 인용 안에 든 코드와 표는 그 글과 함께 말풍선 안에 남는다. 글을 끊으면 목록 번호와 인용 줄이 나뉘기 때문이다.
말풍선은 `w-fit max-w-full rounded-xl rounded-tl-sm border border-border bg-card px-4 py-2.5` 이다. 글이 짧으면 왼쪽에 붙은 좁은 말풍선이고, 길면 대화 폭까지 넓어진다. 선택 카드와 결과 카드는 마크다운 조각 밖이라 말풍선 아래 대화 폭에 그대로 놓인다.
플러그인은 흐림 효과(`rehypeRevealFade`)와 줄바꿈 처리 뒤 맨 끝에 돈다. 위치로 구간을 찾는 흐림이 먼저 끝나야 하기 때문이다. 다른 곳의 `Markdown`(작업 과정, 스킬 미리보기, 관리자 화면)은 `bubbles` 를 켜지 않아 바뀌지 않는다.
흐르는 중에 표의 구분 줄이 도착하면 그 줄부터 말풍선 밖으로 옮겨진다. 한 번의 자리 이동이고 입력창은 다시 만들어지지 않는다(rule-61).

## 실패와 일관성

- **저장과 계약.** 새 테이블, 저장 칸, API 칸이 없다. 승인, 보내기, 그만두기의 서버 동작은 그대로라 경쟁과 재시도 처리는 바뀌지 않는다.
- **형식의 앞뒤 호환.** 선택지 새 속성은 옛 화면이 버린다. 결과 블록은 옛 화면에서 원문 글자로 보인다(마크다운이 HTML 을 그리지 않는다, ADR-009). 그래서 PR3 은 안내(Control Plane)와 파서(웹)를 한 PR 에 담고 같은 배포로 내보낸다. 배포 사이에 열려 있던 탭은 새로 고치기 전까지 원문을 보인다.
- **되돌리기.** PR3 을 되돌리면 이미 저장된 답의 `<result>` 가 원문으로 보인다. 그래서 되돌릴 때는 안내만 빼고 파서는 남긴다. 이 비용과 선택 이유는 아래 결정 기록(ADR)이 갖는다.
- **모델이 형식을 어길 때.** 어긋난 블록은 코드 블록으로 보여 내용은 잃지 않는다. 이모지 하나가 어긋나면 그 이모지만 빠진다. 블록이 결론 문장 없이 답 맨 앞에 오면 그대로 그린다. 답 본문의 첫 줄을 읽는 알림이 없어 미리보기에 태그가 나오는 길은 없다(아침 브리핑 알림은 정해진 문장이다).
- **바깥 글이 끼워 넣은 블록.** 도구가 읽어 온 메일이나 웹 글에 `<result>` 나 `<ask>` 가 들어 있고 에이전트가 그것을 옮기면 화면이 카드로 그린다. 결과 카드의 합계는 에이전트가 쓴 다른 글과 같은 신뢰 수준이고, 빠른 답은 평범한 사용자 메시지를 보낼 뿐 돈이나 바깥 쓰기는 승인 카드를 따로 거친다(스펙 DECISION3). ADR-026 이 받아들인 위험을 이 두 경우로 넓힌다는 것을 PR3 의 새 ADR 에 적는다. 바깥 글 속 지시를 따르지 않는다는 지금 지시(`<external-data>`)는 그대로다.
- **답장 인용과 복사.** 답장으로 집은 답의 인용 미리보기(`ReplyViews.excerpt`)는 지금 `<ask>` 도 원문 그대로 자른다. PR3 은 이 함수가 `<ask>` 블록을 빼고 `<result>` 블록을 제목 한 줄로 바꾸게 한다. 입력창의 인용 상자를 만드는 웹의 `web/src/lib/reply.ts` 의 `excerptOf` 도 같은 규칙을 따른다. 블록을 뺀 뒤 남는 글이 없으면(답이 `<ask>` 하나뿐인 경우) 첫 질문의 이름표나 묻는 문장을 미리보기로 쓴다. 답 복사 단추는 지금처럼 원문 그대로 복사한다. 붙여 넣는 곳에서 블록이 보여 무엇을 정리했는지 알 수 있고, 같은 글을 다시 보내도 같은 카드로 읽힌다.
- **브리핑 줄 판정.** 브리핑 품질 묶음(`briefing-lines`)은 답에 든 낱말을 본다. 결과 블록의 항목 이름과 설명에도 같은 낱말이 들어가므로 판정이 바뀌지 않는다.
- **배포 순서.** PR1 이 먼저 간다. PR2, PR3, PR4 는 서로 기대는 동작이 없어 어느 순서로든 머지된다. 같은 파일을 고치는 곳은 `answer-body.tsx`(PR2 의 카드 상태, PR3 의 조각 나누기, PR4 의 말풍선), `message-bubble.tsx`(PR2 의 `superseded`, PR4 의 사람 말풍선), `web/src/lib/ask.ts`(PR2 의 판정 함수, PR3 의 `splitAnswer` 옮기기)이고, 뒤에 머지하는 PR 이 앞 PR 의 변경 위에 합친다.

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | 브라우저 테스트(`design-tokens.spec.ts`): 대화, 설정, 연결, 사용 사례, 관리자 화면의 바탕과 주 단추의 계산된 색이 그 밝기의 `--background`, `--primary` 값과 같다. 색 값을 테스트에 박지 않고 토큰과 비교한다. 밝기 설정을 바꾸면 두 값이 함께 바뀐다. Node 테스트(`design-tokens.test.ts`): 새 `float-shadow` 를 두 밝기에서 선언한다 |
| REQ2 | 토큰 짝: `CONTRAST_PAIRS`(지금은 단위 테스트의 `web/test/unit/theme-contrast.ts`)에 본문 글자 7:1 짝(`foreground` 와 바탕, 면, `muted`, `primary-soft`, `accent`), `foreground-soft` 와 옅은 바탕 짝, `primary-foreground` 와 `destructive-foreground` 짝을 더한다. 새 목록을 따로 만들지 않는다. 그린 짝: 각 화면 PR 의 브라우저 테스트가 360px 에서 실제 요소의 계산된 글자색과 그 요소에서 위로 올라가며 처음 칠해진 바탕을 읽어 대비를 계산한다(`color.ts`). 대상은 링크(PR1), 고른 선택지와 그 설명, 추천 알약(PR2), 차이 알약과 결과 카드 글(PR3), 사람 말풍선 안 글과 버전 단추, 작업 과정 알약 안 글(PR4)이다. 높이는 같은 테스트가 경계 상자로 잰다 |
| REQ3 | Node 테스트(`ask.test.ts`): `askLayout` 의 세 모양과 질문마다 다른 모양, 이모지 버림, 추천 순서와 처음 고름. Node 테스트(`ask-card-view.test.ts`): 답 글이 목록 행이나 칩으로 그려지고 답한 카드가 한 줄로 줄어든다. 브라우저 테스트(`ask-card.spec.ts`, 360px, 두 밝기): 고른 선택지의 테두리와 체크 표시, 손가락 화면의 선택지 높이 44px. 1280px 마우스 화면에서 칩과 "직접 입력" 이 같은 줄에 40px 이하로 놓이고, 긴 이름이 두 폭에서 넘치지 않는다 |
| REQ4 | 브라우저 테스트: 빠른 답 카드의 선택지를 누르면 보내기 단추 없이 사용자 메시지가 가고 그 글이 지금 형식이다. 질문 둘 카드는 둘 다 고르고 보내기를 눌러야 간다. "다 골랐어요 (N개)" |
| REQ5 | Node 테스트(`ask-card-view.test.ts`): 답한 카드의 "선택했어요"와 고른 답, 카드의 답 꼴이 아닌 다른 글을 보내면 열려 있음. 브라우저 테스트(가짜 Hermes): 답한 뒤 한 줄로 줄어듦, 빠른 답 카드의 직접 입력 칸과 그 옆 보내기. 카드와 사용자 답 사이에 알림 줄이 끼어도 답함으로 보인다 |
| REQ6 | Node 테스트(`connector-action.test.ts`): `approveLabel` 의 표 줄. Node 테스트(`approval-card-view.test.ts`): 줄마다 카드의 글과 단추. 브라우저 테스트(`approval-card.spec.ts`, 360px): 구매 카드의 큰 상품 이름과 합계, 초록 띠, 두 단추의 같은 높이와 폭(경계 상자 비교), 금융 카드에 띠가 없음, 막힌 줄의 한 단추, 원고 저장 카드의 단추 순서와 글, 계속 허용과 묻지 않기가 남음. 그만두기 확인 창의 두 단추 폭 |
| REQ7 | Control Plane 검사에서 모든 범위의 결과 블록 안내와 브리핑 지시를 확인한다. 실제 모델과 배포 뒤 품질 묶음 `warm-companion` 은 결제 내역 질문과 총액 질문의 `focus` 를 대조한다 |
| REQ8 | Node 테스트(`result-block.test.ts`, `answer-blocks.test.ts`): `focus` 와 예외 판정, 값 섞임, 상한, 닫히지 않은 블록과 어긋난 블록의 코드 블록, 코드 블록 안 예시, 흐르는 중 여는 줄 숨김, 블록 여럿의 순서. Node 테스트(`result-card-view.test.ts`): 네 모양의 카드가 보이는 글과 링크, 사진 주소. 브라우저 테스트: 앞 5건과 작은 합계, 더 보기와 접기, 카드마다 독립된 조작, 짧아도 접힌 총액 카드, 예전 답, 표의 둥근 카드와 가로 넘김 |
| REQ9 | 브라우저 테스트(360px): 위 막대의 얼굴과 앱 이름, 브라우저 상태 줄이 있으면 앱 이름만 숨고 얼굴은 남음(에이전트 아바타 스펙 DECISION20), 보관함 대화, 사용 사례와 연결 화면의 위 막대에 얼굴 없음, 기본 비서 답 옆 이름표 없음 |
| REQ10 | Node 테스트(`web/test/node/chat-markdown-plugins.test.ts`): 말풍선 묶기의 안과 밖 표. 브라우저 테스트(360px): 사람 말풍선 `primary` 바탕과 오른쪽, 답 말풍선 `card` 바탕과 왼쪽, 표와 결과 카드가 말풍선 밖, 도는 동안 청록 알약과 펼치기, 끝나면 접힌 줄 |
| REQ11 | 브라우저 테스트(360px, 넓은 화면): 입력창 모서리와 그림자, 골라진 탭에만 알약, 탭 높이 44px, 옆 막대의 알약. 키보드 위 탭 바는 지금 테스트(`use-keyboard-viewport`)를 그대로 돌린다 |

**스크린샷 기준.** 화면 PR(PR2, PR3, PR4)의 브라우저 테스트는 360px 와 넓은 화면, 라이트와 다크에서 바뀐 부품의 스크린샷을 `testInfo.outputPath` 로 `warm-` 으로 시작하는 이름으로 남긴다(`use-cases.spec.ts` 와 같은 방법). 지금 CI 는 브라우저 결과 폴더를 실패하거나 취소된 때만 올리므로, PR1 이 `.github/workflows/ci.yml` 의 브라우저 job 에 통과해도 `warm-*.png` 만 올리는 단계를 더한다. PR 본문에는 그 산출물 이름을 적는다. Playwright 는 실행마다 결과 폴더를 비우고 CI 의 바뀐 spec 반복 단계가 같은 폴더를 다시 쓰므로, 올라가는 사진은 그 PR 이 고친 spec 이 반복 단계에서 찍은 것이다. 사진을 남기는 테스트는 그 PR 이 고친 spec 에 둔다. 픽셀 비교 기준 이미지는 저장소에 두지 않는다. 글꼴 렌더링이 로컬과 CI 에서 달라 실패만 늘고, 모양은 위 표의 토큰 비교, 그린 짝의 대비, 경계 상자 비교로 본다.
PR1 은 모든 화면을 바꾸므로 브라우저 검사 전체를 돌리게 `검사:전체` 라벨을 붙인다.

**품질 묶음.** 기능 폴더 id 인 `warm-companion` 묶음(`backend/quality/src/main/resources/quality/bundles/warm-companion.json`)을 PR2 가 만들고 PR3 이 문항을 더한다. 평가 사용자에게는 연결한 서비스가 없으므로 문항이 자료를 직접 준다.

| PR | 문항 | 판정 |
| --- | --- | --- |
| PR2 | 고를 것이 분명한 질문(예: 점심 메뉴 셋 가운데 고르기) | `includes` 에 `<ask` 만 둔다. 이모지 속성 안내가 지시에 들어가는지는 PR2 가 새로 두는 `AskFormat` 단위 테스트가 본다(`instructionIncludes` 는 시스템 지시가 아니라 답이 연결한 예약 작업의 지시를 본다) |
| PR3 | 같은 결제 기록으로 올리브영 내역과 총액을 각각 묻는다 | `includesAll` 로 `<result` 와 질문에 맞는 `focus`, 내역 이름 또는 총액을 본다 |
| PR3 | 여행 비용 계획 질문 | `includes` 에 `근거`, `absent` 에 `<result`. 판정의 중심은 결과 블록이 없다는 `absent` 다 |

브리핑은 정한 시각에 도는 일이라 묶음으로 돌리지 못한다. PR3 을 배포한 뒤 코디네이터가 사람 계정의 브리핑을 한 번 왕복해 줄 목록 카드를 보고, 까닭을 PR3 본문에 적는다. 360px 의 실제 휴대폰 모양은 PR4 배포 뒤 한 번 본다.

## PR 나눔

스펙 "범위" 의 네 PR 이다. 계획서는 PR 마다 `docs/features/chat/warm-companion/tasks/<계획>/` 에 두고 그 PR 에서 지운다.

| PR | 바꾸는 모듈 | 함께 고치는 문서 |
| --- | --- | --- |
| PR1 | `web/src/app/globals.css`(값, `float-shadow`), `chat/markdown-components.tsx`(링크 밑줄), 낮은 표면으로 상태를 보이던 곳(`hover:bg-muted`, 강조 줄, 뼈대, `ui/tabs.tsx`, `ui/button.tsx` 의 마우스 올림), `web/test/unit/design-tokens.test.ts`, `web/test/browser/design-tokens.spec.ts`, `.github/workflows/ci.yml`(스크린샷 올리기). 라임 점을 전제로 한 클래스(`text-signal`, `ring-pill`)가 새 값에서 어긋나는 곳만 고친다 | 색의 규칙(지금은 [화면 테마 기능의 "정한 규칙"](../../platform/ui-redesign/README.md#정한-규칙) 이 갖는다), `web/docs/code-architecture.md` 의 "우리 화면의 정체성"(팔레트 이름, 토큰 표, 비서 얼굴 바탕), `docs/code-rules/rule-56.md` 의 primary 쓰임(주 단추, 선택, 초점에 사람 말풍선을 더한다). 말풍선을 칠하는 PR4 보다 먼저 규칙이 바뀌어 있게 PR1 이 고친다 |
| PR2 | `web/src/lib/ask.ts`, `chat/ask-card.tsx`, `chat/answer-body.tsx`, `chat/message-list.tsx`, `chat/message-bubble.tsx`, `chat/approval-card.tsx`, `chat/checkout-summary.tsx`, `chat/content-draft-save-card.tsx`, `chat/approval-group.tsx`, `chat/task-card-menu.tsx`, `web/src/lib/connector-action.ts`, Control Plane `AskFormat`, 품질 묶음 | `docs/features/chat/chat/README.md` 의 선택 카드, `docs/features/connectors/connector-policy/flow.md` 의 승인 카드 단추 |
| PR3 | `web/src/lib/answer-blocks.ts`(옮김), 새 `web/src/lib/result-block.ts`, 새 `chat/result-card.tsx`, `chat/answer-body.tsx`, `chat/markdown-components.tsx`, `chat/system-message.tsx`, `web/src/lib/todo.ts`(import 경로), Control Plane 새 「정리된 결과」 절, `ContextAssembler`, 「답변 형식」 절(표 줄의 예외), `ProactiveCheckInstructions`, `ReplyViews`(인용 미리보기), `web/src/lib/reply.ts`(입력창 인용 상자의 `excerptOf`), 품질 묶음 | 새 ADR `docs/adr/ADR-20261203-result-block.md`, `docs/adr/INDEX.md`, `docs/features/proactive/proactive/flow.md` 의 "아침 브리핑" 지시와 입력 줄, `docs/features/chat/answer-quality/README.md` 에 결과 블록 안내를 가리키는 한 줄 |
| PR4 | `shell/mobile-top-bar.tsx`, `shell/app-shell.tsx`, 새 `shell/assistant-face.tsx`, `shell/places.tsx`, `chat/message-bubble.tsx`, `chat/version-switcher.tsx`, `chat/markdown.tsx`, `chat/markdown-plugins.ts`, `chat/answer-body.tsx`, `chat/activity/activity-block.tsx`, `globals.css`(알약 반짝임), `chat/composer.tsx` | `web/docs/code-architecture.md` 의 "화면 틀" 그림과 위 막대 문단, 대화 화면 구조 표(내가 보낸 줄, 비서가 답한 줄, 입력창, 작업 과정), `docs/features/chat/single-chat-ui/README.md` 의 위 막대 한 줄 |

PR 마다 이 기능 README 의 `covers:` 줄에 고친 부품을 더한다. PR1 이 상태를 "일부 구현" 으로, 네 PR 가운데 마지막에 머지하는 PR 이 "구현됨" 으로 바꾸고 `node scripts/docs/area-index.ts` 를 돌린다.
ADR 은 결정을 지키는 코드와 한 PR 로 간다(저장소 `AGENTS.md` "머지는 PR 로 한다"). 그래서 이 설계 PR 은 ADR 파일을 만들지 않고, 아래 표의 경로와 내용을 PR1, PR3 이 만든다.

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 화면 팔레트를 따뜻한 동반자로 바꾸고 주색을 사람 말풍선에도 쓴다(스펙 DECISION10, DECISION17, DECISION26, 이 설계의 DECISION1, DECISION2, DECISION3) | architecture | PR1 이 정했고 지금은 [화면 테마 기능의 "정한 규칙"](../../platform/ui-redesign/README.md#정한-규칙) 이 갖는다. 팔레트, 강조 색을 쓰는 곳, 모서리 값을 새로 정하고 움직임은 남긴다 | `web/src/app/globals.css`, `web/docs/code-architecture.md` 의 "우리 화면의 정체성", rule-56 |
| 정리된 결과를 답 안의 태그 블록으로 받고 화면이 모양을 고른다(스펙 DECISION4, DECISION13, DECISION19, 이 설계의 DECISION4, DECISION5) | architecture | 루트 `docs/adr/ADR-20261203-result-block.md`(PR3, 층 backend, frontend). ADR-026 의 선택 카드 방식을 둘째 블록에 넓힌다. 기각한 대안(마크다운만 꾸미기, 코드 블록 속 JSON, MCP 도구로 따로 저장)과 되돌릴 때 저장된 답이 원문으로 보이는 비용을 적는다 | `InstructionCatalog.RESULT_BLOCK`, `web/src/lib/result-block.ts` |
| 대화 화면 구조(답 말풍선, 얼굴의 자리, 작업 과정 알약) | 대화 화면 구조 | 필요 없음. 스펙 "결정 기록 연결" 대로 화면 구조 표를 고친다 | `web/docs/code-architecture.md` 의 대화 화면 구조 표 |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 팔레트를 토큰에 들이는 방법 | 토큰 이름은 그대로 두고 값만 바꾼다. `pill` 과 `signal` 은 이름의 뜻(진행 중 점과 그 알약)이 같아 청록 값으로 다시 쓴다 | 작성자 | 이름을 바꾸면 모든 화면 파일을 고쳐야 하고 PR1 이 변경 줄 상한을 넘는다. 이름의 쓰임이 그대로라 값만 바꿔도 뜻이 맞는다 |
| DECISION2 | 팔레트에 없는 색 | 위 "색 토큰" 표의 값이다. 낮은 표면은 보조 글자 4.5:1 을 넘는 가장 진한 값, 의미 색의 옅은 바탕은 그 색 글자가 4.5:1 을 넘는 값, 안내 색은 중립 갈색이다 | 작성자 | 스펙 DECISION25 가 설계에 맡겼다. 스펙 REQ2 의 대비를 계산으로 지키고, 팔레트에 없는 파랑을 새로 들이지 않는다 |
| DECISION3 | 둥글기와 그림자 | 카드 14px, 말풍선 16px, 대화 입력창 18px, 기본 입력칸과 단추와 행 8px, 알약은 원. 카드에는 따뜻한 갈색 그림자, 대화 입력창에는 떠 있는 그림자를 쓴다 | 사용자 | 2026-12-09에 입력칸을 덜 둥글게 하고 카드에도 같은 모서리 단계를 적용하는 B안을 골랐다 |
| DECISION4 | 결과 블록의 형식 | 선택 카드와 같은 꼴의 `<result>` 와 `<item>` 줄이다. 값과 합계, 차이는 글자 그대로 받는다 | 작성자 | 같은 꼴이면 파서와 안내의 규칙(한 줄에 태그 하나, 이스케이프)을 함께 쓴다. 금액 형식을 화면이 해석하면 통화와 단위마다 규칙이 늘고, 스펙은 화면이 더하지 않는다고 정했다 |
| DECISION5 | 결과 블록 안내의 자리 | 모든 실행의 공통 지시에 새 절로 넣는다 | 작성자 | 브리핑, 전문 에이전트, 대화가 같은 형식을 써야 하고, 실행마다 같은 글이라 프롬프트 캐시를 깨지 않는다. 선택 카드 안내처럼 대화 turn 에만 넣으면 맡긴 전문 에이전트가 블록을 모른다 |
| DECISION6 | 승인 단추 글을 고르는 곳 | 웹이 지금 받는 요약 칸(구매, 금융)으로 고르고 나머지는 "승인" 이다. 플러그인이 선언하는 단추 글은 만들지 않는다 | 작성자 | 새 응답 칸과 플러그인 선언 계약 없이 스펙이 든 예 가운데 구매와 금융(주문서까지 채우기, 매수 주문 넣기)을 얻는다. 스펙이 든 "메일 보내기" 처럼 플러그인 도구의 동작은 화면이 알 칸이 없어 "승인" 으로 남는다. 선언 칸은 필요한 플러그인이 생길 때 그 기능에서 정한다 |
| DECISION7 | 답한 카드와 닫힌 카드의 흐림 | 고르지 않은 선택지와 닫힌 카드는 투명도로 흐린다 | 작성자 | 스펙 REQ5 와 DECISION21 이 시안의 흐린 모양을 정했다. "비활성 단추는 바래게 하지 않는다" 는 규칙과 다르므로 새 팔레트 ADR 이 이 예외를 적는다 |
| DECISION8 | 답 말풍선을 만드는 자리 | 마크다운을 한 번 읽은 트리에서 rehype 플러그인이 맨 위 글 요소를 묶는다 | 작성자 | 글을 줄 단위로 다시 나누면 표와 목록, 코드 펜스를 두 번 해석해야 하고, 흐름 중 흐림 효과의 위치 계산과 어긋난다. 한 트리에서 묶으면 지금 플러그인 순서를 그대로 쓴다 |
| DECISION9 | 이모지가 어긋난 선택지 | 그 이모지만 버리고 카드는 그린다 | 작성자 | 이모지는 꾸밈이라 하나가 틀렸다고 카드 전체를 코드 블록으로 바꾸면 고를 수 없게 된다. 구조가 어긋난 블록은 지금처럼 코드 블록이다 |
| DECISION10 | 입력창 테두리 | 시안의 옅은 테두리 대신 `input`(바탕 위 3:1 이상)을 쓰고 그림자로 떠 있게 한다 | 작성자 | 글을 넣는 자리의 경계는 3:1 을 넘어야 한다. 앞서 입력칸 테두리 대비 1.26:1 을 문제로 고쳤다 |
| DECISION11 | 시안과 스크린샷 | 시안은 저장소에 넣지 않는다. 브라우저 테스트가 찍은 `warm-*.png` 를 CI 가 통과해도 올리게 하고, 픽셀 비교 기준 이미지는 두지 않는다 | 작성자 | 스펙 DECISION16 이 설계에 맡겼다. 지금 CI 는 실패한 실행의 결과만 올려 통과한 PR 의 모양 증거가 남지 않는다. 기준 이미지는 글꼴 렌더링 차이로 실패만 늘린다 |
| DECISION12 | 링크 | 본문 글자색에 늘 밑줄. 사용자 2026-12-27 결정이 링크 색에 밑줄로 바꿨다([화면 테마 스펙](../../platform/ui-redesign/spec.md) 의 DECISION14) | 작성자 | 안내 색을 중립 갈색으로 바꾸면 색만으로 링크를 구분하지 못한다(본문과 1.6:1). 링크는 글자색에 밑줄을 긋는다는 규칙으로 돌아간다 |
| DECISION13 | 옅은 바탕 위 보조 글 | 옅은 주색, 알약, 고른 줄 위 설명과 시각은 `foreground-soft` 다. 낮은 표면만으로 상태를 보이던 곳은 `accent` 로 옮긴다 | 작성자 | 팔레트의 보조 글자색은 옅은 바탕 위에서 4.1:1 안팎이라 스펙 REQ2 의 4.5:1 에 못 미친다. 낮은 표면은 보조 글자 대비를 지키려고 바탕과 거의 같아졌다 |
| DECISION14 | 결과 블록의 긴 글 칸 | 글 칸이 상한을 넘으면 자르고, 숫자 칸이 넘거나 구조가 어긋나면 코드 블록이다 | 작성자 | 설명 한 줄 때문에 매일 아침의 브리핑 카드가 통째로 코드 블록이 되지 않게 한다. 숫자를 자르면 틀린 금액이 보이므로 숫자 칸은 자르지 않는다 |
