#!/usr/bin/env bash
# 실행 시점의 최신 main 에서 변경 조각을 버전 PR 로 올린다. 기본은 계약 조각이다.
# 플러그인 바뀐 점 조각(plugin-version.yml)은 아래 VERSION_* 를 바꿔 같은 흐름을 쓴다.
#   VERSION_BRANCH  봇만 쓰는 브랜치. 기본 contract-version
#   VERSION_APPLY   `apply` 를 받는 Node 스크립트. 기본 이 폴더의 changes.ts
#   VERSION_PATHS   커밋에 넣을 경로. 기본 contracts
#   VERSION_TITLE   커밋과 PR 제목
#   VERSION_SUMMARY PR 본문 첫 줄
# 호출 전에 git 작성자와 origin 인증이 준비돼 있어야 한다.
# 푸시 직전에 main 이 바뀌면 최신 main 으로 다시 적용한다. 세 번을 넘기면 푸시하지 않고 실패한다.
# CONTRACT_VERSION_RECHECK_HOOK 은 테스트가 푸시 직전 재확인을 재현할 때만 둔다. workflow 는 비운다.
set -euo pipefail

if [ -z "${GITHUB_REPOSITORY:-}" ] || [ -z "${GITHUB_REPOSITORY_OWNER:-}" ] || [ -z "${APP_SLUG:-}" ]; then
  echo "GITHUB_REPOSITORY, GITHUB_REPOSITORY_OWNER, APP_SLUG 가 필요하다." >&2
  exit 1
fi

login="${APP_SLUG}[bot]"
script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
branch="${VERSION_BRANCH:-contract-version}"
apply_script="${VERSION_APPLY:-$script_dir/changes.ts}"
add_paths="${VERSION_PATHS:-contracts}"
title="${VERSION_TITLE:-docs(docs): 계약 변경 조각을 버전에 반영한다}"
summary="${VERSION_SUMMARY:-main 에 쌓인 계약 변경 조각을 버전과 기록 줄로 반영한다.}"
attempt=0
while true; do
  attempt=$((attempt + 1))
  git fetch -q origin main
  base=$(git rev-parse origin/main)
  git checkout -q -B "$branch" "$base"
  node "$apply_script" apply
  if git diff --quiet && git diff --cached --quiet; then
    git fetch -q origin main
    if [ "$(git rev-parse origin/main)" = "$base" ]; then
      echo "적용 결과가 비어 커밋하지 않는다."
      exit 0
    fi
  else
    # shellcheck disable=SC2086 # 경로 여러 개를 공백으로 나눠 받는다.
    git add -A -- $add_paths
    git commit \
      -m "$title" \
      -m "main 에 들어온 순서대로 등급에 맞춰 버전을 올리고 기록을 더한 뒤 조각을 지운다."
    if [ -n "${CONTRACT_VERSION_RECHECK_HOOK:-}" ]; then
      "$CONTRACT_VERSION_RECHECK_HOOK"
    fi
    git fetch -q origin main
    if [ "$(git rev-parse origin/main)" = "$base" ]; then
      break
    fi
  fi
  if [ "$attempt" -ge 3 ]; then
    echo "main 이 적용 중에 바뀌어 이 실행은 푸시하지 않는다." >&2
    exit 1
  fi
  echo "main 이 바뀌어 최신 main 으로 다시 적용한다."
done

if git fetch -q origin "$branch" 2>/dev/null; then
  expected=$(git rev-parse FETCH_HEAD)
  git push -q --force-with-lease="refs/heads/${branch}:${expected}" origin "HEAD:refs/heads/${branch}"
else
  git push -q origin "HEAD:refs/heads/${branch}"
fi

json=$(gh pr list --repo "$GITHUB_REPOSITORY" --head "$branch" --base main --state open \
  --json number,author,headRepositoryOwner,isCrossRepository)
number=$(node "$script_dir/version-pr.ts" --owner "$GITHUB_REPOSITORY_OWNER" --author "$login" <<<"$json")
if [ -z "$number" ]; then
  body=$(printf '%s\n\n%s\n' "$summary" "같은 세션 검증: 해당 없음, 버전 봇")
  gh pr create --repo "$GITHUB_REPOSITORY" --base main --head "$branch" \
    --title "$title" \
    --body "$body"
fi
