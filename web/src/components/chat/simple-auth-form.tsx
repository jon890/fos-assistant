"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import {
  simpleAuthAppName,
  simpleAuthFieldName,
  simpleAuthKeepText,
  type SimpleAuthField,
} from "@/lib/handoff-simple-auth";
import { withRo } from "@/lib/handoff-login";
import { cn } from "@/lib/utils";
import { BRAND_BUTTON, LoginInput } from "./login-card-parts";
import type { useSimpleAuthCard } from "./use-simple-auth-card";

/** 앱 고르기와 화면이 묻는 칸, 「인증 요청」 이다. 대화에서 말한 앱이 있으면 그 이름만 보이고 「바꾸기」 로 선택지를 편다. 저장한 본인 정보로 채울 칸은 서버가 빼고 보낸다. */
export function SimpleAuthForm({
  handoffId,
  auth,
}: {
  handoffId: string;
  auth: ReturnType<typeof useSimpleAuthCard>;
}) {
  const { state, values, setValues, sending } = auth;
  const [changing, setChanging] = useState(false);
  if (!state) return null;
  const set = (key: string, value: string) =>
    setValues((current) => ({ ...current, [key]: value }));
  const said = state.app;
  const picking = state.apps.length > 0 && (said === null || changing);
  const asked =
    (state.apps.length > 0 && said === null) || state.fields.length > 0;
  return (
    <form
      className="space-y-3"
      onSubmit={(event) => {
        event.preventDefault();
        void auth.submit();
      }}
    >
      {auth.asked ? (
        <p
          data-testid="simple-auth-again"
          className="rounded-xl bg-muted px-3 py-2.5 text-sm text-foreground-soft"
        >
          화면이 정보를 다시 물어요. 칸을 확인하고 다시 요청해 주세요.
        </p>
      ) : null}
      {state.saved ? (
        <p
          data-testid="simple-auth-saved"
          className="rounded-xl bg-muted px-3 py-2.5 text-sm text-foreground-soft"
        >
          {asked
            ? "저장한 본인 정보로 나머지 칸을 채워요. 빠진 것만 넣어 주세요."
            : "저장한 본인 정보로 인증을 요청해요."}
        </p>
      ) : null}
      {said !== null && !picking ? (
        <div
          data-testid="simple-auth-said-app"
          className="flex items-center justify-between gap-2 rounded-xl bg-muted py-1 pr-1 pl-3"
        >
          <p className="text-sm text-foreground-soft">
            {withRo(simpleAuthAppName(said))} 요청해요
          </p>
          {state.apps.length > 1 ? (
            <Button
              type="button"
              variant="ghost"
              className="h-11"
              disabled={sending}
              aria-label="인증 앱 바꾸기"
              onClick={() => setChanging(true)}
            >
              바꾸기
            </Button>
          ) : null}
        </div>
      ) : null}
      {picking ? (
        <fieldset className="space-y-1.5">
          <legend className="text-sm font-semibold text-foreground-soft">
            인증 앱
          </legend>
          <div className="flex flex-wrap gap-2">
            {state.apps.map((app) => {
              const chosen =
                values.app === undefined
                  ? app.name === said
                  : values.app === app.id;
              return (
                <label
                  key={app.id}
                  className={cn(
                    "flex h-11 cursor-pointer items-center rounded-xl border px-4 text-base has-focus-visible:ring-3 has-focus-visible:ring-ring/50",
                    chosen
                      ? "border-(--mark) bg-(--mark-band) text-(--mark-band-fg)"
                      : "border-input bg-background",
                    sending && "cursor-not-allowed opacity-50",
                  )}
                >
                  <input
                    type="radio"
                    name={`${handoffId}-app`}
                    className="sr-only"
                    checked={chosen}
                    disabled={sending}
                    onChange={() => set("app", app.id)}
                  />
                  {app.name}
                </label>
              );
            })}
          </div>
        </fieldset>
      ) : null}
      {state.fields.map((field) => (
        <div key={field.kind} className="space-y-1.5">
          <Label
            htmlFor={`${handoffId}-${field.kind}`}
            className="text-sm font-semibold text-foreground-soft"
          >
            {simpleAuthFieldName(field)}
          </Label>
          <FieldInput
            id={`${handoffId}-${field.kind}`}
            field={field}
            value={values[field.kind] ?? ""}
            disabled={sending}
            onChange={(value) => set(field.kind, value)}
          />
        </div>
      ))}
      {state.fields.length > 0 ? (
        <p
          data-testid="simple-auth-keep"
          className="text-xs text-muted-foreground"
        >
          {simpleAuthKeepText(state, values)}
        </p>
      ) : null}
      {sending ? (
        // 단추의 도는 표시는 화면 읽기가 알리지 않으므로 보내는 중을 따로 알린다
        <p className="sr-only" role="status">
          인증을 요청하는 중이에요
        </p>
      ) : null}
      <Button
        type="submit"
        className={BRAND_BUTTON}
        disabled={!auth.ready || sending}
        loading={sending}
        loadingText="인증을 요청하는 중이에요"
      >
        인증 요청
      </Button>
    </form>
  );
}

const FIELD_INPUT: Record<
  SimpleAuthField["kind"],
  { autoComplete: string; inputMode?: "numeric" | "tel" }
> = {
  name: { autoComplete: "name" },
  birth: { autoComplete: "bday", inputMode: "numeric" },
  gender_digit: { autoComplete: "off", inputMode: "numeric" },
  // 브라우저가 비밀번호로 저장하자고 제안하지 않게 한다
  rrn_back: { autoComplete: "new-password", inputMode: "numeric" },
  phone: { autoComplete: "tel", inputMode: "tel" },
  carrier: { autoComplete: "off" },
};

/** 칸 하나다. 선택지가 있으면 고르는 칸, 가릴 칸이면 비밀번호 칸처럼 가린 칸이다. */
function FieldInput({
  id,
  field,
  value,
  disabled,
  onChange,
}: {
  id: string;
  field: SimpleAuthField;
  value: string;
  disabled: boolean;
  onChange: (value: string) => void;
}) {
  if (field.options.length > 0)
    return (
      <select
        id={id}
        value={value}
        disabled={disabled}
        onChange={(event) => onChange(event.target.value)}
        className="h-13 w-full rounded-xl border border-input bg-background px-4 text-base outline-none focus-visible:ring-3 focus-visible:ring-ring/50 disabled:opacity-50"
      >
        <option value="">고르기</option>
        {field.options.map((option) => (
          <option key={option} value={option}>
            {option}
          </option>
        ))}
      </select>
    );
  const input = FIELD_INPUT[field.kind];
  return (
    <LoginInput
      id={id}
      type={field.secret ? "password" : "text"}
      value={value}
      disabled={disabled}
      autoComplete={field.secret ? "new-password" : input.autoComplete}
      inputMode={input.inputMode}
      spellCheck={false}
      onChange={(event) => onChange(event.target.value)}
    />
  );
}
