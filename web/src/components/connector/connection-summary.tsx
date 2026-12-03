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
 * 연결 상태와 저장된 칸 값, 연결 방식, 마지막 확인 시각이다. 비밀 칸은 앞부분만 보인다.
 * `replaceableKeys` 는 단추가 대신 채우는 칸이다. 단추로 연결했으면 값이 서비스 쪽에만 있어 보이지 않고,
 * 직접 입력한 연결에서 그 칸이 비었으면 「입력 안 함」 을 보인다.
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
  const hiddenKeys = byButton ? replaceableKeys : new Set<string>();
  // 단추가 대신하는 칸은 서비스 token 이라 앞부분이 남는 길이다. 앞부분이 없으면 넣지 않은 것이다.
  // 16자 미만 값을 받는 칸을 단추로 대신하게 하면 이 판단이 틀린다(앞부분 규칙은 SecretPrefix).
  // 선택 칸이라 등록은 됐어도 그 서비스 도구는 쓸 수 없으므로, 「직접 입력함」 만 보여 들어간 것처럼 읽히지 않게 한다.
  const unfilled = (field: ConnectorField) =>
    status !== "DISCONNECTED" &&
    field.secret &&
    !field.required &&
    replaceableKeys.has(field.key) &&
    !hiddenKeys.has(field.key) &&
    !connection.secretPrefixes[field.key];
  const replaceable = fields.filter((field) => replaceableKeys.has(field.key));
  const nothingEntered = replaceable.length > 0 && replaceable.every(unfilled);
  const shown = fields.flatMap((field) => {
    if (hiddenKeys.has(field.key)) return [];
    if (!field.secret) {
      const value = connection.values[field.key];
      return value ? [{ field, value }] : [];
    }
    const prefix = connection.secretPrefixes[field.key];
    if (prefix) return [{ field, value: prefix }];
    if (unfilled(field)) return [{ field, value: "입력 안 함" }];
    // 짧은 비밀은 앞부분이 없다. 필수 칸은 등록됐다면 반드시 값이 있으므로 입력된 사실만 알린다.
    // 그 밖의 선택 칸은 입력했는지 응답으로 알 수 없어 보이지 않는다.
    return status !== "DISCONNECTED" && field.required
      ? [{ field, value: "입력됨" }]
      : [];
  });
  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-md bg-muted px-3 py-2 text-sm">
        <span>
          상태{" "}
          <ConnectionBadge status={status} data-testid="connection-status" />
        </span>
        {shown.map(({ field, value }) => (
          <span
            key={field.key}
            className="break-all"
            data-testid={`connection-field-${field.key}`}
          >
            {field.label}: {value}
          </span>
        ))}
        {method && status !== "DISCONNECTED" && !nothingEntered ? (
          <span data-testid="connection-method">{method}</span>
        ) : null}
      </div>
      {connection.checkedAt ? (
        <p className="text-sm text-muted-foreground">
          마지막 확인: {formatChecked(connection.checkedAt)}
        </p>
      ) : null}
      <ManualReconnectNotice auth={safeAuth(connection.auth)} />
    </>
  );
}
