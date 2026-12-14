# 로컬 실제 검증

동작을 바꾸는 PR 은 가짜 Hermes 테스트만으로 열지 않는다. 이 맥에서 실제 Control Plane, 실제 Hermes(실제 모델 호출), 실제 Chromium 을 띄워 바꾼 흐름의 칸마다 돌려 본 뒤 연다.
이 문서는 그 스택을 띄우는 법과 시나리오를 돌리는 법을 갖는다. 여기 적은 포트와 이름은 이 맥에서만 쓰는 로컬 값이다.

## 띄우기

```bash
# cwd: 저장소 root
node scripts/dev/local-stack.ts up        # 없으면 만들고 띄운다. 바뀐 것만 다시 만든다
node scripts/dev/local-stack.ts status
node scripts/dev/local-stack.ts logs backend --follow   # mysql, proxy, hermes, backend, web
node scripts/dev/local-stack.ts down      # 컨테이너만 내린다. 로컬 데이터는 남는다
```

`up` 이 하는 일은 아래와 같다. 처음에는 이미지 빌드로 20분 넘게 걸리고, 그 뒤에는 바뀐 것만 다시 만든다.

| 구성 | 만드는 법 | 맥에서 여는 주소 |
| --- | --- | --- |
| MySQL | `mysql:8.4`, 데이터는 볼륨 `fos-local-mysql` | 열지 않는다 |
| Hermes | `hermes/tests/hermes_contract.py` 가 고정한 상류 commit 의 이미지에 `scripts/dev/local-stack/hermes.Dockerfile` 이 bun, Claude Code, PyYAML 을 더한다. `hermes/bundle.sh` 로 만든 대시보드 plugin 묶음과 `connectors/Dockerfile` 의 플러그인 묶음을 붙인다 | 열지 않는다 |
| 브라우저 | `browser-image/Dockerfile`. Control Plane 이 `scripts/dev/local-stack/docker-proxy.ts` 중계로 사용자마다 띄운다 | 열지 않는다 |
| Control Plane | 맥에서 `./gradlew :app:bootJar` 로 만든 jar 를 Java 컨테이너로 띄운다. 브라우저 컨테이너의 망 주소로 붙어야 해서 같은 망에 둔다 | `http://127.0.0.1:47380` |
| web | `web/Dockerfile` | `http://localhost:47300` |

로컬 데이터(Hermes 집, 첨부, 브라우저 프로필, 만든 비밀값, 받은 원본)는 `~/.local/share/fos-assistant/local-stack/` 에 남는다. `down` 뒤 `up` 해도 로그인, 연결, 대화가 그대로다.
처음부터 다시 시작하려면 `down` 뒤 그 폴더의 `hermes-home/`, `profile-keys/` 와 볼륨 `fos-local-mysql` 을 지운다. 첫 관리자는 빈 DB 에서만 들어간다.

## 사용자 파일과 계정

`~/.config/fos-assistant/local.env`(mode 600)에 사람이 값을 넣는다. 스크립트는 칸이 있는지만 보고 값을 출력하지 않는다. 칸이 비었으면 빠진 칸 이름만 알리고 멈춘다.

| 칸 | 뜻 |
| --- | --- |
| `AUTH_GOOGLE_ID`, `AUTH_GOOGLE_SECRET` | Google OAuth 웹 클라이언트. 승인된 리디렉션 URI 에 `http://localhost:47300/api/auth/callback/google` 을 넣는다 |
| `ASSISTANT_FIRST_ADMIN_EMAIL` | 로컬 web 에 관리자로 들어갈 Google 계정 |
| `CLAUDE_CODE_OAUTH_TOKEN` | 선택. `claude setup-token` 으로 만든 토큰. Hermes 컨테이너 전체가 쓰는 공용 값이 된다. 개인 구독으로 시험하려면 넣지 않고 web 의 AI 구독 화면에 넣는다 |

Codex(ChatGPT) 계정은 기기 코드로 Hermes 의 공용 provider `openai-codex` 에 연결한다. 같은 OpenAI 계정으로 두 곳에 로그인하면 앞선 로그인이 끊길 수 있다.

```bash
node scripts/dev/local-stack.ts login codex
```

연결한 뒤 관리자 화면의 모델 설정에서 그룹 모델 단계를 고른다. 시나리오는 `--provider`, `--model` 로 모델을 고정해 돌릴 수도 있다.
서비스(네이버, Gmail 등)는 로컬 web 에서 사람이 직접 로그인하고 연결한다. 운영자 값(`operator_env`)이 필요한 플러그인은 로컬 목록에 넣지 않는다.
결제 비밀번호 입력과 최종 결제 승인은 어떤 경우에도 자동으로 하지 않는다.

## 시나리오 돌리기

```bash
node scripts/dev/local-regress.ts                         # 사람 없이 도는 시나리오 전체
node scripts/dev/local-regress.ts --scenario chat-today-date --repeat 1
node scripts/dev/local-regress.ts --changed               # origin/main 대비 바꾼 파일에 걸린 시나리오만. PR 열기 전에 돌린다
node scripts/dev/local-regress.ts --with-human            # 사람 계정 칸도 돈다. 사람 단계 앞에서 멈춘다
node scripts/dev/local-regress.ts schedule install        # 매일 03:00 사람 없이 도는 칸 전체를 돌린다(launchd)
```

시나리오는 품질 평가 API(`/api/v1/admin/quality/evals`)로 평가 전용 사용자에게 돌린다. 판정 규칙은 [품질 묶음](../../../docs/features/admin/agent-quality/design.md) 의 "묶음 파일" 과 "판정" 을 그대로 쓴다.
결과는 `~/.local/share/fos-assistant/regress/<시각>/` 에 `result.json` 과 `report.md` 로 남는다. 직전 실행과 비교해 새로 실패한 칸을 맨 위에 보이고, 칸마다 모델, 모델 호출 수, 도구 호출 수, 입력과 출력 토큰, 걸린 시간을 적는다. 답 본문과 토큰은 남기지 않는다.
밤 실행에서 새 실패가 나오면 원래 checkout 의 `.orch/local-regress/` 에 알림 파일을 쓴다.

### 시나리오 파일

기능 하나가 `scripts/dev/scenarios/<기능>.json` 파일 하나다. 다른 작업은 파일을 더해 칸을 늘린다.

| 칸 | 뜻 |
| --- | --- |
| `title` | 보고서에 보일 이름 |
| `repeat` | 반복 횟수. 없으면 3. LLM 판단이 드는 칸은 3 이상이다 |
| `human` | 사람 계정이 필요하면 참. `--with-human` 일 때만 돈다. `humanSteps` 에 사람이 할 단계를 적는다 |
| `paths` | `--changed` 가 이 시나리오를 고르는 경로 앞머리 |
| `bundle` | 품질 묶음 형식 그대로의 묶음. id 는 `local-` 로 시작한다. `up` 이 운영 묶음과 함께 Control Plane 에 넣는다 |
| `useBundle` | `bundle` 대신 운영 묶음 id 를 그대로 돌린다 |
| `disabled` | 아직 돌릴 수 없는 까닭. 있으면 돌리지 않고 보고서에 남긴다 |

칸은 묶음의 문항 하나다. 기대(도구 호출, 카드 상태, 답 판정)는 문항의 `expect` 에 적는다.
