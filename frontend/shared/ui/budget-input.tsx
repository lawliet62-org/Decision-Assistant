"use client";

import { useId } from "react";
import { adjustBudget, budgetAmount, budgetSummary, canDecreaseBudget, canIncreaseBudget, parseBudgetText, toggleBudgetLimit } from "./budget";

const button = "min-h-11 min-w-11 rounded-xl border border-zinc-300 bg-white px-2 text-sm hover:bg-zinc-50 focus-visible:outline-2 focus-visible:outline-emerald-700 disabled:opacity-40";

export function BudgetInput({ label, value: given, onChange }: {
  label: string; value?: number | null; onChange: (value?: number) => void;
}) {
  const id = useId();
  // API는 예산이 없는 조건을 생략하지 않고 null로 보낸다. null도 "제한 없음"으로 다룬다.
  const value = given ?? undefined;
  const amount = budgetAmount(value);
  const adjust = (delta: number) => onChange(adjustBudget(value, delta));

  return <fieldset className="min-w-0 space-y-2">
    <legend className="mb-2 text-sm font-semibold">{label} · 만원</legend>
    <div className="flex items-center gap-1">
      {[-5, -1].map(delta => <button key={delta} type="button" className={button} aria-label={`${-delta}만원 줄이기`} disabled={!canDecreaseBudget(value)} onClick={() => adjust(delta)}>−{-delta}</button>)}
      <input id={id} aria-label={label} aria-describedby={`${id}-hint`} type="text" inputMode="numeric" pattern="[0-9]*" placeholder="제한 없음" value={amount ?? ""}
        onChange={event => {
          const parsed = parseBudgetText(event.target.value);
          if (parsed.accepted) onChange(parsed.value);
        }}
        className="min-h-11 min-w-0 w-full rounded-xl border border-zinc-300 bg-white px-2 text-center text-base focus-visible:outline-2 focus-visible:outline-emerald-700" />
      {[1, 5].map(delta => <button key={delta} type="button" className={button} aria-label={`${delta}만원 늘리기`} disabled={!canIncreaseBudget(value)} onClick={() => adjust(delta)}>+{delta}</button>)}
    </div>
    <div id={`${id}-hint`} className="text-xs text-zinc-600">
      <p>{budgetSummary(value)}</p>
      <p>1~10,000만원 · 정수 입력 · 빈칸은 제한 없음</p>
    </div>
    <button type="button" className="text-xs text-zinc-600 underline underline-offset-2" onClick={() => onChange(toggleBudgetLimit(value))}>{value === undefined ? "5만원부터 설정" : "제한 없음으로 변경"}</button>
  </fieldset>;
}
