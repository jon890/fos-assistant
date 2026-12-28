"use client";

import { Fragment, useEffect, useState, type FormEvent } from "react";
import { cn } from "cn";
import { DeleteBrowserDialog } from "@/components/browser/delete-browser-dialog";
import { describeFailure } from "@/components/error-message";
import {
  SETTINGS_BUTTON,
  SETTINGS_CARD,
} from "@/components/settings/settings-style";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { NativeSelect } from "@/components/ui/native-select";
import { Notice } from "@/components/ui/notice";
import { Switch } from "@/components/ui/switch";
import { formatWhen } from "@/lib/format";
import {
  IDENTITY_FIELDS,
  deleteMyIdentity,
  fetchMyIdentity,
  hiddenSavedLabels,
  identityPatch,
  saveMyIdentity,
  setMyIdentityEnabled,
  type MyIdentity,
} from "@/lib/my-identity";

const SEND_FAILED = "요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.";
const MESSAGES = {
  VALIDATION_FAILED:
    "저장하지 못했어요. 생년월일은 여덟 자리, 휴대폰 번호는 01로 시작하는 번호로 적어 주세요.",
  MEMORY_ENCRYPTION_UNAVAILABLE:
    "지금은 본인 정보를 저장하거나 열 수 없어요. 계속되면 지우고 다시 저장해 주세요.",
};

/**
 * 설정의 「내 프로필」 에 두는 본인 정보 카드다(chat-service-connection design 의 「PR9 본인 정보 한 벌과 인증 요청」). 한 벌을 모든 사이트의 본인 확인에
 * 쓴다. 이름, 휴대폰 뒤 네 자리, 인증 앱만 보이고 나머지는 저장됐다는 것만 알린다.
 */
export function MyIdentityCard() {
  const [identity, setIdentity] = useState<MyIdentity | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [editing, setEditing] = useState(false);
  const [deleting, setDeleting] = useState(false);

  useEffect(() => {
    let cancelled = false;
    fetchMyIdentity()
      .then(async (response) => {
        if (!response.ok) throw new Error("identity");
        const loaded = (await response.json()) as MyIdentity;
        if (!cancelled) setIdentity(loaded);
      })
      .catch(() => {
        if (!cancelled)
          setError("본인 정보를 읽지 못했어요. 잠시 뒤 다시 열어 주세요.");
      });
    return () => {
      cancelled = true;
    };
  }, []);

  /** 바꾼 결과를 돌려받아 카드를 다시 그린다. 됐으면 참이다. */
  async function change(
    request: () => Promise<Response>,
    done: string | null,
  ): Promise<boolean> {
    if (busy) return false;
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      const response = await request();
      if (!response.ok) {
        setError(await describeFailure(response, MESSAGES));
        return false;
      }
      setIdentity((await response.json()) as MyIdentity);
      setMessage(done);
      return true;
    } catch {
      setError(SEND_FAILED);
      return false;
    } finally {
      setBusy(false);
    }
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const patch = identityPatch(new FormData(event.currentTarget));
    if (Object.keys(patch).length === 0) {
      setError("고칠 칸을 하나 이상 적어 주세요.");
      return;
    }
    if (await change(() => saveMyIdentity(patch), "저장했어요"))
      setEditing(false);
  }

  const hasValues = identity !== null && identity.savedAt !== null;
  return (
    <section
      aria-labelledby="my-identity-heading"
      className={cn("mt-4", SETTINGS_CARD)}
    >
      <h2 id="my-identity-heading" className="font-semibold">
        본인 정보
      </h2>
      <p className="mt-1 mb-3 text-sm text-muted-foreground">
        본인 확인이 필요한 사이트에서 비서가 대신 넣고 인증을 요청해요. 암호화해
        보관하고, 인증 앱에서 승인하는 일은 직접 해요. 주민등록번호 뒷자리는
        저장하지 않고 필요할 때마다 물어요.
      </p>
      {error ? (
        <Notice variant="error" role="alert" className="mb-3">
          {error}
        </Notice>
      ) : null}
      {identity === null ? (
        error ? null : (
          <p className="text-sm text-muted-foreground">
            본인 정보를 불러오는 중이에요.
          </p>
        )
      ) : (
        <div className="flex flex-col gap-3">
          {identity.available ? null : (
            <Notice variant="warning">
              지금은 저장한 본인 정보를 쓰지 않아요.
            </Notice>
          )}
          {hasValues ? (
            <SavedValues identity={identity} />
          ) : (
            <p className="text-sm">
              아직 저장한 본인 정보가 없어요. 본인 확인을 처음 할 때 대화에서
              물어보고 저장해요.
            </p>
          )}
          <div className="flex items-center justify-between gap-4">
            <Label htmlFor="my-identity-enabled">저장과 자동 요청</Label>
            <Switch
              id="my-identity-enabled"
              aria-label="본인 정보 저장과 자동 요청"
              checked={identity.enabled}
              disabled={busy}
              onCheckedChange={(enabled) =>
                void change(() => setMyIdentityEnabled(enabled), null)
              }
            />
          </div>
          {editing ? (
            <IdentityForm
              identity={identity}
              busy={busy}
              onSubmit={(event) => void save(event)}
              onCancel={() => {
                setEditing(false);
                setError(null);
              }}
            />
          ) : (
            <div className="flex flex-wrap items-center gap-x-2 gap-y-3">
              <Button
                type="button"
                className={SETTINGS_BUTTON}
                disabled={busy || !identity.available}
                onClick={() => {
                  setEditing(true);
                  setMessage(null);
                }}
              >
                {hasValues ? "고치기" : "직접 넣기"}
              </Button>
              {hasValues ? (
                <Button
                  type="button"
                  variant="outline"
                  className={SETTINGS_BUTTON}
                  disabled={busy}
                  onClick={() => setDeleting(true)}
                >
                  지우기
                </Button>
              ) : null}
              {message ? (
                <span role="status" className="text-sm text-muted-foreground">
                  {message}
                </span>
              ) : null}
            </div>
          )}
        </div>
      )}
      {deleting ? (
        <DeleteBrowserDialog
          title="본인 정보를 지울까요?"
          description="저장한 본인 정보를 모두 지워요. 다음에 본인 확인을 할 때 다시 물어봐요. 사이트의 로그인은 그대로예요."
          busy={busy}
          onCancel={() => setDeleting(false)}
          onConfirm={() =>
            void change(deleteMyIdentity, "지웠어요").then(() =>
              setDeleting(false),
            )
          }
        />
      ) : null}
    </section>
  );
}

