import { useEffect, useState } from "react";
import { RefreshCw, Search } from "lucide-react";
import axiosClient from "../../api/axiosClient";
import Pagination from "../../components/common/Pagination";

const ROLES = {
  ADMIN: "Admin",
  PRODUCER: "Producer",
  DISTRIBUTOR: "Distributor",
  RETAILER: "Retailer",
  CONSUMER: "Consumer",
  UNAUTHENTICATED: "Chưa xác thực",
};

const OUTCOMES = {
  SUCCESS: { label: "Thành công", colors: "bg-emerald-500/10 text-emerald-300" },
  REJECTED: { label: "Bị từ chối", colors: "bg-amber-500/10 text-amber-300" },
  ERROR: { label: "Lỗi hệ thống", colors: "bg-red-500/10 text-red-300" },
};

const EMPTY_FILTER = { keyword: "", role: "", outcome: "" };
const INPUT_CLASS = "w-full rounded-lg border border-slate-700 bg-[#0b1020] px-3 py-2 text-sm text-slate-100";
const formatTime = (value) => value ? new Date(value).toLocaleString("vi-VN") : "—";

export default function AdminAuditLogsPage() {
  const [draft, setDraft] = useState(EMPTY_FILTER);
  const [filters, setFilters] = useState(EMPTY_FILTER);
  const [page, setPage] = useState(0);
  const [revision, setRevision] = useState(0);
  const [data, setData] = useState({ content: [], totalPages: 0, totalElements: 0 });
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  useEffect(() => {
    const controller = new AbortController();

    async function load() {
      setLoading(true);
      setError("");
      try {
        const { data: result } = await axiosClient.get("/admin/audit-logs", {
          params: { ...filters, page, size: 20 },
          signal: controller.signal,
        });
        if (!controller.signal.aborted) setData(result);
      } catch (err) {
        if (!controller.signal.aborted) {
          setError(err.response?.data?.message ?? "Không tải được nhật ký hoạt động.");
        }
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }

    load();
    return () => controller.abort();
  }, [filters, page, revision]);

  function applyFilters(event) {
    event.preventDefault();
    setPage(0);
    setFilters({ ...draft, keyword: draft.keyword.trim() });
  }

  function clearFilters() {
    setDraft(EMPTY_FILTER);
    setPage(0);
    setFilters({ ...EMPTY_FILTER });
  }

  return (
    <div className="space-y-6 text-slate-100">
      <header className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <p className="text-sm font-semibold text-blue-400">ADMIN / NHẬT KÝ</p>
          <h1 className="mt-1 text-2xl font-bold">Nhật ký hoạt động</h1>
          <p className="mt-1 text-sm text-slate-400">
            Theo dõi thao tác ghi dữ liệu, đăng nhập và các yêu cầu API thất bại.
          </p>
        </div>
        <button
          type="button"
          disabled={loading}
          onClick={() => setRevision((old) => old + 1)}
          className="inline-flex items-center gap-2 rounded-lg border border-slate-700 px-4 py-2 text-sm hover:bg-slate-800 disabled:opacity-50"
        >
          <RefreshCw size={16} aria-hidden="true" /> Làm mới
        </button>
      </header>

      <form onSubmit={applyFilters} className="rounded-xl border border-slate-800 bg-[#141927] p-4">
        <div className="grid gap-3 lg:grid-cols-[minmax(240px,2fr)_1fr_1fr_auto] lg:items-end">
          <label className="space-y-2 text-sm text-slate-400">
            <span>Tìm kiếm</span>
            <input
              className={INPUT_CLASS}
              value={draft.keyword}
              maxLength={200}
              onChange={(event) => setDraft({ ...draft, keyword: event.target.value })}
              placeholder="Tên tài khoản, API, ID lô..."
            />
          </label>
          <label className="space-y-2 text-sm text-slate-400">
            <span>Vai trò</span>
            <select className={INPUT_CLASS} value={draft.role}
              onChange={(event) => setDraft({ ...draft, role: event.target.value })}>
              <option value="">Tất cả vai trò</option>
              {Object.entries(ROLES).map(([key, label]) => (
                <option value={key} key={key}>{label}</option>
              ))}
            </select>
          </label>
          <label className="space-y-2 text-sm text-slate-400">
            <span>Kết quả</span>
            <select className={INPUT_CLASS} value={draft.outcome}
              onChange={(event) => setDraft({ ...draft, outcome: event.target.value })}>
              <option value="">Tất cả kết quả</option>
              {Object.entries(OUTCOMES).map(([key, value]) => (
                <option value={key} key={key}>{value.label}</option>
              ))}
            </select>
          </label>
          <div className="flex items-center gap-2">
            <button type="submit" className="inline-flex items-center gap-2 rounded-lg bg-blue-600 px-4 py-2 text-sm font-medium hover:bg-blue-500">
              <Search size={16} aria-hidden="true" /> Lọc
            </button>
            <button type="button" onClick={clearFilters}
              className="rounded-lg border border-slate-700 px-3 py-2 text-sm text-slate-300 hover:bg-slate-800">
              Xóa lọc
            </button>
          </div>
        </div>
      </form>

      <section className="rounded-xl border border-slate-800 bg-[#141927]">
        <div className="border-b border-slate-800 px-4 py-3 text-sm text-slate-400">
          {loading ? "Đang tải..." : !error && `${data.totalElements.toLocaleString("vi-VN")} sự kiện`}
        </div>
        {error ? (
          <p role="alert" className="p-5 text-sm text-red-300">{error}</p>
        ) : loading ? (
          <p className="p-8 text-center text-sm text-slate-400">Đang tải nhật ký hoạt động...</p>
        ) : data.content.length === 0 ? (
          <p className="p-8 text-center text-sm text-slate-400">Không có sự kiện phù hợp.</p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[780px] text-left text-sm">
              <thead className="bg-slate-800/50 text-xs text-slate-400">
                <tr>
                  <th className="px-4 py-3">Thời điểm</th>
                  <th className="px-4 py-3">Tài khoản</th>
                  <th className="px-4 py-3">Phương thức và API</th>
                  <th className="px-4 py-3">Đối tượng</th>
                  <th className="px-4 py-3">Kết quả</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800">
                {data.content.map((entry) => {
                  const result = OUTCOMES[entry.outcome];
                  return (
                    <tr key={entry.id} className="align-top hover:bg-slate-800/30">
                      <td className="whitespace-nowrap px-4 py-4 text-xs text-slate-300">{formatTime(entry.occurredAt)}</td>
                      <td className="px-4 py-4">
                        <div className="max-w-[180px] break-all font-medium">{entry.actorUsername ?? "Chưa xác thực"}</div>
                        <div className="mt-1 text-xs text-slate-400">
                          {ROLES[entry.actorRole] ?? entry.actorRole ?? "—"}
                          {entry.actorId != null && ` · #${entry.actorId}`}
                        </div>
                      </td>
                      <td className="px-4 py-4">
                        <span className="text-xs font-semibold text-blue-300">{entry.method}</span>
                        <div className="mt-1 max-w-[350px] break-all font-mono text-xs text-slate-300">{entry.route}</div>
                      </td>
                      <td className="px-4 py-4 font-mono text-xs text-slate-400">{entry.target || "—"}</td>
                      <td className="whitespace-nowrap px-4 py-4">
                        <span className={`rounded-full px-2 py-1 text-xs font-medium ${result?.colors ?? ""}`}>
                          {entry.httpStatus} · {result?.label ?? entry.outcome}
                        </span>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
        {!loading && !error && data.totalPages > 1 && (
          <div className="border-t border-slate-800 px-4 pb-5">
            <Pagination page={page + 1} totalPages={data.totalPages}
              onPageChange={(next) => setPage(next - 1)} />
          </div>
        )}
      </section>
    </div>
  );
}
