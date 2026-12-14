import { test } from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import { inspect, requiresAttention, summary } from "./check-sources.mjs";

test("소니의 두 출처를 각각 한 번 점검하고 미등록 출처는 조회하지 않는다", async () => {
  const manifest = JSON.parse(fs.readFileSync(new URL("../../backend/src/main/resources/catalog/earbuds.json", import.meta.url), "utf8"));
  const entry = manifest.find(item => item.id === "sony-wf-c710n-glass-blue");
  const titles = ["WF-C710N 무선 노이즈 캔슬링 이어폰 | 30시간 배터리 | 소니코리아", "펌웨어 업데이트 버전 1.0.5 | Sony KR"];
  const calls = [];
  const fetchPage = async url => {
    calls.push(url);
    const i = entry.facts.findIndex(item => item.evidence.sourceUrl === url);
    return new Response(`<title>${titles[i]}</title><p>${entry.facts[i].evidence.quote}</p>`);
  };
  const result = await inspect([entry], fetchPage, new Date("2026-11-13T12:00:00Z"));
  assert.equal(calls.length, 2);
  assert.equal(new Set(calls).size, 2);
  assert.deepEqual(result.map(item => [item.observation, item.titleCheck]), [["QUOTE_PRESENT", "MATCH"], ["QUOTE_PRESENT", "MATCH"]]);
  const unknown = structuredClone(entry);
  unknown.facts[1].evidence.sourceUrl = "https://unapproved.example/spec";
  calls.length = 0;
  const partial = await inspect([unknown], fetchPage, new Date("2026-11-13T12:00:00Z"));
  assert.equal(calls.length, 1);
  assert.equal(partial.filter(item => item.observation === "UNSUPPORTED_SOURCE").length, 1);
});

test("점검 대상에 등록되지 않은 활성 상품 사양은 누락하지 않고 미지원으로 보고한다", async () => {
  const item = { id: "new-product", active: true, facts: [{ cycle: "HARDWARE", evidence: {
    name: "ANC", sourceUrl: "https://example.com/product", quote: "ANC", fetchedAt: "2026-10-01T00:00:00Z" } }] };
  const rows = await inspect([item], () => { throw new Error("승인되지 않은 출처 요청"); });
  assert.equal(rows.length, 1);
  assert.equal(rows[0].observation, "UNSUPPORTED_SOURCE");
});

const source = "https://www.qcy.com/products/qcy-t13-anc";
test("Liberty 5는 확인한 두 제목만 허용하고 문구 누락은 계속 보고한다", async () => {
  const entries = JSON.parse(fs.readFileSync(new URL("../../backend/src/main/resources/catalog/earbuds.json", import.meta.url), "utf8"));
  const product = entries.find(e => e.id === "anker-liberty5-a3957");
  const before = JSON.stringify(product);
  for (const suffix of ["Dolby 3D Audio", "Dolby Audio", "Dolby Other"]) {
    let calls = 0;
    const rows = await inspect([product], async () => { calls++; return new Response(`<title>soundcore Liberty 5 | Noise-Cancelling Earbuds with ${suffix}</title>` + product.facts.map(f=>f.evidence.quote).join(" ")); }, new Date("2026-11-14T00:00:00Z"));
    assert.equal(calls, 1);
    assert.ok(rows.every(r => r.titleCheck === (suffix === "Dolby Other" ? "MISMATCH" : "MATCH")));
  }
  const missing = await inspect([product], async () => new Response("<title>soundcore Liberty 5 | Noise-Cancelling Earbuds with Dolby Audio</title>"));
  assert.ok(missing.every(r=>r.observation === "QUOTE_MISSING"));
  assert.equal(JSON.stringify(product), before);
});

