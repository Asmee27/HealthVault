import test from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import {
  cancelDoctorPaymentRequest,
  clearDoctorAuthHeader,
  createDoctorPaymentRequest,
  encodeBasicAuth,
  extractPaymentErrorMessage,
  getDoctorAuthHeader,
  getDoctorPatientPayments,
  setDoctorAuthHeader,
  validatePaymentRequestInput,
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

        if (req.method === "POST" && req.url === "/api/payments/doctor/requests") {
          res.statusCode = 201;
          res.end(
            JSON.stringify({
              id: 101,
              doctorId: 10,
              doctorName: "Dr. Meera Nair",
              patientId: 20,
              patientName: "Aarav Kulkarni",
              amountPaise: Math.round(parsedBody.amountRupees * 100),
              amountRupees: parsedBody.amountRupees,
              currency: "INR",
              consultationNote: parsedBody.consultationNote,
              status: "REQUESTED",
              createdAt: "2026-11-27T20:30:00",
            }),
          );
          return;
        }

        if (req.method === "GET" && req.url === "/api/payments/doctor/patients/qr-token-20") {
          res.statusCode = 200;
          res.end(
            JSON.stringify([
              {
                id: 101,
                doctorId: 10,
                doctorName: "Dr. Meera Nair",
                patientId: 20,
                patientName: "Aarav Kulkarni",
                amountPaise: 50000,
                amountRupees: 500.0,
                currency: "INR",
                consultationNote: "Consultation fee",
                status: "REQUESTED",
                createdAt: "2026-11-27T20:30:00",
              },
            ]),
          );
          return;
        }

        if (req.method === "POST" && req.url === "/api/payments/doctor/requests/101/cancel") {
          res.statusCode = 200;
          res.end(
            JSON.stringify({
              id: 101,
              doctorId: 10,
              doctorName: "Dr. Meera Nair",
              patientId: 20,
              patientName: "Aarav Kulkarni",
              amountPaise: 50000,
              amountRupees: 500.0,
              currency: "INR",
              consultationNote: "Consultation fee",
              status: "CANCELLED",
              createdAt: "2026-11-27T20:30:00",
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

test("validatePaymentRequestInput rejects invalid amounts and long notes", () => {
  assert.ok(validatePaymentRequestInput({ amountRupees: "", consultationNote: "" }));
  assert.ok(validatePaymentRequestInput({ amountRupees: "0", consultationNote: "" }));
  assert.ok(validatePaymentRequestInput({ amountRupees: "-100", consultationNote: "" }));
  assert.ok(validatePaymentRequestInput({ amountRupees: "12.345", consultationNote: "" }));
  assert.ok(
    validatePaymentRequestInput({
      amountRupees: "250",
      consultationNote: "x".repeat(501),
    }),
  );

  assert.equal(validatePaymentRequestInput({ amountRupees: "500", consultationNote: "" }), null);
  assert.equal(
    validatePaymentRequestInput({ amountRupees: "499.50", consultationNote: "Follow up" }),
    null,
  );
});

test("missing doctor auth header rejects payment calls before sending request", async () => {
  clearDoctorAuthHeader();
  assert.equal(getDoctorAuthHeader(), null);

  await assert.rejects(
    () =>
      createDoctorPaymentRequest(
        { qrToken: "qr-token-20", amountRupees: "500", consultationNote: "Fee" },
        "http://127.0.0.1:9999",
      ),
    (err) => err?.response?.status === 401,
  );
});

test("doctor payment request creation, history retrieval, and cancellation", async () => {
  const { server, requests, baseUrl } = await startMockBackend();

  try {
    setDoctorAuthHeader("meera@hvault.test", "Pass@123");
    const expectedAuth = encodeBasicAuth("meera@hvault.test", "Pass@123");
    assert.equal(getDoctorAuthHeader(), expectedAuth);

    const createRes = await createDoctorPaymentRequest(
      {
        qrToken: "qr-token-20",
        amountRupees: "500.00",
        consultationNote: "  Consultation fee  ",
      },
      baseUrl,
    );
    assert.equal(createRes.status, 201);
    assert.equal(createRes.data.status, "REQUESTED");
    assert.equal(createRes.data.amountPaise, 50000);
    assert.equal(requests[0].authorization, expectedAuth);
    assert.equal(requests[0].body.qrToken, "qr-token-20");
    assert.equal(requests[0].body.amountRupees, 500);
    assert.equal(requests[0].body.consultationNote, "Consultation fee");
    assert.equal("doctorId" in requests[0].body, false);

    const historyRes = await getDoctorPatientPayments("qr-token-20", baseUrl);
    assert.equal(historyRes.status, 200);
    assert.equal(historyRes.data.length, 1);
    assert.equal(historyRes.data[0].id, 101);
    assert.equal(requests[1].authorization, expectedAuth);

    const cancelRes = await cancelDoctorPaymentRequest(101, baseUrl);
    assert.equal(cancelRes.status, 200);
    assert.equal(cancelRes.data.status, "CANCELLED");
    assert.equal(requests[2].authorization, expectedAuth);
  } finally {
    clearDoctorAuthHeader();
    await new Promise((resolve) => server.close(resolve));
  }
});

test("extractPaymentErrorMessage maps 401 and API error payloads cleanly", () => {
  assert.match(
    extractPaymentErrorMessage({ response: { status: 401 } }, "Fallback"),
    /authentication/i,
  );
  assert.equal(
    extractPaymentErrorMessage(
      { response: { status: 409, data: { message: "Paid payments cannot be cancelled" } } },
      "Fallback",
    ),
    "Paid payments cannot be cancelled",
  );
  assert.equal(extractPaymentErrorMessage(new Error("Network"), "Fallback"), "Fallback");
});
