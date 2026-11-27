import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import TopAppBar from "../components/TopAppBar";
import BottomNavBar from "../components/BottomNavBar";
import { login } from "../services/authService";
import {
  clearPatientAuthHeader,
  createPatientRazorpayOrder,
  extractPaymentErrorMessage,
  getPatientAuthHeader,
  getPatientPaymentHistory,
  isPayableStatus,
  loadRazorpayCheckoutScript,
  setPatientAuthHeader,
  verifyPatientRazorpayPayment,
} from "../services/paymentService";

const STATUS_META = {
  REQUESTED: {
    label: "Requested",
    badge: "bg-amber-100 text-amber-800 border border-amber-200",
  },
  ORDER_CREATED: {
    label: "Order Created",
    badge: "bg-blue-100 text-blue-800 border border-blue-200",
  },
  PAID: {
    label: "Paid",
    badge: "bg-emerald-100 text-emerald-800 border border-emerald-200",
  },
  FAILED: {
    label: "Failed",
    badge: "bg-red-100 text-red-800 border border-red-200",
  },
  CANCELLED: {
    label: "Cancelled",
    badge: "bg-slate-100 text-slate-600 border border-slate-200",
  },
};

const formatRupees = (amountRupees, amountPaise) => {
  if (amountRupees !== undefined && amountRupees !== null) {
    return Number(amountRupees).toFixed(2);
  }
  if (amountPaise !== undefined && amountPaise !== null) {
    return (Number(amountPaise) / 100).toFixed(2);
  }
  return "0.00";
};

const formatDateTime = (value) => {
  if (!value) return null;
  const parsed = new Date(value);
  if (Number.isNaN(parsed.getTime())) return value;
  return parsed.toLocaleString();
};