test("불일치 제목은 길이를 제한하고 summary에서 코드로 표시한다", async () => {
  const product = { id:"qcy-t13-pro",active:true,facts:[{cycle:"HARDWARE",evidence:{name:"ANC",sourceUrl:"https://www.qcy.com/products/qcy-t13-pro",quote:"ANC",fetchedAt:"2026-11-01T00:00:00Z"}}] };
  const rows=await inspect([product],async()=>new Response("<title>Other `title` & [link]</title>ANC"));
  assert.equal(rows[0].observedTitle,"Other `title` & [link]");
  assert.ok(summary(rows).includes("\\u0060title\\u0060"));
  assert.ok(summary(rows).includes("\\u0026"));
  const large=await inspect([product],async()=>new Response("<title>"+"x".repeat(501)+"</title>ANC"));
  assert.equal(large[0].observedTitle,null);
  assert.equal(large[0].titleCheck,"MISMATCH");
});
const entry = { id: "qcy-t13-anc", active: true, facts: [
  { cycle: "SOFTWARE", evidence: { name: "호환성", sourceUrl: source, quote: "Compatible system: iOS/Android", fetchedAt: "2026-10-01T00:00:00Z" } },
  { cycle: "HARDWARE", evidence: { name: "ANC 지원", sourceUrl: source, quote: "Active Noise Cancellation", fetchedAt: "2026-10-01T00:00:00Z" } },
] };
test("출처를 제품당 한 번 조회하고 일치와 점검 기한을 별도로 기록한다", async () => {
  let calls = 0;
  const rows = await inspect([entry], async url => { calls++; assert.equal(url, source); return new Response("<p>Compatible system: iOS/Android</p>"); }, new Date("2026-11-01T00:00:00Z"));
  assert.equal(calls, 1);
  assert.deepEqual(rows.map(row => [row.observation, row.due]), [["QUOTE_PRESENT", true], ["QUOTE_MISSING", false]]);
  assert.match(summary(rows), /정확성의 검증이 아닙니다/);
});
test("소프트웨어 기한 7일 전부터 점검 필요로 보고한다", async () => {
  const rows = await inspect([entry], async () => new Response("Compatible system: iOS/Android"), new Date("2026-10-24T00:00:00Z"));
  assert.equal(rows[0].due, false);
  assert.equal(rows[0].dueSoon, true);
  assert.equal(rows[1].dueSoon, false);
});
test("차단·리다이렉트·전송 실패는 모두 미확인으로 기록한다", async () => {
  for (const fn of [async () => new Response("", { status: 302 }), async () => { throw Error("network"); }]) {
    assert.deepEqual((await inspect([entry], fn)).map(row => row.observation), ["UNAVAILABLE", "UNAVAILABLE"]);
  }
});
test("비활성 제품과 등록되지 않은 출처를 자동 요청하지 않는다", async () => {
  let called = 0;
  const fetcher = url => { called++; assert.equal(url, source); return Promise.resolve(new Response("")); };
  assert.deepEqual(await inspect([{ ...entry, active: false }], fetcher), []);
  const rows = await inspect([{ ...entry, facts: [{ ...entry.facts[0], evidence: { ...entry.facts[0].evidence, sourceUrl: "https://example.com/" } }] }], fetcher);
  assert.equal(rows[0].observation, "UNSUPPORTED_SOURCE");
  assert.equal(called, 0);
});

test("Apple의 승인된 사양 페이지도 점검하며 확인 시각을 변경하지 않는다", async () => {
  const apple = { id: "apple-airpods-pro-3", active: true, facts: [{ cycle: "HARDWARE", evidence: { name: "ANC 지원", sourceUrl: "https://www.apple.com/kr/airpods-pro/specs/", quote: "액티브 노이즈 캔슬링", fetchedAt: "2026-10-28T00:00:00Z" } }] };
  const before = JSON.stringify(apple);
  const rows = await inspect([apple], async url => { assert.equal(url, apple.facts[0].evidence.sourceUrl); return new Response("액티브 노이즈 캔슬링"); });
  assert.equal(rows[0].observation, "QUOTE_PRESENT");
  assert.equal(JSON.stringify(apple), before);
});

test("문구가 있어도 제목 누락·다른 모델·복수 제목은 점검 대상으로 표시한다", async () => {
  const product = { id: "qcy-t13-pro", active: true, facts: [{ cycle: "HARDWARE", evidence: {
    name: "ANC 지원", sourceUrl: "https://www.qcy.com/products/qcy-t13-pro", quote: "50dB Adaptive ANC", fetchedAt: "2026-10-01T00:00:00Z" } }] };
  const inspectHtml = html => inspect([product], async () => new Response(html), new Date("2026-10-02T00:00:00Z"));
  const good = "<title>QCY T13 Pro &ndash; QCY Official</title><p>50dB Adaptive ANC</p>";
  const valid = await inspectHtml(good);
  assert.equal(valid[0].titleCheck, "MATCH");
  assert.equal(requiresAttention(valid), false);
  for (const html of [good.replace("T13 Pro", "T13 ANC"), good.replace(/<title>.*?<\/title>/, ""), good + "<title>다른 제품</title>"]) {
    const rows = await inspectHtml(html);
    assert.equal(rows[0].observation, "QUOTE_PRESENT");
    assert.equal(rows[0].titleCheck, "MISMATCH");
    assert.equal(requiresAttention(rows), true);
  }
});

