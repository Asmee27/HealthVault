import axios from "axios";

const AUTH_STORAGE_KEY = "doctorBasicAuth";

const getBaseUrl = (overrideBaseUrl) =>
  overrideBaseUrl ?? import.meta.env?.VITE_API_BASE_URL ?? "";

export const encodeBasicAuth = (identifier, password) => {
  const bytes = new TextEncoder().encode(`${identifier}:${password}`);
  let binary = "";
  for (let i = 0; i < bytes.length; i += 1) {
    binary += String.fromCharCode(bytes[i]);
  }
  return `Basic ${btoa(binary)}`;
};

export const setDoctorAuthHeader = (identifier, password) => {
  if (typeof sessionStorage === "undefined") return;
  sessionStorage.setItem(AUTH_STORAGE_KEY, encodeBasicAuth(identifier, password));
};

export const getDoctorAuthHeader = () => {
  if (typeof sessionStorage === "undefined") return null;
  return sessionStorage.getItem(AUTH_STORAGE_KEY);
};

export const clearDoctorAuthHeader = () => {
  if (typeof sessionStorage === "undefined") return;
  sessionStorage.removeItem(AUTH_STORAGE_KEY);
};

export const validatePaymentRequestInput = ({ amountRupees, consultationNote }) => {
  const rawAmount = String(amountRupees ?? "").trim();
  if (!rawAmount) {
    return "Please enter a consultation fee in rupees.";
  }

  if (!/^\d+(\.\d{1,2})?$/.test(rawAmount)) {
    return "Enter a valid positive amount with up to 2 decimal places.";
  }

  const parsed = Number(rawAmount);
  if (!Number.isFinite(parsed) || parsed <= 0) {
    return "Consultation fee must be greater than zero.";
  }

  if (consultationNote && consultationNote.trim().length > 500) {
    return "Consultation note cannot exceed 500 characters.";
  }

  return null;
};

export const extractPaymentErrorMessage = (error, fallbackMessage) => {
  const status = error?.response?.status;
  const data = error?.response?.data;

  if (status === 401) {
    return "Doctor authentication is required or expired. Please verify your password.";
  }

  if (typeof data === "string" && data.trim()) {
    return data;
  }

  if (data && typeof data === "object" && typeof data.message === "string" && data.message.trim()) {
    return data.message;
  }

  return fallbackMessage;
};

const buildAuthConfig = () => {
  const authHeader = getDoctorAuthHeader();
  if (!authHeader) {
    const authError = new Error("Doctor authentication required");
    authError.response = { status: 401 };
    throw authError;
  }
  return {
    headers: {
      Authorization: authHeader,
    },
  };
};

export const createDoctorPaymentRequest = async (
  { qrToken, amountRupees, consultationNote },
  baseUrl,
) => {
  const url = `${getBaseUrl(baseUrl)}/api/payments/doctor/requests`;
  const payload = {
    qrToken,
    amountRupees: Number(String(amountRupees).trim()),
    consultationNote: consultationNote ? consultationNote.trim() : "",
  };
  return axios.post(url, payload, buildAuthConfig());
};

export const getDoctorPatientPayments = async (qrToken, baseUrl) => {
  const url = `${getBaseUrl(baseUrl)}/api/payments/doctor/patients/${encodeURIComponent(qrToken)}`;
  return axios.get(url, buildAuthConfig());
};

export const cancelDoctorPaymentRequest = async (paymentId, baseUrl) => {
  const url = `${getBaseUrl(baseUrl)}/api/payments/doctor/requests/${paymentId}/cancel`;
  return axios.post(url, {}, buildAuthConfig());
};