export default function PaymentsScreen() {
  const navigate = useNavigate();

  const [payments, setPayments] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [statusBanner, setStatusBanner] = useState("");
  const [statusFilter, setStatusFilter] = useState("ALL");

  const [payingId, setPayingId] = useState(null);
  const [verifyingId, setVerifyingId] = useState(null);

  const [needsAuthVerify, setNeedsAuthVerify] = useState(false);
  const [verifyPassword, setVerifyPassword] = useState("");
  const [verifyingAuth, setVerifyingAuth] = useState(false);
  const [authVerifyError, setAuthVerifyError] = useState("");

  const loadPayments = useCallback(async () => {
    const activeIdentifier =
      localStorage.getItem("authIdentifier") || localStorage.getItem("email");
    if (!activeIdentifier) {
      clearPatientAuthHeader();
      setNeedsAuthVerify(true);
      setError("");
      return;
    }

    if (!getPatientAuthHeader()) {
      setNeedsAuthVerify(true);
      setError("");
      return;
    }

    setLoading(true);
    setError("");
    setNeedsAuthVerify(false);
    try {
      const res = await getPatientPaymentHistory();
      setPayments(Array.isArray(res.data) ? res.data : []);
    } catch (err) {
      if (err?.response?.status === 401) {
        clearPatientAuthHeader();
        setNeedsAuthVerify(true);
      }
      setError(
        extractPaymentErrorMessage(err, "Failed to load your payment history."),
      );
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadPayments();
  }, [loadPayments]);

  const handleVerifyPatientSession = async (e) => {
    e.preventDefault();
    setAuthVerifyError("");

    let cachedProfile = null;
    try {
      cachedProfile = JSON.parse(localStorage.getItem("profile") || "null");
    } catch {
      cachedProfile = null;
    }

    const identifier =
      cachedProfile?.email ||
      localStorage.getItem("email") ||
      localStorage.getItem("authIdentifier");

    if (!identifier) {
      setAuthVerifyError("Patient session not found. Please log in again.");
      return;
    }
    if (!verifyPassword) {
      setAuthVerifyError("Please enter your account password.");
      return;
    }

    setVerifyingAuth(true);
    try {
      const res = await login(identifier, verifyPassword);
      if (res.data?.role !== "PATIENT") {
        setAuthVerifyError("Only patient accounts can view and pay bills here.");
        return;
      }
      setPatientAuthHeader(res.data.email || identifier, verifyPassword);
      setVerifyPassword("");
      setNeedsAuthVerify(false);
      await loadPayments();
    } catch (err) {
      setAuthVerifyError(
        extractPaymentErrorMessage(err, "Invalid password. Please try again."),
      );
    } finally {
      setVerifyingAuth(false);
    }
  };

  const handlePayNow = async (payment) => {
    setError("");
    setStatusBanner("");
    setPayingId(payment.id);

    try {
      const orderRes = await createPatientRazorpayOrder(payment.id);
      const order = orderRes.data;

      const scriptLoaded = await loadRazorpayCheckoutScript();
      if (!scriptLoaded || !window.Razorpay) {
        throw new Error(
          "Unable to load Razorpay Checkout. Please check your internet connection.",
        );
      }

      const options = {
        key: order.keyId,
        amount: order.amount,
        currency: order.currency || "INR",
        name: "HealthVault",
        description:
          order.consultationNote ||
          `Consultation with Dr. ${order.doctorName || payment.doctorName}`,
        order_id: order.orderId,
        prefill: {
          name: order.patientName || "",
          email: order.patientEmail || "",
          contact: order.patientMobile || "",
        },
        notes: {
          paymentId: String(payment.id),
        },
        theme: {
          color: "#006a64",
        },
        handler: async (checkoutResponse) => {
          setVerifyingId(payment.id);
          setError("");
          try {
            await verifyPatientRazorpayPayment({
              paymentId: payment.id,
              razorpayOrderId: checkoutResponse.razorpay_order_id,
              razorpayPaymentId: checkoutResponse.razorpay_payment_id,
              razorpaySignature: checkoutResponse.razorpay_signature,
            });
            setStatusBanner(
              `Payment of ₹${formatRupees(payment.amountRupees, payment.amountPaise)} to Dr. ${payment.doctorName} verified successfully.`,
            );
            await loadPayments();
          } catch (verifyErr) {
            if (verifyErr?.response?.status === 401) {
              clearPatientAuthHeader();
              setNeedsAuthVerify(true);
            }
            setError(
              extractPaymentErrorMessage(
                verifyErr,
                "Payment verification failed. Please refresh or contact support.",
              ),
            );
            await loadPayments();
          } finally {
            setVerifyingId(null);
            setPayingId(null);
          }
        },
        modal: {
          ondismiss: async () => {
            setPayingId(null);
            setStatusBanner(
              "Checkout was closed before completion. You can resume payment anytime.",
            );
            await loadPayments();
          },
        },
      };

      const rzp = new window.Razorpay(options);
      rzp.on("payment.failed", async (failureResponse) => {
        const reason =
          failureResponse?.error?.description ||
          "Payment failed at Razorpay. Please try again.";
        setPayingId(null);
        setError(reason);
        await loadPayments();
      });

      rzp.open();
    } catch (err) {
      if (err?.response?.status === 401) {
        clearPatientAuthHeader();
        setNeedsAuthVerify(true);
      }
      setError(
        extractPaymentErrorMessage(
          err,
          err?.message || "Unable to initiate Razorpay checkout.",
        ),
      );
      setPayingId(null);
    }
  };

  const pendingPayments = payments.filter((p) => isPayableStatus(p.status));
  const filteredPayments =
    statusFilter === "ALL"
      ? payments
      : statusFilter === "PENDING"
        ? pendingPayments
        : payments.filter((p) => p.status === statusFilter);

  return (
    <div className="pb-32 bg-surface min-h-screen">
      <TopAppBar />

      <main className="mt-20 px-6 max-w-5xl mx-auto space-y-6">
        <section className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
          <div>
            <button
              type="button"
              onClick={() => navigate("/dashboard")}
              className="inline-flex items-center gap-1 text-xs font-bold text-primary hover:underline mb-2"
            >
              <span className="material-symbols-outlined text-sm">
                arrow_back
              </span>
              Back to Dashboard
            </button>
            <h1 className="font-headline font-extrabold text-3xl text-on-surface">
              Consultation Payments
            </h1>
            <p className="text-sm text-on-surface-variant mt-1">
              View payment requests and complete bills across all your doctors.
            </p>
          </div>

          {!needsAuthVerify && (
            <button
              type="button"
              onClick={loadPayments}
              disabled={loading}
              className="self-start sm:self-auto px-4 py-2 rounded-xl border border-outline-variant/30 bg-surface-container-lowest text-xs font-bold text-primary hover:bg-primary/5 disabled:opacity-50"
            >
              {loading ? "Refreshing..." : "Refresh"}
            </button>
          )}
        </section>

        {needsAuthVerify ? (
          <form
            onSubmit={handleVerifyPatientSession}
            className="bg-surface-container-lowest rounded-2xl p-6 border border-amber-200 shadow-sm space-y-4"
          >
            <div>
              <h2 className="font-headline font-bold text-lg text-on-surface">
                Verify Password to Access Payments
              </h2>
              <p className="text-sm text-on-surface-variant mt-1">
                Confirm your patient password to load payment requests and initiate secure Razorpay checkout.
              </p>
            </div>

            {authVerifyError && (
              <div className="p-3 rounded-xl bg-red-50 border border-red-200 text-sm text-red-700">
                {authVerifyError}
              </div>
            )}

            <div className="flex flex-col sm:flex-row gap-3">
              <input
                type="password"
                value={verifyPassword}
                onChange={(e) => setVerifyPassword(e.target.value)}
                placeholder="Enter your password"
                className="flex-1 rounded-xl border border-slate-200 px-4 py-3 text-sm bg-white focus:outline-none focus:ring-2 focus:ring-primary/20"
              />
              <button
                type="submit"
                disabled={verifyingAuth}
                className="px-6 py-3 rounded-xl bg-primary text-on-primary text-sm font-bold disabled:opacity-60"
              >
                {verifyingAuth ? "Verifying..." : "Unlock Payments"}
              </button>
            </div>
          </form>
        ) : (
          <>
            {error && (
              <div className="p-4 rounded-2xl bg-red-50 border border-red-200 text-sm text-red-700">
                {error}
              </div>
            )}

            {statusBanner && (
              <div className="p-4 rounded-2xl bg-emerald-50 border border-emerald-200 text-sm text-emerald-800">
                {statusBanner}
              </div>
            )}

            {/* Filter Pills */}
            <section className="flex flex-wrap gap-2">
              {[
                { key: "ALL", label: `All (${payments.length})` },
                { key: "PENDING", label: `Action Needed (${pendingPayments.length})` },
                {
                  key: "PAID",
                  label: `Paid (${payments.filter((p) => p.status === "PAID").length})`,
                },
                {
                  key: "FAILED",
                  label: `Failed (${payments.filter((p) => p.status === "FAILED").length})`,
                },
                {
                  key: "CANCELLED",
                  label: `Cancelled (${payments.filter((p) => p.status === "CANCELLED").length})`,
                },
              ].map((tab) => (
                <button
                  key={tab.key}
                  type="button"
                  onClick={() => setStatusFilter(tab.key)}
                  className={`px-4 py-2 rounded-full text-xs font-bold transition-colors ${
                    statusFilter === tab.key
                      ? "bg-primary text-on-primary"
                      : "bg-surface-container-lowest text-on-surface-variant border border-outline-variant/20 hover:bg-primary/5"
                  }`}
                >
                  {tab.label}
                </button>
              ))}
            </section>

            {/* Payments List */}
            {loading && payments.length === 0 ? (
              <div className="bg-surface-container-lowest rounded-2xl p-10 text-center text-sm text-on-surface-variant border border-outline-variant/15">
                Loading your payment requests and history...
              </div>
            ) : filteredPayments.length === 0 ? (
              <div className="bg-surface-container-lowest rounded-2xl p-10 text-center border border-outline-variant/15 space-y-2">
                <span className="material-symbols-outlined text-4xl text-primary">
                  payments
                </span>
                <p className="font-headline font-bold text-base text-on-surface">
                  No payments found
                </p>
                <p className="text-sm text-on-surface-variant">
                  {statusFilter === "ALL"
                    ? "Post-consultation payment requests from your doctors will appear here."
                    : "No transactions match the selected status filter."}
                </p>
              </div>
            ) : (
              <section className="grid grid-cols-1 md:grid-cols-2 gap-4">
                {filteredPayments.map((payment) => {
                  const meta = STATUS_META[payment.status] || {
                    label: payment.status,
                    badge: "bg-slate-100 text-slate-700",
                  };
                  const payable = isPayableStatus(payment.status);
                  const isBusy =
                    payingId === payment.id || verifyingId === payment.id;

                  return (
                    <div
                      key={payment.id}
                      className="bg-surface-container-lowest rounded-2xl p-6 clinical-shadow border border-outline-variant/15 flex flex-col justify-between gap-4"
                    >
                      <div className="space-y-3">
                        <div className="flex items-start justify-between gap-3">
                          <div>
                            <p className="text-xs font-bold uppercase tracking-wider text-on-surface-variant">
                              Dr. {payment.doctorName}
                            </p>
                            <p className="text-2xl font-headline font-extrabold text-on-surface mt-1">
                              ₹{formatRupees(payment.amountRupees, payment.amountPaise)}{" "}
                              <span className="text-xs font-semibold text-on-surface-variant">
                                {payment.currency || "INR"}
                              </span>
                            </p>
                          </div>
                          <span
                            className={`px-3 py-1 rounded-full text-xs font-bold ${meta.badge}`}
                          >
                            {meta.label}
                          </span>
                        </div>

                        <p className="text-sm text-on-surface">
                          {payment.consultationNote || "Post-consultation fee"}
                        </p>

                        <div className="text-xs text-on-surface-variant space-y-1 pt-1 border-t border-outline-variant/10">
                          <p>
                            <b>Requested:</b>{" "}
                            {formatDateTime(payment.createdAt) || "—"}
                          </p>
                          {payment.paidAt && (
                            <p className="text-emerald-700">
                              <b>Paid:</b> {formatDateTime(payment.paidAt)}
                            </p>
                          )}
                          {payment.razorpayPaymentId && (
                            <p>
                              <b>Transaction ID:</b> {payment.razorpayPaymentId}
                            </p>
                          )}
                          {payment.failureReason && (
                            <p className="text-red-600">
                              <b>Reason:</b> {payment.failureReason}
                            </p>
                          )}
                        </div>
                      </div>

                      {payable && (
                        <button
                          type="button"
                          onClick={() => handlePayNow(payment)}
                          disabled={isBusy}
                          className="w-full py-3 rounded-xl bg-primary text-on-primary font-headline font-bold text-sm shadow-md shadow-primary/15 hover:opacity-95 disabled:opacity-60 transition-opacity"
                        >
                          {verifyingId === payment.id
                            ? "Verifying Payment..."
                            : payingId === payment.id
                              ? "Opening Razorpay..."
                              : payment.status === "FAILED"
                                ? "Pay Now (Retry)"
                                : payment.status === "ORDER_CREATED"
                                  ? "Pay Now (Resume)"
                                  : "Pay Now"}
                        </button>
                      )}
                    </div>
                  );
                })}
              </section>
            )}
          </>
        )}
      </main>

      <BottomNavBar activeTab="dashboard" />
    </div>
  );
}
