# build context 는 저장소 root 다. connectors/ 바로 아래 플러그인을 함께 묶는다.
# 복사할 범위는 같은 자리의 Dockerfile.dockerignore 가 정한다.
FROM oven/bun:1.4.5-alpine@sha256:da816670775f4c2b4e990b6b1847cf5540dcdc721a42033dd331ce7a88ba6a3b AS build
ARG SOURCE_COMMIT
WORKDIR /src
# 소스보다 의존성 층을 먼저 두어 lockfile이 같으면 설치를 재사용한다.
COPY connectors/career/package.json connectors/career/bun.lock connectors/career/
# 실행기(runner/)의 의존성은 플러그인의 postinstall 이 함께 설치하므로 그 lockfile 도 이 층에 둔다.
COPY connectors/career/runner/package.json connectors/career/runner/bun.lock connectors/career/runner/
COPY connectors/github/package.json connectors/github/bun.lock connectors/github/
COPY connectors/gmail/package.json connectors/gmail/bun.lock connectors/gmail/
COPY connectors/google-calendar/package.json connectors/google-calendar/bun.lock connectors/google-calendar/
COPY connectors/naver-mail/package.json connectors/naver-mail/bun.lock connectors/naver-mail/
COPY connectors/tossinvest/package.json connectors/tossinvest/bun.lock connectors/tossinvest/
RUN set -e; for lock in connectors/*/bun.lock; do bun install --cwd "$(dirname "$lock")" --frozen-lockfile --network-concurrency=1; done
COPY connectors connectors
RUN bun run connectors/core/bundle/package.ts build /bundle "$SOURCE_COMMIT"

FROM scratch AS bundle
COPY --from=build /bundle /bundle
# 실행용 이미지가 아니다. docker create/cp만 쓰고 start/run하지 않는다.
CMD ["/none"]
