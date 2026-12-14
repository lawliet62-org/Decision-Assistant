import { sourceKindOf, sourceKindTitle, type SourceKind as Kind } from "./source-kind";

export function SourceLink({ url, kind, label }: { url?: string | null; kind?: Kind | null; label?: string }) {
  if (!url) return null;
  const type = kind ?? sourceKindOf(url);
  const title = sourceKindTitle(type);
  return <a href={url} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-xs font-normal text-emerald-800">
    <svg viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" aria-hidden="true">
      {type === "VIDEO" ? <><rect x="2" y="4" width="16" height="12" rx="3" /><path d="m8 7 5 3-5 3Z" /></> : type === "OFFICIAL_STORE" ? <><path d="m2 7 2-4h12l2 4M3 7h14v10H3Z" /><path d="M8 17v-6h4v6" /></> : <><rect x="4" y="2" width="12" height="16" rx="2" /><path d="M7 7h6M7 10h6M7 13h4" /></>}
    </svg>{label ?? `${title} 보기`} ↗
  </a>;
}
