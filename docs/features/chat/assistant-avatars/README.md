# 골라 쓰는 비서 모습

상태: 일부 구현

covers: `web/src/avatars/`, `web/scripts/generate-avatar-packs.mts`, `web/packages/shared/src/components/agent/avatar-canvas.tsx`, `web/packages/shared/src/components/agent/avatar-figure.tsx`, `web/src/components/settings/avatar-picker.tsx`, `web/src/app/api/appearance/avatar-pack/`, `backend/user/src/main/java/com/bifos/assistant/user/application/AvatarPackService.java`

비서 캐릭터를 테마처럼 여러 모습 가운데 골라 쓰는 기능이다. 구조와 저장은 [설계](design.md) 가 갖는다.
사용자가 2026-12-26 "젤리가 마음에 들지 않는다, 우리만의 아바타를 여러 개 두고 테마 팩처럼 골라 바꾸고 싶다" 고 요청했다. 지금은 고르는 틀과 첫 팩인 젤리가 있다. 새 캐릭터는 사용자가 시안을 고른 뒤 팩으로 더한다.

## 지금 동작

- 모습 하나를 아바타 팩이라 부른다. 고른 팩 하나가 위쪽 얼굴, 답 자리, 새 대화 화면, 맡긴 일 카드, 결과 줄, 에이전트 목록과 설정의 이름표를 모두 그린다.
- 전문 에이전트도 같은 팩으로 그린다. 고른 색으로 칠하고 왼쪽 위에 고른 이모지 배지를 다는 것은 전과 같다. 기본 비서는 팩의 본래 색이다.
- 어느 팩이든 상태는 쉬는 중, 생각 중, 도구, 화면, 답 기다림, 끝남, 실패의 일곱이다. 언제 어느 상태가 되는지는 [일하는 모습을 보이는 에이전트 아바타](../agent-avatar/README.md) 를 그대로 따른다. 기기의 움직임 줄이기를 켜면 멈추고, 멈춘 그림에서도 색 없이 구분된다.
- 고른 팩은 사용자마다 계정에 저장해 다른 기기에서도 같다. 고른 적이 없거나 목록에 없는 팩이면 기본 팩(젤리)이다. 테마 팩을 바꿔도 비서 모습은 그대로다.
- 로그인 전 화면은 늘 기본 팩이다.

## 고르는 화면

설정의 "화면 모양" 에서 테마 아래에 "비서 모습" 이 있다. 팩마다 멈춘 그림, 이름, 한 줄 소개를 보이고, 누르면 저장 단추 없이 바로 바뀐다.
지금 쓰는 팩은 테두리 색과 함께 체크 표시와 굵은 이름으로 알린다. 저장하지 못하면 앞의 모습으로 되돌리고 알린다.
고를 팩이 하나뿐이면 이 칸을 보이지 않는다. 지금이 그렇다.
