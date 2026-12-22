import { useEffect, useMemo, useState } from "react";
import axiosClient from "../../api/axiosClient";

const MODEL_NAMES = {
  FULL_ON_CHAIN: "Full on-chain",
  HASH_PER_RECORD: "Hash mỗi record",
  MERKLE_BATCHING: "Merkle batching",
};

function errorMessage(error) {
  return error?.response?.data?.message || "Không thực hiện được yêu cầu.";
}

function formatNumber(value) {
  if (value === null || value === undefined) return "—";
  return Number(value).toLocaleString("vi-VN");
}

function formatUsd(value) {
  if (value === null || value === undefined) return "—";
  return `$${Number(value).toLocaleString("en-US", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 6,
  })}`;
}

function stats(samples, key) {
  const ms = samples.map((row) => row[key] / 1e6).sort((a, b) => a - b);
  const n = ms.length;
  const mean = ms.reduce((sum, x) => sum + x, 0) / n;
  const median = (ms[Math.floor((n - 1) / 2)] + ms[Math.floor(n / 2)]) / 2;
  const sd = n > 1
    ? Math.sqrt(ms.reduce((sum, x) => sum + (x - mean) ** 2, 0) / (n - 1))
    : null;
  return { mean, median, sd };
}

function proofCsv(result, raw) {
  const rows = [[
    "run_id", "started_at_utc", "warmups", "n", "leaf_index", "sibling_bytes",
    ...(raw ? ["rep", "generate_ns", "verify_ns"] : [
      "reps", "generate_mean_ms", "generate_median_ms", "generate_sd_ms",
      "verify_mean_ms", "verify_median_ms", "verify_sd_ms",
    ]),
  ]];
  for (const { recordCount, leafIndex, samples } of result.groups) {
    const base = [result.runId, result.startedAt, result.warmups, recordCount, leafIndex, samples[0].proofBytes];
    if (raw) {
      samples.forEach((s, i) => rows.push([...base, i + 1, s.generationNs, s.verificationNs]));
    } else {
      const gen = stats(samples, "generationNs");
      const ver = stats(samples, "verificationNs");
      rows.push([...base, samples.length, gen.mean, gen.median, gen.sd, ver.mean, ver.median, ver.sd]);
    }
  }
  return rows.map((row) => row.join(",")).join("\r\n") + "\r\n";
}

const field = "mt-1.5 w-full rounded-xl border border-slate-700 bg-[#0b1020] px-3 py-2 text-white";
const csvButton = "rounded-lg border border-slate-600 px-3 py-2 text-xs font-medium text-slate-200 hover:border-blue-400";
const duration = new Intl.NumberFormat("vi-VN", { minimumFractionDigits: 4, maximumFractionDigits: 6 });

function download(result, raw) {
  const blob = new Blob([proofCsv(result, raw)], { type: "text/csv;charset=utf-8" });
  const link = document.createElement("a");
  link.href = URL.createObjectURL(blob);
  link.download = ["merkle", result.runId, raw ? "samples.csv" : "summary.csv"].join("-");
  document.body.appendChild(link);
  link.click();
  link.remove();
  window.setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}

