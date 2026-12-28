# rule-56

색·간격·움직임은 테마 토큰을 쓰고 예외 inline에는 이유를 단다.

검사: [fos/theme-colors](../../oxlint.config.ts), [테마 토큰](../../web/test/unit/design-tokens.test.ts), [테마 팩](../../web/test/unit/theme-packs.test.ts), [리뷰](../../docs/code-review.md)

## 까닭

화면의 색과 간격, 움직임을 토큰으로 바꿔 일관되게 조정할 수 있게 한다.

## 예외와 검토 범위

색을 `#` 값이나 `bg-white`, `bg-black`으로 적지 않는다.
팩마다 다를 수 있는 색, 그림자, 유리, 글자 크기, 모서리는 테마 팩의 값(`web/src/themes/theme-pack.ts`)에 더하고 팩 파일마다 값을 적는다. 움직임, 에이전트의 색처럼 모든 팩이 같은 값은 `globals.css`에 더한다. 비서 캐릭터의 색과 움직임은 아바타 팩의 `figure.css`(`web/src/avatars/packs/`)가 갖고, 인형 모습 팩이 함께 쓰는 값은 `web/src/avatars/plush/plush.css` 가 갖는다.
그림자는 `shadow-card`와 `shadow-float`, 글자 크기는 `text-sm` 같은 클래스로 쓴다. 둘레 글자에 맞추는 비율(`text-[0.9em]`)은 직접 적을 수 있다.
뒤를 흐리는 면은 `globals.css`의 `.glass`로만 그린다.
화면 코드는 팩의 이름이나 `data-theme-pack` 속성을 보고 갈라지지 않는다.
토큰으로 바꿀 수 없는 색만 `artifact-panel.tsx`의 `bg-white`처럼 그 줄 위에 `oxlint-disable-next-line fos/theme-colors -- 까닭`을 단다.
연속값처럼 클래스로 표현할 수 없는 inline에는 바로 위에 까닭을 단다.
primary는 주 단추, 선택, 초점과 사람이 보낸 말풍선, 답과 마크다운의 소제목·굵은 글·목록 표시에만 쓴다.
대화와 마크다운의 링크는 `LINK_CLASS`(`web/packages/shared/src/lib/link-class.ts`)로 그린다. 주색 면인 내 말풍선의 링크만 말풍선의 글자색에 밑줄을 긋는다.
안내는 Notice, 상태는 Badge의 의미 색을 쓴다.

## 이 저장소의 사례

[notice.tsx](../../web/packages/shared/src/components/ui/notice.tsx)에서 확인한다.
Notice는 안내와 오류 상자를 의미 색으로 그리는 공통 부품이다.

토큰은 globals.css의 @theme에서 팩의 변수와 연결하고 Tailwind 클래스로 쓴다.
값의 원본은 [팩 파일](../../web/src/themes/packs/apricot.ts)이고, 생성기가 팩마다의 CSS 변수를 만든다.
테마 팩 검사는 생성한 CSS 가 팩 파일과 같은지, 모든 팩의 대비가 기준을 넘는지, 화면 코드가 팩의 이름을 쓰지 않는지 확인한다.
모서리, 그림자, 글자 크기의 임의 값과 유리 클래스 밖의 흐림, 인라인 스타일의 주석은 연결한 토큰 검사가 확인한다.
화면 코드가 직접 적은 색은 oxlint 가 막고, 예외의 까닭이 빠졌는지는 토큰 검사가 확인한다. primary 사용 범위는 리뷰로 확인한다.
움직임의 길이와 곡선도 토큰을 쓴다.

## 리뷰가 보는 것

도구는 직접 적은 색과 임의 값, 주석 유무를 본다.
리뷰는 예외의 까닭이 맞는지, primary 가 위에 적은 자리에만 쓰이는지, 안내와 상태가 Notice 와 Badge 의 의미 색을 쓰는지 본다.
