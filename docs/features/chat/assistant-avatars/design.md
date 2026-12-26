# 골라 쓰는 비서 모습 기술 설계

동작은 [README](README.md) 가 갖는다. 고르는 방식과 저장은 테마 팩([화면 테마 설계](../../platform/ui-redesign/design.md))을 따르고, 여기에는 다른 점과 팩의 구조를 적는다.

## 팩

팩은 `web/src/avatars/packs/<이름>/` 폴더 하나다.

| 파일 | 갖는 것 |
| --- | --- |
| `pack.ts` | 저장 이름, 보이는 이름, 한 줄 소개, 순서(`avatarPack`) |
| `figure.tsx` | 그림 컴포넌트(`Figure`) |
| `figure.css` | 그 그림의 색, 표정과 소품, 움직임 |

`pnpm avatar-packs` 가 폴더를 읽어 `web/src/avatars/generated/` 에 목록, 이름마다의 그림, 스타일 모음을 만든다. 폴더를 더하면 세 곳에 함께 들어가므로 공용 파일을 고치지 않는다. 결과는 커밋하지 않고 `pnpm generate` 가 함께 만든다. 이름의 꼴이나 순서가 틀리거나 파일이 빠지면 생성기가 폴더와 까닭을 알리며 실패한다.

모든 팩의 스타일은 한 화면에 함께 있다. 그래서 규칙은 `[data-avatar-pack="<이름>"]` 안만 고르고, 변수와 `@keyframes` 의 이름은 팩 이름으로 시작한다. 팩의 색은 `:root` 와 `.dark` 에 같은 이름으로 둘 다 적는다.

## 그림의 바탕

그림은 공용 부품 `AvatarCanvas` 안에 그린다. 64×64 자리의 SVG 이고 `data-mood`, `data-motion`, `data-avatar-pack` 을 붙이며 읽기 프로그램에 숨긴다.
상태 `AvatarMood` 와 움직임 `AvatarMotion` 은 `lib/avatar-look.ts` 가 갖는 모든 팩의 공용 이름이다. 움직임 줄이기는 `globals.css` 가 `.avatar-figure` 를 보고 어느 팩이든 움직임과 자세 전환을 멈추므로 팩이 따로 챙기지 않는다.
다른 크기로 그린 원본은 바깥 `g` 하나로 64×64 에 맞춘다. 몸은 어느 상태에서든 상자 가운데를 덮게 둔다. 치우치면 작은 자리에서 윤곽 검사에 걸린다.

## 색

전문 에이전트의 색은 `globals.css` 가 변수 셋으로 넘긴다. 기본 비서에는 이 변수가 없어 팩이 `var(--avatar-soft, <본래 색>)` 처럼 적은 자기 색을 쓴다.

| 변수 | 뜻 | 젤리가 쓰는 곳 |
| --- | --- | --- |
| `--avatar-main` | 이름표의 글자색과 같은 주색 | 볼 |
| `--avatar-soft` | 이름표의 바탕과 같은 옅은 색 | 몸의 바탕 |
| `--avatar-deep` | 둘을 섞은 짙은 색. 다크에서는 짙은 갈색과 섞는다 | 몸의 가장자리 |

옅은 색으로 칠하면 모양이 흐려지는 팩은 주색에서 색조만 가져오고 밝기는 팩이 정한다. `oklch(from var(--avatar-main) ...)` 로 적고, 주색이 없을 때 쓸 본래 색을 `var()` 의 둘째 값에 둔다.

이모지 배지는 `AgentAvatar` 가 왼쪽 위에 단다. 팩은 그 자리에 상태를 나누는 소품을 두지 않는다. 멈춘 자세도 그 자리의 모양만으로 상태를 나누지 않는다.

## 그리는 자리

화면 틀 위의 `AppearanceProvider` 가 고른 팩의 그림을 `AvatarFigureProvider` 로 알리고, 모든 자리는 `AvatarFigure` 나 그것을 감싼 `AgentAvatar` 를 쓴다. 화면 코드는 팩의 이름을 보지 않는다. 로그인 화면만 기본 팩의 그림을 바로 쓴다.
기본 팩의 이름은 `web/src/avatars/default-avatar-pack.ts` 한 곳에 있다.

## 저장

| 자리 | 하는 일 |
| --- | --- |
| `app_user.avatar_pack` | 고른 팩의 이름이다. 비면 고른 적이 없다 |
| `PUT /api/v1/me/avatar-pack` | 요청자의 이름을 저장한다. 서버는 이름의 꼴만 본다. 내 정보의 `avatarPack` 으로 돌려준다 |
| `PUT /api/appearance/avatar-pack` | 웹 라우트다. 목록에 있는 이름만 저장한다 |
| 루트 레이아웃 | 내 정보의 이름을 읽어 첫 화면부터 그 팩으로 그린다. 고른 적이 없거나, 목록에 없거나, 내 정보를 읽지 못했으면 기본 팩이다. 목록에 없는 이름은 계정에서 지우지 않는다 |

고르면 화면을 먼저 바꾸고 저장한다. 차례와 실패 처리는 테마 팩과 같은 `createLatestSave` 가 맡는다.

테마 팩과 달리 쿠키를 쓰지 않는다. 쿠키는 로그인 화면을 이 기기에서 마지막으로 쓴 테마로 보이려고 둔 것인데, 비서 모습은 로그인 전에 늘 기본 팩이다. 그래서 쿠키를 계정에 맞추는 요청과 고른 적이 없을 때만 저장하는 요청(`onlyIfUnset`)도 없다.

## 검사

팩을 더해도 검사를 고치지 않게 모든 검사가 팩 폴더를 돈다. 고르는 칸과 생성기의 검사에 필요한 둘째 팩은 테스트 안에만 있다.

| 검사 | 보는 것 |
| --- | --- |
| `web/test/browser/avatar-packs.spec.ts` | 실제 부품과 스타일로 그린 그림. 20px 과 28px 의 멈춘 그림에서 일곱 상태가 밝기만으로 서로 다른지, 모든 테마의 두 밝기에서 윤곽이 바탕과 구분되는지, 도는 상태마다 움직이고 움직임 줄이기에서 멈추는지. 기본 색과 여덟 색을 모두 본다. 서버 없이 돈다 |
| `web/test/unit/avatar-packs.test.ts` | 생성기, 없는 이름의 기본 팩, 스타일이 자기 그림 밖을 고르지 않는지, 화면 코드가 팩의 이름을 쓰지 않는지 |
| `web/test/node/avatar-picker.test.ts`, `avatar-save.test.ts` | 고르는 칸의 표시와 하나뿐일 때 숨기기, 저장과 실패 |
| `web/test/browser/assistant-avatars.spec.ts` | 계정에 저장한 팩이 여러 화면에 보이는지, 목록에서 사라진 이름 |
| `AvatarPackApiTest` | 저장 API 와 다른 사용자의 격리 |
