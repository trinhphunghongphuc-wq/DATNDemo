import "./AdminAnalyticsPage.css";
import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { RefreshCw, Upload } from "lucide-react";
import axiosClient from "../../api/axiosClient";
import { groupRuns, readProof } from "./analytics";

const labels = ["Full on-chain", "Hash mỗi record", "Merkle batching"];
const colors = ["#ffb76b", "#75a7ff", "#46dfbc"];
const card = "min-w-0 rounded-2xl border border-slate-800 bg-[#111827] p-4 sm:p-5";
const input = "rounded-lg border border-slate-700 bg-[#0b1020] px-3 py-2 text-sm text-white";
const button = "inline-flex items-center justify-center gap-2 rounded-lg border border-slate-600 px-3 py-2 text-sm text-slate-100 hover:border-blue-400";
const muted = "mt-1 text-sm text-slate-400";
const number = (x, digits = 0) => x.toLocaleString("vi-VN", { maximumFractionDigits: digits });
const usd = x => x.toLocaleString("en-US", { style: "currency", currency: "USD", maximumFractionDigits: 6 });

function Lines({ rows, names, selected, onSelect, unit, log }) {
  const values = rows.flatMap(row => row.values);
  const scale = log && Math.min(...values) > 0;
  const low = scale ? Math.floor(Math.log10(Math.min(...values))) : 0;
  const high = scale ? Math.max(low + 1, Math.ceil(Math.log10(Math.max(...values)))) : Math.max(...values, 0.000001);
  const ticks = scale ? high - low : 4;
  const width = Math.max(620, rows.length * 62 + 100);
  const x = i => rows.length === 1 ? width / 2 : 90 + i * (width - 126) / (rows.length - 1);
  const y = v => 222 - 196 * ((scale ? Math.log10(v) : v) - low) / (high - low);
  return <>
    <div className="mt-4 flex flex-wrap items-center gap-x-5 gap-y-2 text-xs">
      {names.map((name, i) => <span key={name} style={{ color: colors[i] }}>● &nbsp;{name}</span>)}
      <span className="text-slate-400">{unit} · {scale ? "Logarit cơ số 10" : "Tuyến tính"}</span>
    </div>
    <div className="overflow-x-auto">
      <svg className="mx-auto block w-full max-w-5xl" style={{ minWidth: width }}
        viewBox={`0 0 ${width} 266`} role="img" aria-label={names.join(", ") + " theo số bản ghi"}>
        {Array.from({ length: ticks + 1 }, (_, i) => {
          const v = scale ? 10 ** (low + i) : high * i / ticks;
          return <g key={i}>
            <line x1="88" x2={width - 26} y1={y(v)} y2={y(v)} stroke="#29364b" />
            <text x="78" y={y(v) + 4} textAnchor="end" fontSize="12" fill="#a3b3cb">
              {v >= 1e6 ? number(v / 1e6, 2) + " tr" : number(v, 6)}
            </text>
          </g>;
        })}
        {names.map((name, j) => <polyline key={name} fill="none" stroke={colors[j]} strokeWidth="2.5"
          strokeDasharray={["", "7 4", "3 3"][j]} points={rows.map((r, i) => x(i) + "," + y(r.values[j])).join(" ")} />)}
        {rows.map((r, i) => <g key={r.n} onClick={() => onSelect(r.n)} className="cursor-pointer">
          <rect x={x(i)-29} width="58" y="10" height="246" rx="8" fill="#568aff" opacity={r.n === selected ? .15 : 0} />
          <text x={x(i)} y="248" fontSize="13" textAnchor="middle" fill={r.n === selected ? "#91bdff" : "#cbd5e1"}>{r.n}</text>
          {r.values.map((v, j) => <circle key={j} cx={x(i)} cy={y(v)} r={r.n === selected ? 6 : 4}
            fill={colors[j]} stroke="#111827" strokeWidth="2" />)}
          <title>{r.n} bản ghi · {r.values.map((v, j) => names[j] + ": " + number(v, 6)).join(" · ")}</title>
        </g>)}
      </svg>
    </div>
    <p className="text-center text-xs text-slate-400">Số bản ghi mỗi nhóm · Chọn một mốc để xem chi tiết</p>
  </>;
}