test("Samsung 모델 고정 출처에서 두 사양을 한 번 점검하고 시각을 연장하지 않는다",async()=>{
 const fs=await import("node:fs");const entry=JSON.parse(fs.readFileSync(new URL("../../backend/src/main/resources/catalog/earbuds.json",import.meta.url),"utf8")).find(e=>e.id==="samsung-galaxy-buds4-white");const before=JSON.stringify(entry);let calls=0;
 const rows=await inspect([entry],async()=>{calls++;return new Response("<title>갤럭시 버즈4 (화이트) | SM-R540NZWAKOO | Samsung 대한민국</title>"+entry.facts.map(f=>f.evidence.quote).join(" "));},new Date("2026-11-13T14:00:00Z"));
 assert.equal(calls,1);assert.equal(rows.length,2);assert.ok(rows.every(r=>r.observation==="QUOTE_PRESENT"&&r.titleCheck==="MATCH"));assert.equal(JSON.stringify(entry),before);
 const embedded="<title>갤럭시 버즈4 (화이트) | SM-R540NZWAKOO | Samsung 대한민국</title><script>var popup=\"<html><head><title>웹 접근성 품질인증서 | 삼성전자</title></head></html>\";</script><!-- <title>주석</title> -->"+entry.facts.map(f=>f.evidence.quote).join(" ");
 const popupRows=await inspect([entry],async()=>new Response(embedded));
 assert.ok(popupRows.every(r=>r.titleCheck==="MATCH"));
 const duplicate=await inspect([entry],async()=>new Response(embedded+"<title>실제 두 번째 제목</title>"));
 assert.ok(duplicate.every(r=>r.titleCheck==="MISMATCH"));
});

test("JBL 제조사 출처에서 두 사양을 한 번 조회하고 확인 시각은 보존한다", async () => {
  const fs = await import("node:fs");
  const entry = JSON.parse(fs.readFileSync(new URL("../../backend/src/main/resources/catalog/earbuds.json",import.meta.url),"utf8")).find(e=>e.id==="jbl-tune-beam2-black");
  const before=JSON.stringify(entry);let calls=0;
  const results=await inspect([entry],async ()=>{calls++;return new Response("<title>JBL Tune Beam 2 | 트루 와이어리스 노이즈 캔슬링 이어버드</title>"+entry.facts.map(f=>f.evidence.quote).join(" "));},new Date("2026-11-13T13:00:00Z"));
  assert.equal(calls,1);assert.equal(results.length,2);
  assert.ok(results.every(r=>r.observation==="QUOTE_PRESENT"&&r.titleCheck==="MATCH"));assert.equal(JSON.stringify(entry),before);
});

const t13 = (fetchedAt = "2026-10-01T00:00:00Z", cycle = "SOFTWARE") => ({ id: "qcy-t13-anc", active: true, facts: [
  { cycle, evidence: { name: "ANC 지원", sourceUrl: source, quote: "Active Noise Cancellation", fetchedAt } }] });
const okTitle = "<title>QCY T13 ANC True Wireless Earbuds, 30H Playtime – QCY Official</title>";

test("승인된 URL만 redirect를 따르지 않고 시간 제한을 걸어 요청한다", async () => {
  const calls = [];
  await inspect([t13()], async (url, options) => { calls.push({ url, options }); return new Response(okTitle); }, new Date("2026-10-02T00:00:00Z"));
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, source);
  assert.equal(calls[0].options.redirect, "manual");
  assert.ok(calls[0].options.signal instanceof AbortSignal);
});

test("실패 원인은 HTTP 상태·크기 초과·그 밖의 오류로만 구분하고 응답 원문을 남기지 않는다", async () => {
  const now = new Date("2026-10-02T00:00:00Z");
  const failureOf = async fetchPage => {
    const [row] = await inspect([t13()], fetchPage, now);
    assert.equal(row.observation, "UNAVAILABLE");
    assert.equal(row.titleCheck, "UNAVAILABLE");
    return row.failure;
  };
  assert.equal(await failureOf(async () => new Response("", { status: 302, headers: { location: "https://evil.example/" } })), "HTTP_302");
  assert.equal(await failureOf(async () => new Response("blocked", { status: 403 })), "HTTP_403");
  assert.equal(await failureOf(async () => { throw new Error("getaddrinfo ENOTFOUND secret-host.internal"); }), "NETWORK_OR_TIMEOUT");
  assert.equal(await failureOf(async () => new Response("x", { headers: { "content-length": "2000001" } })), "TOO_LARGE");
  // content-length를 속이거나 생략해도 실제로 읽은 크기로 제한한다.
  let cancelled = false;
  const stream = new ReadableStream({
    pull(controller) { controller.enqueue(new Uint8Array(500_000)); },
    cancel() { cancelled = true; },
  });
  assert.equal(await failureOf(async () => new Response(stream)), "TOO_LARGE");
  assert.equal(cancelled, true, "초과하면 남은 응답을 읽지 않고 취소한다");
  const exact = new Uint8Array(2_000_000).fill(32);
  const [row] = await inspect([t13()], async () => new Response(exact), now);
  assert.equal(row.failure, null, "정확히 2,000,000 byte는 허용한다");
  assert.equal(row.observation, "QUOTE_MISSING");
});

