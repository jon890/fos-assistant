"use client";

import { ManualReconnectNotice } from "@/components/connector/manual-reconnect-notice";
import { safeAuth } from "@/lib/connection-oauth";
import { ConnectionBadge } from "@/components/connector/connection-badge";
import { CONNECTION_BACK } from "@/components/connector/connector-not-found";
import { PageFrame } from "@/components/ui/page-frame";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { PAGE_HEADS } from "@/lib/page-head";
import type { ConnectorConnection, ConnectorField } from "@/lib/connection";
import { fetchLoaded, formatChecked, type Loaded } from "@/lib/connection-load";

/** 연결 하나의 화면을 읽는 동안 보이는 뼈대다. */
export function ConnectionLoading() {
  return (
    <PageFrame title="" titlePending back={CONNECTION_BACK}>
      <ListSkeleton />
    </PageFrame>
  );
}

/** 연결 상태를 읽지 못했을 때의 화면이다. 다시 읽는 동안 뼈대를 보여 눌린 것이 보이고 거듭 눌리지 않게 한다. */
export function ConnectionLoadFailed({
  id,
  failed,
  onLoaded,
}: {
  id: string;
  failed: { message: string };
  onLoaded(next: Loaded): void;
}) {
  return (
    <PageFrame title={PAGE_HEADS.connections.title} back={CONNECTION_BACK}>
      <LoadFailure
        message={`연결 상태를 읽지 못했어요. ${failed.message}`}
        onRetry={() => {
          onLoaded({ kind: "loading" });
          void fetchLoaded(id).then(onLoaded);
        }}
      />
    </PageFrame>
  );
}

/**
 * 연결 상태와 연결 방식, 마지막 확인 시각, 비서가 마지막으로 성공해 쓴 시각이다. 쓴 적이 없으면 마지막 사용 줄을 숨긴다. 칸 값은 비밀 여부와 상관없이 보이지 않는다(사용자 결정 2026-12-04).
 * `replaceableKeys` 는 단추가 대신 채우는 칸이다. 직접 입력한 연결에서 그 칸을 모두 비웠으면 연결 방식을 보이지 않는다.
 */
export function ConnectionSummary({
  fields,
  connection,
  replaceableKeys,
  byButton,
  method,
}: {
  fields: ConnectorField[];
  connection: ConnectorConnection;
  replaceableKeys: Set<string>;
  /** 단추로 연결한 연결이다. */
  byButton: boolean;
  /** 단추 연결을 선언한 플러그인의 연결 방식 표시다. 없으면 보이지 않는다. */
  method: string | null;
}) {
  const status = connection.status;
  // 단추가 대신하는 칸은 서비스 token 이라 앞부분이 남는 길이다. 앞부분이 없으면 넣지 않은 것이다.
  // 16자 미만 값을 받는 칸을 단추로 대신하게 하면 이 판단이 틀린다(앞부분 규칙은 SecretPrefix).
  // 선택 칸이라 등록은 됐어도 그 서비스 도구는 쓸 수 없으므로, 「직접 입력함」 을 보여 들어간 것처럼 읽히지 않게 한다.
  const replaceable = fields.filter((field) => replaceableKeys.has(field.key));
  const nothingEntered =
    !byButton &&
    replaceable.length > 0 &&
    replaceable.every(
      (field) =>
        field.secret &&
        !field.required &&
        !connection.secretPrefixes[field.key],
    );
  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-md bg-muted px-3 py-2 text-sm">
        <span>
          상태{" "}
          <ConnectionBadge status={status} data-testid="connection-status" />
        </span>
        {method && status !== "DISCONNECTED" && !nothingEntered ? (
          <span data-testid="connection-method">{method}</span>
        ) : null}
      </div>
      {connection.checkedAt ? (
        <p className="text-sm text-muted-foreground">
          마지막 확인: {formatChecked(connection.checkedAt)}
        </p>
      ) : null}
      {connection.lastUsedAt ? (
        <p
          className="text-sm text-muted-foreground"
          data-testid="connection-last-used"
        >
          마지막 사용: {formatChecked(connection.lastUsedAt)}
        </p>
      ) : null}
      <ManualReconnectNotice auth={safeAuth(connection.auth)} />
    </>
  );
}
