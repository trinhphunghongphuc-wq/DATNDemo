import axios from "axios";
import { API_ROOT } from "./baseUrl";

const API_BASE_URL = `${API_ROOT}/dashboard`;

export const getDashboardSummary = () => {
  const token = localStorage.getItem("token");

  return axios.get(`${API_BASE_URL}/summary`, {
    headers: {
      Authorization: `Bearer ${token}`,
    },
  });
};