import test from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import {
  clearPatientAuthHeader,
  createPatientRazorpayOrder,
  encodeBasicAuth,
  extractPaymentErrorMessage,
  getPatientAuthHeader,
  getPatientPaymentHistory,
  isPayableStatus,
  setPatientAuthHeader,
  verifyPatientRazorpayPayment,
} from "./paymentService.js";

const createMemoryStorage = () => {
  const store = new Map();
  return {
    getItem: (key) => (store.has(key) ? store.get(key) : null),
    setItem: (key, val) => store.set(key, String(val)),
    removeItem: (key) => store.delete(key),
    clear: () => store.clear(),
  };
};

globalThis.sessionStorage = createMemoryStorage();

const startMockBackend = () =>
  new Promise((resolve) => {
    const requests = [];
    const server = http.createServer((req, res) => {
      let body = "";
      req.on("data", (chunk) => {
        body += chunk;
      });
      req.on("end", () => {
        const parsedBody = body ? JSON.parse(body) : null;
        requests.push({
          method: req.method,
          url: req.url,
          authorization: req.headers.authorization,
          body: parsedBody,
        });

        res.setHeader("Content-Type", "application/json");

        if (!req.headers.authorization?.startsWith("Basic ")) {
          res.statusCode = 401;
          res.end(JSON.stringify({ message: "Unauthorized" }));
          return;
        }

        if (req.method === "GET" && req.url === "/api/payments/patient/history") {
          res.statusCode = 200;
          res.end(
            JSON.stringify([
              {
                id: 101,
                doctorId: 10,
                doctorName: "Meera Nair",
                patientId: 20,
                patientName: "Aarav Kulkarni",
                amountPaise: 50000,
                amountRupees: 500.0,
                currency: "INR",
                consultationNote: "Dermatology consult",
                status: "REQUESTED",
                createdAt: "2026-11-27T20:30:00",
              },
              {
                id: 102,
                doctorId: 11,
                doctorName: "Rohan Mehta",
                patientId: 20,
                patientName: "Aarav Kulkarni",
                amountPaise: 75000,
                amountRupees: 750.0,
                currency: "INR",
                consultationNote: "Cardiology review",
                status: "PAID",
                razorpayOrderId: "order_102",
                razorpayPaymentId: "pay_102",
                createdAt: "2026-11-26T12:00:00",
                paidAt: "2026-11-26T12:02:00",
              },
            ]),
          );
          return;
        }

        if (req.method === "POST" && req.url === "/api/payments/patient/101/create-order") {
          res.statusCode = 200;
          res.end(
            JSON.stringify({
              paymentId: 101,
              orderId: "order_rzp_101",
              amount: 50000,
              amountRupees: 500.0,
              currency: "INR",
              keyId: "rzp_test_public_only",
              consultationNote: "Dermatology consult",
              status: "ORDER_CREATED",
              doctorId: 10,
              doctorName: "Meera Nair",
              patientId: 20,
              patientName: "Aarav Kulkarni",
              patientEmail: "aarav@hvault.test",
              patientMobile: "9000000003",
            }),
          );
          return;
        }

        if (req.method === "POST" && req.url === "/api/payments/patient/verify") {
          res.statusCode = 200;
          res.end(
            JSON.stringify({
              id: parsedBody.paymentId,
              doctorId: 10,
              doctorName: "Meera Nair",
              patientId: 20,
              patientName: "Aarav Kulkarni",
              amountPaise: 50000,
              amountRupees: 500.0,
              currency: "INR",
              status: "PAID",
              razorpayOrderId: parsedBody.razorpayOrderId,
              razorpayPaymentId: parsedBody.razorpayPaymentId,
              paidAt: "2026-11-27T20:42:00",
            }),
          );
          return;
        }

        res.statusCode = 404;
        res.end(JSON.stringify({ message: "Not found" }));
      });
    });

    server.listen(0, "127.0.0.1", () => {
      const address = server.address();
      resolve({
        server,
        requests,
        baseUrl: `http://127.0.0.1:${address.port}`,
      });
    });
  });

test("isPayableStatus allows REQUESTED, ORDER_CREATED, and FAILED only", () => {
  assert.equal(isPayableStatus("REQUESTED"), true);
  assert.equal(isPayableStatus("ORDER_CREATED"), true);
  assert.equal(isPayableStatus("FAILED"), true);
  assert.equal(isPayableStatus("PAID"), false);
  assert.equal(isPayableStatus("CANCELLED"), false);
});

test("missing patient auth header rejects payment API calls before network", async () => {
  clearPatientAuthHeader();
  assert.equal(getPatientAuthHeader(), null);

  await assert.rejects(
    () => getPatientPaymentHistory("http://127.0.0.1:9999"),
    (err) => err?.response?.status === 401,
  );
  await assert.rejects(
    () => createPatientRazorpayOrder(101, "http://127.0.0.1:9999"),
    (err) => err?.response?.status === 401,
  );
});

test("patient history across doctors, Razorpay order creation, and verification", async () => {
  const { server, requests, baseUrl } = await startMockBackend();

  try {
    setPatientAuthHeader("aarav@hvault.test", "Patient@123");
    const expectedAuth = encodeBasicAuth("aarav@hvault.test", "Patient@123");
    assert.equal(getPatientAuthHeader(), expectedAuth);

    const historyRes = await getPatientPaymentHistory(baseUrl);
    assert.equal(historyRes.status, 200);
    assert.equal(historyRes.data.length, 2);
    assert.equal(historyRes.data[0].doctorId, 10);
    assert.equal(historyRes.data[1].doctorId, 11);
    assert.equal(requests[0].authorization, expectedAuth);

    const orderRes = await createPatientRazorpayOrder(101, baseUrl);
    assert.equal(orderRes.status, 200);
    assert.equal(orderRes.data.orderId, "order_rzp_101");
    assert.equal(orderRes.data.keyId, "rzp_test_public_only");
    assert.equal("keySecret" in orderRes.data, false);
    assert.equal("webhookSecret" in orderRes.data, false);
    assert.equal(requests[1].authorization, expectedAuth);

    const verifyRes = await verifyPatientRazorpayPayment(
      {
        paymentId: 101,
        razorpayOrderId: "order_rzp_101",
        razorpayPaymentId: "pay_rzp_101",
        razorpaySignature: "sig_rzp_101",
      },
      baseUrl,
    );
    assert.equal(verifyRes.status, 200);
    assert.equal(verifyRes.data.status, "PAID");
    assert.equal(verifyRes.data.razorpayPaymentId, "pay_rzp_101");
    assert.equal("patientId" in requests[2].body, false);
  } finally {
    clearPatientAuthHeader();
    await new Promise((resolve) => server.close(resolve));
  }
});

test("extractPaymentErrorMessage formats 401 and server error messages", () => {
  assert.match(
    extractPaymentErrorMessage({ response: { status: 401 } }, "Fallback"),
    /authentication/i,
  );
  assert.equal(
    extractPaymentErrorMessage(
      { response: { status: 400, data: { message: "Invalid Razorpay payment signature" } } },
      "Fallback",
    ),
    "Invalid Razorpay payment signature",
  );
  assert.equal(extractPaymentErrorMessage(new Error("Network"), "Fallback"), "Fallback");
});