// function Costs({ run }) {
//   const [prices, setPrices] = useState(["2", "0.05", "3000"]);
//   const [l1, l2, eth] = prices.map(Number);
//   const valid = prices.every(s => s !== "" && Number.isFinite(+s) && +s >= 0)
//     && Number.isFinite(Math.max(...run.values) * Math.max(l1, l2) * eth);
//   return <section className={card}>
//     <h2 className="font-semibold">Chi phí giả định · {run.n} bản ghi</h2>
//     <p className={muted}>USD mỗi nhóm theo đơn giá nhập tay. L2 chỉ tính thực thi, chưa gồm phí đăng dữ liệu lên L1.</p>
//     <div className="my-5 grid gap-3 sm:grid-cols-3">
//       {["Giá gas L1 (Gwei)", "Giá gas L2 (Gwei)", "Giá ETH (USD)"].map((label, i) =>
//         <label className="text-xs text-slate-300" key={label}>{label}
//           <input className={input + " mt-2 w-full"} type="number" step="any" min="0" value={prices[i]}
//             onChange={e => setPrices(prices.map((p, j) => i === j ? e.target.value : p))} />
//         </label>)}
//     </div>
//     {!valid ? <p role="alert">Nhập đủ ba đơn giá không âm.</p> :
//       <div className="grid gap-6 lg:grid-cols-2">
//         {[l1, l2].map((price, i) => {
//           const costs = run.values.map(gas => gas * price * eth / 1e9);
//           const max = Math.max(...costs);
//           return <div key={i}>
//             <h3 className="text-sm font-semibold">{i ? "L2 · Thực thi" : "L1"} <span className="font-normal text-slate-400">/ thang riêng 0 – {usd(max)}</span></h3>
//             {costs.map((cost, j) => <div key={j} className="mt-3 text-sm">
//               <div className="flex flex-wrap justify-between gap-1"><span>{labels[j]}</span><strong className="tabular-nums">{usd(cost)}</strong></div>
//               <div className="mt-1.5 h-2 rounded bg-slate-800"><div className="h-full rounded" style={{ background: colors[j], width: (max ? cost / max * 100 : 0) + "%" }} /></div>
//             </div>)}
//           </div>;
//         })}
//       </div>}
//   </section>;
// }

function GasPanel({ runs }) {
  const [reps, setReps] = useState(10);
  const [count, setCount] = useState(null);
  const [log, setLog] = useState(true);
  const options = [...new Set(runs.map(r => r.reps))].sort((a,b) => b-a);
  const repeat = options.includes(reps) ? reps : options[0];
  const rows = runs.filter(r => r.reps === repeat);
  const run = rows.find(r => r.n === count) ?? rows.at(-1);
  const [full, hash, root] = run.values;
  return <>
    <section className={card}>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h2 className="font-semibold">Gas trung bình mỗi nhóm</h2>
          <p className={muted}>Mỗi mốc dùng lần đo gần nhất có đủ ba mô hình và cùng số lần lặp.</p>
        </div>
        <div className="flex flex-wrap items-center gap-3 text-sm">
          <label>Lần lặp <select className={input} value={repeat} onChange={e => setReps(+e.target.value)}>
            {options.map(n => <option key={n}>{n}</option>)}
          </select></label>
          <label>Bản ghi <select className={input} value={run.n} onChange={e => setCount(+e.target.value)}>
            {rows.map(r => <option key={r.n}>{r.n}</option>)}
          </select></label>
          <label className="flex items-center gap-2"><input type="checkbox" checked={log} onChange={e => setLog(e.target.checked)} />Logarit</label>
        </div>
      </div>
      <Lines rows={rows} names={labels} selected={run.n} onSelect={setCount} unit="Gas" log={log} />
      <div className="mt-5 grid gap-3 sm:grid-cols-3" aria-live="polite">
        {run.values.map((v, i) => <div key={i} className="rounded-xl border border-slate-800 bg-[#0b1020] p-4">
          <p className="text-sm" style={{ color: colors[i] }}>{labels[i]}</p>
          <p className="mt-1 text-xl font-bold tabular-nums">{number(v)} <span className="text-xs font-normal text-slate-400">gas</span></p>
        </div>)}
      </div>
      <p className="mt-4 text-sm">Ở {run.n} bản ghi, gas của Merkle batching bằng <b>{number(100*root/full, 3)}%</b> của Full on-chain.
        {" "}So với Hash mỗi record, Merkle {root <= hash ? "giảm" : "tăng"} <b className="text-teal-300">{number(Math.abs(1-root/hash)*100, 2)}%</b> gas.</p>
      <p className="mt-2 break-all font-mono text-xs text-slate-400">Run ID · {run.runId}</p>
    </section>
    {/* <Costs run={run} /> */}
  </>;
}

