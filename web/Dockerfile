# Stage 1: dependencies
FROM node:26.15.1-alpine AS deps

# Node 25 부터 배포본에 corepack 이 없어 npm 으로 pnpm 을 설치한다.
RUN npm install -g pnpm@12.25.1
WORKDIR /app

COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
COPY packages/admin/package.json ./packages/admin/
COPY packages/shared/package.json ./packages/shared/
RUN pnpm install --frozen-lockfile

# Stage 2: build
FROM node:26.15.1-alpine AS builder

# Node 25 부터 배포본에 corepack 이 없어 npm 으로 pnpm 을 설치한다.
RUN npm install -g pnpm@12.25.1
WORKDIR /app

COPY --from=deps /app ./
COPY . .
# 빌드 전에 웹과 저장소의 계약을 로컬 개발과 같은 상대 경로에 둔다.
# 추가 빌드 문맥 repo(저장소 root)가 있어야 한다. 없으면 Docker 가 repo 이미지를 받으려다
# 「pull access denied」 로 끝난다. 로컬에서는 web/ 에서 docker buildx build --build-context repo=.. . 로 만든다.
COPY --from=repo contracts /contracts

ENV NEXT_TELEMETRY_DISABLED=1
# 비밀값은 요청을 받을 때 읽으므로 빌드에는 배포되지 않는 자리표시자만 준다.
# 이 다섯 값이 자리표시자의 정본이다. 로컬 pnpm build, scripts/dev/check-local.ts, web/test/browser/web-server.ts 가 같은 값을 쓴다.
ENV AUTH_SECRET=build-time-placeholder
ENV ASSISTANT_JWT_SECRET=build-time-placeholder
ENV CONTROL_PLANE_BASE_URL=http://build-time-placeholder
ENV AUTH_GOOGLE_ID=build-time-placeholder
ENV AUTH_GOOGLE_SECRET=build-time-placeholder
# 화면 전환을 끄려면 build arg 로 off 를 준다. 주지 않으면 코드의 기본값을 따른다.
ARG NEXT_PUBLIC_VIEW_TRANSITION
ENV NEXT_PUBLIC_VIEW_TRANSITION=${NEXT_PUBLIC_VIEW_TRANSITION}
RUN pnpm build
# 빌드 인자는 실행 환경으로 넘기지 않고 standalone 산출물 안에 기록한다. 원본 커밋을 모르면 빈 값으로 둔다.
# SHA 만 달라지면 앞의 웹 빌드 층은 다시 사용한다.
ARG SOURCE_COMMIT
RUN case "$SOURCE_COMMIT" in \
      "") ;; \
      *[!0-9a-f]*) echo "SOURCE_COMMIT 이 40자리 소문자 16진수가 아니다" >&2; exit 1 ;; \
      *) [ "${#SOURCE_COMMIT}" -eq 40 ] || { echo "SOURCE_COMMIT 이 40자리 소문자 16진수가 아니다" >&2; exit 1; } ;; \
    esac \
    && printf '%s\n' "$SOURCE_COMMIT" > .next/standalone/fos-source-commit.txt

# Stage 3: runtime
FROM node:26.15.1-alpine AS runner

WORKDIR /app

ENV NODE_ENV=production
ENV NEXT_TELEMETRY_DISABLED=1
ENV PORT=3000
ENV HOSTNAME=0.0.0.0

# 기본 이미지에 남은 Alpine 패키지(busybox, ssl_client 등)의 보안 수정 버전을 받는다.
RUN apk upgrade --no-cache

# 실행은 node만 사용하므로 npm·corepack 본체와 캐시, 패키지 관리자 실행 링크를 뺀다.
# Yarn 본체(/opt/yarn-*)는 유지한다.
RUN rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack \
    /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack \
    /usr/local/bin/pnpm /usr/local/bin/pnpx /usr/local/bin/yarn /usr/local/bin/yarnpkg \
    /root/.cache/node/corepack /root/.npm \
    && addgroup -S nodejs && adduser -S nextjs -G nodejs

COPY --from=builder /app/.next/standalone ./
COPY --from=builder /app/.next/static ./.next/static
# public 은 checkout 의 권한을 그대로 가져온다. 배포 checkout 은 파일 600 이라 nextjs 가 sw.js 를 읽지 못해 500 이 난다.
# 그래서 `--chmod=755` 로 읽기를 연다(8진수는 구버전 Docker 도 받는다).
COPY --from=builder --chmod=755 /app/public ./public

USER nextjs:nodejs

EXPOSE 3000

CMD ["node", "server.js"]