/** 저장한 값 가운데 보이는 칸이다. 값이 없는 칸은 이름표까지 그리지 않는다(ui-redesign 스펙 REQ10). */
function SavedValues({ identity }: { identity: MyIdentity }) {
  const rows = [
    ["이름", identity.name],
    ["휴대폰", identity.phoneLast4 && `뒤 네 자리 ${identity.phoneLast4}`],
    ["인증 앱", identity.app],
    ["함께 저장됨", hiddenSavedLabels(identity).join(", ")],
    [
      "마지막으로 쓴 때",
      identity.lastUsedAt && formatWhen(identity.lastUsedAt),
    ],
  ] as const;
  return (
    <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm">
      {rows.map(([label, value]) =>
        value ? (
          <Fragment key={label}>
            <dt className="text-muted-foreground">{label}</dt>
            <dd className="min-w-0 break-words">{value}</dd>
          </Fragment>
        ) : null,
      )}
    </dl>
  );
}

/** 적은 칸만 바꾸는 양식이다. 저장한 값을 채워 두지 않고, 값을 React 상태에 두지 않는다. */
function IdentityForm({
  identity,
  busy,
  onSubmit,
  onCancel,
}: {
  identity: MyIdentity;
  busy: boolean;
  onSubmit(event: FormEvent<HTMLFormElement>): void;
  onCancel(): void;
}) {
  return (
    <form
      onSubmit={onSubmit}
      autoComplete="off"
      className="flex flex-col gap-3"
    >
      <p className="text-sm text-muted-foreground">
        바꿀 칸만 적어요. 비워 둔 칸은 그대로 남아요.
      </p>
      <div className="grid gap-3 sm:grid-cols-2">
        {IDENTITY_FIELDS.map((field) => {
          const id = `my-identity-${field.name}`;
          const saved = identity.saved.includes(field.kind);
          return (
            <div key={field.name} className="flex flex-col gap-1.5">
              <Label htmlFor={id}>{field.label}</Label>
              {"options" in field ? (
                <NativeSelect
                  id={id}
                  name={field.name}
                  disabled={busy}
                  defaultValue=""
                >
                  <option value="">{saved ? "그대로 두기" : "고르기"}</option>
                  {field.options.map((option) => (
                    <option key={option.value} value={option.value}>
                      {option.label}
                    </option>
                  ))}
                </NativeSelect>
              ) : (
                <Input
                  id={id}
                  name={field.name}
                  disabled={busy}
                  inputMode={"numeric" in field ? "numeric" : undefined}
                  placeholder={
                    saved
                      ? "저장돼 있어요"
                      : "placeholder" in field
                        ? field.placeholder
                        : undefined
                  }
                />
              )}
            </div>
          );
        })}
      </div>
      <div className="flex flex-wrap gap-2">
        <Button type="submit" className={SETTINGS_BUTTON} disabled={busy}>
          {busy ? "저장하는 중" : "저장"}
        </Button>
        <Button
          type="button"
          variant="outline"
          className={SETTINGS_BUTTON}
          disabled={busy}
          onClick={onCancel}
        >
          취소
        </Button>
      </div>
    </form>
  );
}