function ProofPanel() {
  const [rows, setRows] = useState(() => {
    try {
      return readProof(sessionStorage.getItem("chaintrack:proof:" + localStorage.getItem("username")) || "");
    } catch { return []; }
  });
  const [count, setCount] = useState(null);
  const [error, setError] = useState("");
  const [source, setSource] = useState("Lần đo gần nhất trong tab này");
  const row = rows.find(r => r.n === count) ?? rows.at(-1);

  async function load(event) {
    const file = event.target.files[0];
    event.target.value = "";
    if (!file) return;
    try {
      if (file.size > 256 * 1024) throw new Error("size");
      const parsed = readProof(await file.text());
      setRows(parsed);
      setSource(file.name);
      setCount(null);
      setError("");
    } catch {
      setError("Không đọc được tệp. Hãy chọn CSV tổng hợp Merkle Proof, tối đa 256 KB.");
    }
  }

  return <section className={card}>
    <div className="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h2 className="font-semibold">Hiệu năng Merkle Proof</h2>
        <p className={muted}>Thời gian trung vị trên máy chủ. Tệp CSV chỉ được đọc trên trình duyệt.</p>
      </div>
      <label className={button + " cursor-pointer focus-within:ring-2"}>
        <Upload size={16} /> Nhập CSV tổng hợp
        <input className="sr-only" type="file" accept=".csv,text/csv" onChange={load} />
      </label>
    </div>
    {error && <p className="mt-3 text-sm text-red-300" role="alert">{error}</p>}
    {!row ? <p className="mt-5 rounded-xl bg-slate-900 p-5 text-sm text-slate-300">
      Nhập CSV đã tải hoặc <Link to="/admin/evaluations" className="text-blue-300 underline">đo Merkle Proof</Link> trong cùng tab. Phép đo này không tốn gas.
    </p> : <>
      <p className={muted + " break-all"}>{source} · {row.reps} lượt · {row.runId}</p>
      <Lines rows={rows} names={["Sinh bằng chứng", "Xác minh"]} unit="ms" selected={row.n} onSelect={setCount} log />
      <div className="mt-4 flex flex-wrap items-center gap-4 text-sm">
        <label>Số lá <select className={input} value={row.n} onChange={e => setCount(+e.target.value)}>
          {rows.map(r => <option key={r.n}>{r.n}</option>)}
        </select></label>
        <span>Sinh <b>{number(row.values[0], 6)} ms</b></span>
        <span>Xác minh <b>{number(row.values[1], 6)} ms</b></span>
      </div>
    </>}
  </section>;
}

export default function AdminAnalyticsPage() {
  const [revision, setRevision] = useState(0);
  const [state, setState] = useState(null);
  useEffect(() => {
    const controller = new AbortController();
    axiosClient.get("/admin/evaluations", { signal: controller.signal })
      .then(({ data }) => {
        const runs = groupRuns(data ?? []);
        if (!controller.signal.aborted) setState({ runs });
      })
      .catch(() => {
        if (!controller.signal.aborted) setState({ error: "Không tải được lịch sử. Hãy thử làm mới." });
      });
    return () => controller.abort();
  }, [revision]);

  return <div className="ct-analytics min-w-0 space-y-5 text-slate-100">
    <header className="flex flex-wrap items-center justify-between gap-3">
      <div>
        <p className="text-sm font-semibold text-blue-400">ADMIN / ANALYTICS</p>
        <h1 className="mt-1 text-2xl font-bold">Phân tích trực quan</h1>
        <p className={muted}>Đọc lịch sử đánh giá · Không gửi giao dịch mới</p>
      </div>
      <button className={button} disabled={!state} onClick={() => { setState(null); setRevision(v => v + 1); }}>
        <RefreshCw size={16} /> Làm mới
      </button>
    </header>
    {state?.runs?.length ? <GasPanel runs={state.runs} /> :
      <div role="status" className={card}>{!state ? "Đang tải lịch sử…" : state.error || "Chưa có lần đo nào đủ dữ liệu của cả ba mô hình."}</div>}
    <ProofPanel />
  </div>;
}