test("점검 기한과 7일 전 경고는 경계 시각을 포함한다", async () => {
  const rows = async (now, cycle = "SOFTWARE") => (await inspect([t13("2026-10-01T00:00:00Z", cycle)], async () => new Response(okTitle), new Date(now)))[0];
  const dueAt = "2026-10-31T00:00:00.000Z";
  assert.equal((await rows(dueAt)).dueAt, dueAt);
  assert.equal((await rows(dueAt)).due, true);
  assert.equal((await rows("2026-10-30T23:59:59.999Z")).due, false);
  assert.equal((await rows("2026-10-24T00:00:00.000Z")).dueSoon, true);
  assert.equal((await rows("2026-10-23T23:59:59.999Z")).dueSoon, false);
  const hardware = await rows("2026-12-30T00:00:00.000Z", "HARDWARE");
  assert.equal(hardware.dueAt, "2026-12-30T00:00:00.000Z");
  assert.equal(hardware.due, true);
  assert.equal((await rows("2026-12-29T23:59:59.999Z", "HARDWARE")).due, false);
});

test("문구 비교는 태그·공백·HTML entity·대소문자 차이를 무시한다", async () => {
  const html = `${okTitle}<p>ACTIVE&nbsp;noise <b>Cancellation</b></p>`;
  const [row] = await inspect([t13()], async () => new Response(html), new Date("2026-10-02T00:00:00Z"));
  assert.equal(row.observation, "QUOTE_PRESENT");
  assert.equal(row.titleCheck, "MATCH");
  const product = { ...t13(), facts: [{ ...t13().facts[0], evidence: { ...t13().facts[0].evidence, quote: "iOS & Android" } }] };
  assert.equal((await inspect([product], async () => new Response("<p>iOS &amp; Android</p>")))[0].observation, "QUOTE_PRESENT");
  const control = await inspect([t13()], async () => new Response("<title>QCY\u0007 T13</title>"));
  assert.equal(control[0].observedTitle, null, "제어 문자가 섞인 제목은 관측값으로 쓰지 않는다");
  assert.equal(control[0].titleCheck, "MISMATCH");
});

test("summary와 주의 판정은 기한·실패·제목 상태를 모두 드러낸다", () => {
  assert.match(summary([]), /점검할 등록 사양이 없습니다\./);
  const base = { productId: "p", field: "f", source: "https://x", dueAt: "2026-10-31T00:00:00.000Z", due: false, dueSoon: false,
    observation: "QUOTE_PRESENT", titleCheck: "MATCH", observedTitle: "t", failure: null };
  assert.equal(requiresAttention([base]), false);
  assert.equal(requiresAttention([]), false);
  for (const change of [{ dueSoon: true }, { observation: "UNSUPPORTED_SOURCE" }, { observation: "UNAVAILABLE" }, { titleCheck: "UNAVAILABLE" }]) {
    assert.equal(requiresAttention([base, { ...base, ...change }]), true, JSON.stringify(change));
  }
  const text = summary([{ ...base, due: true, dueSoon: true }, { ...base, dueSoon: true }, { ...base, observation: "UNAVAILABLE", failure: "HTTP_403" },
    { ...base, titleCheck: "MISMATCH", observedTitle: null }]);
  const lines = text.split("\n").filter(line => line.startsWith("- "));
  assert.equal(lines.length, 4, "관측 제목이 없는 불일치에는 관측 제목 줄을 만들지 않는다");
  assert.match(lines[0], /점검 기한 2026-10-31T00:00:00\.000Z \(점검 기한 초과\) · https:\/\/x$/);
  assert.match(lines[1], /\(7일 이내 점검 필요\)/);
  assert.match(lines[2], /^- p \/ f: UNAVAILABLE \(HTTP_403\), 제목 MATCH/);
});
