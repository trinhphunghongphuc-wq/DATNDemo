import {
  Routes,
  Route,
  Navigate,
  Outlet,
} from "react-router-dom";

import LoginPage from "../pages/auth/LoginPage";
import RegisterPage from "../pages/auth/RegisterPage";
import TraceBatchPage from "../pages/trace/TraceBatchPage";
import TraceRetailUnitPage from "../pages/trace/TraceRetailUnitPage";

import WalletAnchorPage from "../pages/wallet/WalletAnchorPage";
import DashboardLayout from "../layouts/DashboardLayout";
import { ReturnCaseDetail, ReturnCaseList } from "../pages/returns/ReturnCasesPage";
import NotificationsPage from "../pages/notifications/NotificationsPage";
import BatchQrPage from "../pages/batches/BatchQrPage";

import ProducerBatchesPage from "../pages/producer/ProducerBatchesPage";
import ProducerPartnersPage from "../pages/producer/ProducerPartnersPage";

import DistributorBatchesPage from "../pages/distributor/DistributorBatchesPage";
import DistributorJourneyPage from "../pages/distributor/DistributorJourneyPage";
import DistributorVehiclesPage from "../pages/distributor/DistributorVehiclesPage";

import CompanyProfilePage from "../pages/company/CompanyProfilePage";

import AdminOverviewPage from "../pages/admin/AdminOverviewPage";
import AdminBatchesPage from "../pages/admin/AdminBatchesPage";
import AdminRecordsPage from "../pages/admin/AdminRecordsPage";
import AdminUsersPage from "../pages/admin/AdminUsersPage";
import AdminEvaluationsPage from "../pages/admin/AdminEvaluationsPage";
import AdminAnalyticsPage from "../pages/admin/AdminAnalyticsPage";
import AdminAuditLogsPage from "../pages/admin/AdminAuditLogsPage";

import RetailerBatchesPage from "../pages/retailer/RetailerBatchesPage";
import RetailerRecordsPage from "../pages/retailer/RetailerRecordsPage";
import RetailUnitsPage from "../pages/retailer/RetailUnitsPage";

import { useEffect } from "react";
import { expireSession } from "../api/axiosClient";


function getRole() {
  return (localStorage.getItem("role") || "").replace(/^ROLE_/, "");
}

function ProtectedRoute({ children }) {
  const token = localStorage.getItem("token");

  useEffect(() => {
    if (!token) return;

    try {
      const payload = JSON.parse(
        atob(
          token.split(".")[1]
            .replace(/-/g, "+")
            .replace(/_/g, "/")
        )
      );

      if (!payload.exp) return;

      const remainingMs = payload.exp * 1000 - Date.now();

      if (remainingMs <= 0) {
        expireSession();
        return;
      }

      const timer = window.setTimeout(
        expireSession,
        Math.min(remainingMs, 2_147_483_647)
      );
      return () => window.clearTimeout(timer);
    } catch {
      expireSession();
    }
  }, [token]);

  if (!token) {
    return <Navigate to="/login" replace />;
  }

  return children;
}

function RoleRoute({ allowedRoles }) {
  if (!allowedRoles.includes(getRole())) {
    return <Navigate to="/dashboard" replace />;
  }

  return <Outlet />;
}

function DashboardHome() {
  const homeByRole = {
    ADMIN: "/admin",
    PRODUCER: "/producer/batches",
    DISTRIBUTOR: "/distributor/batches",
    RETAILER: "/company-profile",
  };

  return (
    <Navigate
      to={homeByRole[getRole()] ?? "/login"}
      replace
    />
  );
}

export default function AppRoutes() {
  return (
    <Routes>
      <Route
        path="/"
        element={<Navigate to="/dashboard" replace />}
      />

      <Route path="/login" element={<LoginPage />} />
      <Route path="/register" element={<RegisterPage />} />

      {/* Trang công khai mở từ QR, không cần đăng nhập */}
      <Route
        path="/trace/batch/:batchCode"
        element={<TraceBatchPage />}
      />
      <Route
        path="/trace/retail/:retailCode"
        element={<TraceRetailUnitPage />}
      />

      {/* Các trang cần đăng nhập */}
      <Route
        element={
          <ProtectedRoute>
            <DashboardLayout />
          </ProtectedRoute>
        }
      >
        <Route
          path="/dashboard"
          element={<DashboardHome />}
        />

        <Route element={<RoleRoute allowedRoles={["ADMIN", "PRODUCER", "DISTRIBUTOR", "RETAILER"]} />}>
          <Route path="/notifications" element={<NotificationsPage />} />
        </Route>

        <Route element={<RoleRoute allowedRoles={["PRODUCER", "DISTRIBUTOR", "RETAILER"]} />}>
          <Route path="/wallet-anchor" element={<WalletAnchorPage />} />
          <Route path="/return-cases" element={<ReturnCaseList />} />
          <Route path="/return-cases/:batchId" element={<ReturnCaseDetail />} />
        </Route>

        {/* Admin */}
        <Route element={<RoleRoute allowedRoles={["ADMIN"]} />}>
          <Route
            path="/admin"
            element={<AdminOverviewPage />}
          />
          <Route
            path="/admin/batches"
            element={<AdminBatchesPage />}
          />
          <Route
            path="/admin/records"
            element={<AdminRecordsPage />}
          />
          <Route
            path="/admin/users"
            element={<AdminUsersPage />}
          />
          <Route
            path="/admin/evaluations"
            element={<AdminEvaluationsPage />}
          />
          <Route path="/admin/analytics" element={<AdminAnalyticsPage />} />
          <Route
            path="/admin/audit-logs"
            element={<AdminAuditLogsPage />}
          />
        </Route>

        {/* Producer */}
        <Route element={<RoleRoute allowedRoles={["PRODUCER"]} />}>
          <Route
            path="/producer/batches"
            element={<ProducerBatchesPage />}
          />
          <Route
            path="/producer/batches/:batchId/qr"
            element={<BatchQrPage />}
          />
          <Route
            path="/producer/partners"
            element={<ProducerPartnersPage />}
          />
        </Route>

        {/* Distributor */}
        <Route element={<RoleRoute allowedRoles={["DISTRIBUTOR"]} />}>
          <Route
            path="/distributor/batches"
            element={<DistributorBatchesPage />}
          />
          <Route
            path="/distributor/batches/:batchId"
            element={<DistributorJourneyPage />}
          />
          <Route
            path="/distributor/vehicles"
            element={<DistributorVehiclesPage />}
          />
        </Route>

        {/* Distributor và Retailer cập nhật hồ sơ công ty */}
        <Route
          element={
            <RoleRoute
              allowedRoles={["DISTRIBUTOR", "RETAILER"]}
            />
          }
        >
          <Route
            path="/company-profile"
            element={<CompanyProfilePage />}
          />
        </Route>

        {/* Retailer */}
        <Route
          path="/retailer/batches"
          element={<RetailerBatchesPage />}
        />
        <Route
          path="/retailer/batches/:batchId/records"
          element={<RetailerRecordsPage />}
        />
        <Route
          path="/retailer/retail-units"
          element={<RetailUnitsPage />}
        />
      </Route>

      <Route
        path="*"
        element={<Navigate to="/dashboard" replace />}
      />
    </Routes>
  );
}