function ProofBenchmarkPanel({ busy, onBusy }) {
  const [sizes, setSizes] = useState("10, 50, 100, 250, 300, 500");
  const [repetitions, setRepetitions] = useState(10);
  const [result, setResult] = useState(null);
  const [error, setError] = useState("");
  const [running, setRunning] = useState(false);

  async function run(event) {
    event.preventDefault();
    if (busy || running) return;
    const tokens = sizes.split(",").map((x) => x.trim());
    const counts = tokens.map(Number);
    const repeat = Number(repetitions);
    if (counts.length > 10 || new Set(counts).size !== counts.length ||
        tokens.some((s) => !/^\d+$/.test(s)) || counts.some((n) => n < 1 || n > 1000)) {
      setError("Nhập 1–10 số nguyên khác nhau từ 1 đến 1.000, cách nhau bằng dấu phẩy.");
      return;
    }
    if (!Number.isInteger(repeat) || repeat < 1 || repeat > 100) {
      setError("Chọn từ 1 đến 10 lần lặp.");
      return;
    }
    setRunning(true);
    onBusy(true);
    setError("");
    try {
      const { data } = await axiosClient.post("/admin/evaluations/proof-only", null, {
        params: { sizes: counts.join(","), repetitions: repeat },
      });
      if (data?.groups?.length !== counts.length ||
          data.groups.some((g, i) => g.recordCount !== counts[i] || g.samples?.length !== repeat)) {
        setError("Kết quả không đầy đủ. Kiểm tra phiên bản backend.");
        return;
      }
      setResult(data);
      // Giữ bản tổng hợp cho trang biểu đồ, kể cả khi chuyển trang trong cùng tab.
      try {
        sessionStorage.setItem("chaintrack:proof:" + localStorage.getItem("username"), proofCsv(data, false));
      } catch {
        // Trình duyệt có thể chặn lưu trữ. Người dùng vẫn tải được CSV.
      }
    } catch (err) {
      setError(err.response?.data?.message || "Không đo được Merkle Proof. Kiểm tra kết nối và phiên bản backend.");
    } finally {
      setRunning(false);
      onBusy(false);
    }
  }

  return (
    <section className="rounded-2xl border border-slate-800 bg-[#111827] p-5">
      <div className="flex flex-wrap items-center gap-3">
        <h2 className="font-semibold">Hiệu năng Merkle Proof</h2>
        <span className="rounded-full bg-emerald-400/10 px-3 py-1 text-xs text-emerald-300">Không tốn gas</span>
      </div>
      <p className="mt-2 text-sm text-slate-400">
        Đo trên máy chủ với các lá có sẵn trong bộ nhớ. Không tính thời gian tạo lá, đọc dữ liệu hoặc chờ mạng.
      </p>
      <form onSubmit={run} className="mt-4 flex flex-wrap items-end gap-4">
        <label className="min-w-0 flex-auto text-sm text-slate-400">
          Số bản ghi ở mỗi mức
          <input className={field} value={sizes} onChange={(e) => setSizes(e.target.value)}
            disabled={running} maxLength={80} required />
        </label>
        <label className="w-32 text-sm text-slate-400">
          Lần lặp mỗi mức
          <input className={field} type="number" min="1" max="100" required
            disabled={running} value={repetitions} onChange={(e) => setRepetitions(e.target.value)} />
        </label>
        <button type="submit" disabled={running || busy}
          className="rounded-xl bg-blue-600 px-4 py-2.5 text-sm font-semibold hover:bg-blue-500 disabled:opacity-50">
          {running ? "Đang đo…" : "Đo Merkle Proof"}
        </button>
      </form>
      {error && <p role="alert" className="mt-3 text-sm text-red-300">{error}</p>}
      {result && (
        <div className="mt-5 border-t border-slate-800 pt-4">
          <div className="flex flex-wrap items-center gap-2">
            <p className="mr-auto text-sm text-emerald-300">
              Lần đo thành công gần nhất · {new Date(result.startedAt).toLocaleString("vi-VN")}
            </p>
            <button type="button" className={csvButton} onClick={() => download(result, false)}>CSV tổng hợp</button>
            <button type="button" className={csvButton} onClick={() => download(result, true)}>CSV từng lượt</button>
          </div>
          <div className="mt-3 overflow-x-auto">
            <table className="w-full whitespace-nowrap text-right text-sm tabular-nums">
              <thead className="bg-slate-800 text-xs text-slate-300">
                <tr>{["Bản ghi", "Lượt", "Sinh TB (ms)", "Sinh trung vị (ms)", "Xác minh TB (ms)", "Xác minh trung vị (ms)", "Proof (byte)"].map(
                  (name) => <th className="p-3 text-right" key={name}>{name}</th>
                )}</tr>
              </thead>
              <tbody>
                {result.groups.map(({ recordCount, samples }) => {
                  const gen = stats(samples, "generationNs");
                  const ver = stats(samples, "verificationNs");
                  return (
                    <tr className="border-b border-slate-800" key={recordCount}>
                      <td className="p-3">{recordCount}</td>
                      <td className="p-3">{samples.length}</td>
                      <td className="p-3">{duration.format(gen.mean)}</td>
                      <td className="p-3">{duration.format(gen.median)}</td>
                      <td className="p-3">{duration.format(ver.mean)}</td>
                      <td className="p-3">{duration.format(ver.median)}</td>
                      <td className="p-3">{samples[0].proofBytes}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          <p className="mt-3 text-xs leading-5 text-slate-400">
            Mỗi mức bỏ qua {result.warmups} lượt làm nóng và đo lá ở chỉ số ⌊n/2⌋. Kích thước chỉ tính các giá trị băm anh em.
            Kết quả không lưu vào lịch sử blockchain. Hãy tải CSV trước khi rời trang hoặc đo lại.
          </p>
        </div>
      )}
    </section>
  );
}

export default function AdminEvaluationsPage() {
  const [history, setHistory] = useState([]);
  const [selectedRunId, setSelectedRunId] = useState(null);
  const [costs, setCosts] = useState([]);
  const [stageResult, setStageResult] = useState(null);

  const [recordCount, setRecordCount] = useState(5);
  const [repetitions, setRepetitions] = useState(1);
  const [l1GasPriceGwei, setL1GasPriceGwei] = useState("2");
  const [l2GasPriceGwei, setL2GasPriceGwei] = useState("0.05");
  const [ethPriceUsd, setEthPriceUsd] = useState("3000");
  const [batchId, setBatchId] = useState("");

  const [loading, setLoading] = useState(true);
  const [proofRunning, setProofRunning] = useState(false);
  const [job, setJob] = useState(null);
  const [submitting, setSubmitting] = useState(false);
  const [statusError, setStatusError] = useState("");
  async function resumeGas() {
    if (submitting || job?.state !== "FAILED" || !window.confirm(
      "Tiếp tục " + job.runId + "? Hệ thống sẽ kiểm tra nhóm dở và gửi các giao dịch còn thiếu, có tốn gas."
    )) return;
    setSubmitting(true);
    setError("");
    setNotice("");
    try {
      const { data } = await axiosClient.post("/admin/evaluations/jobs/resume", null, {
        params: { runId: job.runId }, timeout: 20000,
      });
      sessionStorage.setItem("chaintrackGasRun", data.runId);
      setJob(data);
    } catch (err) {
      setError(errorMessage(err) + " Kiểm tra lại trạng thái trước khi tiếp tục.");
    } finally {
      setSubmitting(false);
    }
  }

  const running = submitting || !job || job.state === "RUNNING" || Boolean(statusError);
  const [costLoading, setCostLoading] = useState(false);
  const [stageLoading, setStageLoading] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  async function loadHistory() {
    setLoading(true);
    setError("");

    try {
      const response = await axiosClient.get("/admin/evaluations");
      setHistory(response.data ?? []);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    loadHistory();
  }, []);

  useEffect(() => {
    if (submitting) return;
    const controller = new AbortController();
    const { signal } = controller;
    let timer;
    async function check() {
      try {
        const { data } = await axiosClient.get("/admin/evaluations/jobs/current", {
          signal, timeout: 15000,
        });
        if (signal.aborted) return;
        if (!["IDLE", "RUNNING", "FAILED", "COMPLETED"].includes(data?.state)) {
          throw new Error("Invalid status");
        }
        setJob(data);
        setStatusError("");
        const previous = sessionStorage.getItem("chaintrackGasRun");
        if (data.state === "RUNNING") {
          sessionStorage.setItem("chaintrackGasRun", data.runId);
          timer = setTimeout(check, 10000);
          return;
        }
        if (previous && previous !== data.runId) {
          setStatusError("Mất trạng thái lần đo " + previous +
            ". Kiểm tra lịch sử, ví và log trước khi chạy lại.");
          return;
        }
        if (data.state === "COMPLETED" && previous) {
          setSelectedRunId(data.runId);
          setCosts([]);
          setNotice("Đã lưu kết quả " + data.runId + ".");
          await loadHistory();
        }
        if (!signal.aborted) sessionStorage.removeItem("chaintrackGasRun");
      } catch {
        if (signal.aborted) return;
        setStatusError("Chưa đọc được tiến độ. Đang kiểm tra lại, không gửi thêm giao dịch.");
        timer = setTimeout(check, 10000);
      }
    }
    check();
    return () => { controller.abort(); clearTimeout(timer); };
  }, [submitting]);

  const runs = useMemo(() => {
    const grouped = new Map();

    for (const result of history) {
      if (!grouped.has(result.runId)) {
        grouped.set(result.runId, {
          runId: result.runId,
          recordCount: result.recordCount,
          repetitions: result.repetitions,
          createdAt: result.createdAt,
        });
      }
    }

    return [...grouped.values()];
  }, [history]);

  const selectedResults = history.filter(
    (result) => result.runId === selectedRunId
  );

  async function runEvaluation() {
    if (proofRunning || running) return;
    const count = Number(recordCount);
    const repeat = Number(repetitions);

    if (
      !Number.isInteger(count) ||
      count < 1 ||
      count > 1000 ||
      !Number.isInteger(repeat) ||
      repeat < 1 ||
      repeat > 10
    ) {
      setError("Số record phải từ 1–1000; số lần lặp từ 1–10.");
      return;
    }

    const transactions = (2 * count + 1) * repeat;
    const accepted = window.confirm(
      `Đo gas cho ${count} bản ghi × ${repeat} lần?\n\n` +
        "Dự kiến gửi " + formatNumber(transactions) + " giao dịch blockchain thật cho ba mô hình. " +
        "Việc này có thể tốn gas và mất thời gian."
    );
    if (!accepted) return;

    setSubmitting(true);
    setError("");
    setNotice("");
    setJob(null);
    try {
      const { data } = await axiosClient.post("/admin/evaluations/jobs", null, {
        params: { recordCount: count, repetitions: repeat }, timeout: 20000,
      });
      sessionStorage.setItem("chaintrackGasRun", data.runId);
      setJob(data);
    } catch (err) {
      setError(errorMessage(err) + " Kiểm tra trạng thái, lịch sử và ví trước khi chạy lại.");
    } finally {
      setSubmitting(false);
    }
  }

  async function calculateCosts() {
    if (!selectedRunId) return;

    const values = [
      l1GasPriceGwei,
      l2GasPriceGwei,
      ethPriceUsd,
    ].map(Number);

    if (values.some((value) => !Number.isFinite(value) || value < 0)) {
      setError("Giá gas và giá ETH phải là số không âm.");
      return;
    }

    setCostLoading(true);
    setError("");

    try {
      const response = await axiosClient.get(
        `/admin/evaluations/${selectedRunId}/cost`,
        {
          params: {
            l1GasPriceGwei,
            l2GasPriceGwei,
            ethPriceUsd,
          },
        }
      );
      setCosts(response.data ?? []);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setCostLoading(false);
    }
  }

  async function evaluateBatchStage() {
    const id = Number(batchId);

    if (!Number.isInteger(id) || id <= 0) {
      setError("Nhập Batch ID hợp lệ.");
      return;
    }

    setStageLoading(true);
    setStageResult(null);
    setError("");

    try {
      const response = await axiosClient.get(
        `/admin/evaluations/batches/${id}/stage-model`
      );
      setStageResult(response.data);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setStageLoading(false);
    }
  }

  return (
    <div className="space-y-6 text-slate-100">
      <header>
        <p className="text-sm font-semibold text-blue-400">
          ADMIN / EVALUATION
        </p>
        <h1 className="mt-1 text-2xl font-bold">Đánh giá chi phí lưu trữ</h1>
        <p className="mt-1 text-sm text-slate-400">
          Đo thời gian sinh và xác minh Merkle Proof hoặc so sánh chi phí blockchain của ba mô hình.
        </p>
      </header>

      {error && (
        <p className="rounded-xl border border-red-500/30 bg-red-500/10 p-4 text-sm text-red-300">
          {error}
        </p>
      )}
      {notice && (
        <p className="rounded-xl border border-emerald-500/30 bg-emerald-500/10 p-4 text-sm text-emerald-300">
          {notice}
        </p>
      )}

      <ProofBenchmarkPanel busy={running} onBusy={setProofRunning} />

      <div className="grid gap-5 lg:grid-cols-2">
        <section className="rounded-2xl border border-slate-800 bg-[#111827] p-5">
          <h2 className="font-semibold">Đánh giá gas trên blockchain</h2>
          <p className="mt-1 text-xs text-amber-300">
            Thao tác này gửi giao dịch thật và tốn gas.
            {Number.isInteger(Number(recordCount)) && recordCount >= 1 && recordCount <= 1000 &&
              Number.isInteger(Number(repetitions)) && repetitions >= 1 && repetitions <= 10 && (
                <strong> Dự kiến {formatNumber((2 * Number(recordCount) + 1) * Number(repetitions))} giao dịch.</strong>
              )}
          </p>

          <div className="mt-5 grid grid-cols-2 gap-4">
            <label className="text-sm text-slate-400">
              Số record
              <input
                type="number"
                min="1"
                max="1000"
                step="1"
                value={recordCount}
                onChange={(event) => setRecordCount(event.target.value)}
                className="mt-2 w-full rounded-xl border border-slate-700 bg-[#0b1020] px-3 py-2 text-white"
              />
            </label>
            <label className="text-sm text-slate-400">
              Số lần lặp
              <input
                type="number"
                min="1"
                max="10"
                step="1"
                value={repetitions}
                onChange={(event) => setRepetitions(event.target.value)}
                className="mt-2 w-full rounded-xl border border-slate-700 bg-[#0b1020] px-3 py-2 text-white"
              />
            </label>
          </div>

          <button
            type="button"
            onClick={runEvaluation}
            disabled={running || proofRunning}
            className="mt-5 rounded-xl bg-amber-400 px-4 py-2.5 text-sm font-semibold text-slate-950 hover:bg-amber-300 disabled:opacity-50"
          >
            {submitting ? "Đang gửi yêu cầu…" : job?.state === "RUNNING" ? "Đang đo gas…" :
              running ? "Đang kiểm tra…" : "Đo gas blockchain"}
          </button>
          <div role="status" className="mt-3 break-words text-sm text-slate-300">
            {statusError && <p className="text-amber-300">{statusError}</p>}
            {statusError && job && job.state !== "RUNNING" && statusError.startsWith("Mất trạng thái") && (
              <button type="button" className="underline" onClick={() => {
                sessionStorage.removeItem("chaintrackGasRun");
                setStatusError("");
              }}>Đã kiểm tra lịch sử và ví</button>
            )}
            {job?.state === "RUNNING" && (
              <p>{job.recordCount} bản ghi · Đã đo {job.completed}/{job.repetitions} lượt
                · {job.runId}. Giữ trang mở khi dùng Render Free.</p>
            )}
            {job?.state === "FAILED" && (
              <p className="text-amber-300">Lần đo {job.runId} gặp lỗi sau {job.completed}/{job.repetitions} lượt.
                Kiểm tra ví và log trước khi chạy lại.</p>
            )}
            {job?.state === "FAILED" && !statusError && (
              <button type="button" className="mt-2 underline disabled:opacity-50"
                disabled={submitting || proofRunning} onClick={resumeGas}>
                Tiếp tục lần đo Sepolia ({job.completed}/{job.repetitions})
              </button>
            )}
          </div>
        </section>

        <section className="rounded-2xl border border-slate-800 bg-[#111827] p-5">
          <h2 className="font-semibold">Mô hình 3 stage của batch thật</h2>
          <p className="mt-1 text-xs text-slate-400">
            Đọc record và giao dịch anchor đã lưu; không gửi giao dịch mới.
          </p>

          <div className="mt-5 flex gap-3">
            <input
              type="number"
              min="1"
              step="1"
              value={batchId}
              onChange={(event) => setBatchId(event.target.value)}
              placeholder="Batch ID, ví dụ 10"
              className="min-w-0 flex-1 rounded-xl border border-slate-700 bg-[#0b1020] px-3 py-2 text-sm"
            />
            <button
              type="button"
              onClick={evaluateBatchStage}
              disabled={stageLoading}
              className="rounded-xl border border-blue-500 px-4 py-2 text-sm text-blue-300 hover:bg-blue-500/10 disabled:opacity-50"
            >
              {stageLoading ? "Đang tính..." : "Xem"}
            </button>
          </div>

          {stageResult && (
            <div className="mt-5 grid grid-cols-2 gap-3 text-sm">
              <div>Tổng record: {stageResult.totalRecords}</div>
              <div>Stage có record: {stageResult.stagesWithRecords}</div>
              <div>
                TX nếu hash/record:{" "}
                {stageResult.hashPerRecordTransactions}
              </div>
              <div>
                TX nếu root/stage:{" "}
                {stageResult.stageMerkleTransactions}
              </div>
              <div>Stage đã anchor: {stageResult.anchoredStages}</div>
              <div>
                Gas stage thực tế:{" "}
                {String(stageResult.actualStageGasUsed ?? "—")}
              </div>
              <div>
                Giảm số TX:{" "}
                {Number(
                  stageResult.transactionReductionPercent ?? 0
                ).toFixed(2)}
                %
              </div>
              <div>
                Anchor đủ stage có record:{" "}
                {stageResult.fullyAnchored ? "Có" : "Chưa"}
              </div>
            </div>
          )}
        </section>
      </div>

      <section className="rounded-2xl border border-slate-800 bg-[#111827] p-5">
        <div className="flex items-center justify-between">
          <h2 className="font-semibold">Lịch sử đánh giá</h2>
          <button
            type="button"
            onClick={loadHistory}
            className="text-sm text-blue-400 hover:text-blue-300"
          >
            Làm mới
          </button>
        </div>

        {loading ? (
          <p className="mt-4 text-sm text-slate-400">Đang tải...</p>
        ) : runs.length === 0 ? (
          <p className="mt-4 text-sm text-slate-400">Chưa có lần chạy nào.</p>
        ) : (
          <div className="mt-4 flex flex-wrap gap-2">
            {runs.map((run) => (
              <button
                key={run.runId}
                type="button"
                onClick={() => {
                  setSelectedRunId(run.runId);
                  setCosts([]);
                }}
                className={`rounded-xl border px-3 py-2 text-left text-xs ${
                  selectedRunId === run.runId
                    ? "border-blue-500 bg-blue-500/10 text-blue-300"
                    : "border-slate-700 text-slate-300 hover:bg-slate-800"
                }`}
              >
                <span className="block font-mono">
                  {run.runId.slice(0, 8)}...
                </span>
                <span className="mt-1 block text-slate-400">
                  {run.recordCount} records × {run.repetitions} lần
                </span>
              </button>
            ))}
          </div>
        )}

        {selectedRunId && (
          <>
            <p className="mt-5 break-all text-xs text-slate-400">
              Run ID: {selectedRunId}
            </p>

            <div className="mt-3 overflow-x-auto">
              <table className="w-full min-w-[850px] text-left text-sm">
                <thead className="bg-slate-800/60 text-slate-400">
                  <tr>
                    <th className="p-3">Mô hình</th>
                    <th className="p-3">TX</th>
                    <th className="p-3">Gas thực tế</th>
                    <th className="p-3">On-chain bytes</th>
                    <th className="p-3">Off-chain bytes</th>
                    <th className="p-3">Proof bytes</th>
                  </tr>
                </thead>
                <tbody>
                  {selectedResults.map((result) => (
                    <tr key={result.id} className="border-t border-slate-800">
                      <td className="p-3">
                        {MODEL_NAMES[result.evaluationModel] ??
                          result.evaluationModel}
                      </td>
                      <td className="p-3">
                        {formatNumber(result.transactionCount)}
                      </td>
                      <td className="p-3 font-mono text-xs">
                        {String(result.totalGasUsed ?? "—")}
                      </td>
                      <td className="p-3">
                        {formatNumber(result.onChainBytes)}
                      </td>
                      <td className="p-3">
                        {formatNumber(result.offChainBytes)}
                      </td>
                      <td className="p-3">
                        {formatNumber(result.proofSizeBytes)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </>
        )}
      </section>

      {selectedRunId && (
        <section className="rounded-2xl border border-slate-800 bg-[#111827] p-5">
          <h2 className="font-semibold">Ước tính chi phí cho run đã chọn</h2>
          <p className="mt-1 text-xs text-slate-400">
            Đây là giá giả định bạn nhập, không phải giá thị trường tự động.
          </p>

          <div className="mt-4 grid gap-3 md:grid-cols-3">
            {[
              ["L1 gas price (gwei)", l1GasPriceGwei, setL1GasPriceGwei],
              ["L2 gas price (gwei)", l2GasPriceGwei, setL2GasPriceGwei],
              ["ETH price (USD)", ethPriceUsd, setEthPriceUsd],
            ].map(([label, value, setter]) => (
              <label key={label} className="text-sm text-slate-400">
                {label}
                <input
                  type="number"
                  min="0"
                  step="any"
                  value={value}
                  onChange={(event) => setter(event.target.value)}
                  className="mt-2 w-full rounded-xl border border-slate-700 bg-[#0b1020] px-3 py-2 text-white"
                />
              </label>
            ))}
          </div>

          <button
            type="button"
            onClick={calculateCosts}
            disabled={costLoading}
            className="mt-4 rounded-xl bg-blue-600 px-4 py-2 text-sm font-semibold hover:bg-blue-500 disabled:opacity-50"
          >
            {costLoading ? "Đang tính..." : "Tính chi phí"}
          </button>

          {costs.length > 0 && (
            <>
              <div className="mt-5 overflow-x-auto">
                <table className="w-full min-w-[650px] text-left text-sm">
                  <thead className="bg-slate-800/60 text-slate-400">
                    <tr>
                      <th className="p-3">Mô hình</th>
                      <th className="p-3">L1 ước tính</th>
                      <th className="p-3">L2 execution ước tính</th>
                    </tr>
                  </thead>
                  <tbody>
                    {costs.map((cost) => (
                      <tr
                        key={cost.evaluationModel}
                        className="border-t border-slate-800"
                      >
                        <td className="p-3">
                          {MODEL_NAMES[cost.evaluationModel] ??
                            cost.evaluationModel}
                        </td>
                        <td className="p-3">
                          {formatUsd(cost.l1CostUsd)}
                        </td>
                        <td className="p-3">
                          {formatUsd(cost.l2ExecutionCostUsd)}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

              <p className="mt-3 text-xs text-amber-300">
                L2 chỉ tính execution fee; BE chưa tính phí đăng dữ liệu
                rollup lên L1.
              </p>
            </>
          )}
        </section>
      )}
    </div>
  );
}