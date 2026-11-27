import axios from "axios";

const AUTH_STORAGE_KEY = "patientBasicAuth";
const RAZORPAY_SCRIPT_URL = "https://checkout.razorpay.com/v1/checkout.js";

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

export const setPatientAuthHeader = (identifier, password) => {
  if (typeof sessionStorage === "undefined") return;
  sessionStorage.setItem(AUTH_STORAGE_KEY, encodeBasicAuth(identifier, password));
};

export const getPatientAuthHeader = () => {
  if (typeof sessionStorage === "undefined") return null;
  return sessionStorage.getItem(AUTH_STORAGE_KEY);
};

export const clearPatientAuthHeader = () => {
  if (typeof sessionStorage === "undefined") return;
  sessionStorage.removeItem(AUTH_STORAGE_KEY);
};

export const isPayableStatus = (status) =>
  status === "REQUESTED" || status === "ORDER_CREATED" || status === "FAILED";

export const extractPaymentErrorMessage = (error, fallbackMessage) => {
  const status = error?.response?.status;
  const data = error?.response?.data;

  if (status === 401) {
    return "Patient authentication is required or expired. Please verify your password.";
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
  const authHeader = getPatientAuthHeader();
  if (!authHeader) {
    const authError = new Error("Patient authentication required");
    authError.response = { status: 401 };
    throw authError;
  }
  return {
    headers: {
      Authorization: authHeader,
    },
  };
};

export const getPatientPaymentHistory = async (baseUrl) => {
  const url = `${getBaseUrl(baseUrl)}/api/payments/patient/history`;
  return axios.get(url, buildAuthConfig());
};

export const createPatientRazorpayOrder = async (paymentId, baseUrl) => {
  const url = `${getBaseUrl(baseUrl)}/api/payments/patient/${paymentId}/create-order`;
  return axios.post(url, {}, buildAuthConfig());
};

export const verifyPatientRazorpayPayment = async (
  { paymentId, razorpayOrderId, razorpayPaymentId, razorpaySignature },
  baseUrl,
) => {
  const url = `${getBaseUrl(baseUrl)}/api/payments/patient/verify`;
  return axios.post(
    url,
    {
      paymentId,
      razorpayOrderId,
      razorpayPaymentId,
      razorpaySignature,
    },
    buildAuthConfig(),
  );
};

export const loadRazorpayCheckoutScript = () => {
  if (typeof window === "undefined") {
    return Promise.resolve(false);
  }
  if (window.Razorpay) {
    return Promise.resolve(true);
  }

  return new Promise((resolve) => {
    const existing = document.querySelector(`script[src="${RAZORPAY_SCRIPT_URL}"]`);
    if (existing) {
      existing.addEventListener("load", () => resolve(Boolean(window.Razorpay)), { once: true });
      existing.addEventListener("error", () => resolve(false), { once: true });
      return;
    }

    const script = document.createElement("script");
    script.src = RAZORPAY_SCRIPT_URL;
    script.async = true;
    script.onload = () => resolve(Boolean(window.Razorpay));
    script.onerror = () => resolve(false);
    document.body.appendChild(script);
  });
};
