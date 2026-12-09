import axios from "axios";
import { API_ROOT } from "./baseUrl";

const API_BASE_URL = `${API_ROOT}/auth`;

export const registerApi = (data) => {
  return axios.post(`${API_BASE_URL}/register`, data);
};

export const loginApi = (data) => {
  return axios.post(`${API_BASE_URL}/login`, data);
};