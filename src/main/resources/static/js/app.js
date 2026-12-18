(() => {
  const SESSION_KEY = "paylink.session";

  const $ = (id) => document.getElementById(id);

  const loadSession = () => {
    try {
      const raw = sessionStorage.getItem(SESSION_KEY);
      return raw ? JSON.parse(raw) : null;
    } catch {
      return null;
    }
  };

  const saveSession = (data) => {
    sessionStorage.setItem(SESSION_KEY, JSON.stringify(data));
  };

  const clearSession = () => {
    sessionStorage.removeItem(SESSION_KEY);
  };

  const requireSession = () => {
    const session = loadSession();
    if (!session || !session.token) {
      window.location.replace("login.html");
      return null;
    }
    const chip = $("account-chip");
    if (chip) {
      chip.textContent = `${session.verificationLevel || "BASIC"} | ${session.status || "ACTIVE"}`;
    }
    return session;
  };

  const showNotice = (id, text, kind = "") => {
    const element = $(id);
    if (!element) {
      return;
    }
    element.textContent = text;
    element.className = `notice ${kind}`.trim();
  };

  const errorMessage = (result) => {
    if (!result.data) {
      return `Request failed (HTTP ${result.status ?? "network error"})`;
    }
    if (typeof result.data === "string") {
      return result.data;
    }
    const code = result.data.code ? `${result.data.code}: ` : "";
    const message = result.data.message || result.data.error || "";
    return `${code}${message || `HTTP ${result.status}`}`.trim();
  };

  const api = async (method, path, options = {}) => {
    const { body, headers = {}, auth = true } = options;
    const requestHeaders = { Accept: "application/json", ...headers };
    if (body !== undefined) {
      requestHeaders["Content-Type"] = "application/json";
    }
    if (auth) {
      const session = loadSession();
      if (session && session.token) {
        requestHeaders.Authorization = `Bearer ${session.token}`;
      }
    }
    let response;
    try {
      response = await fetch(path, {
        method,
        headers: requestHeaders,
        body: body === undefined ? undefined : JSON.stringify(body),
      });
    } catch (error) {
      return {
        ok: false,
        status: null,
        data: { code: "NETWORK_ERROR", message: String(error) },
      };
    }
    const raw = await response.text();
    let data = null;
    if (raw) {
      try {
        data = JSON.parse(raw);
      } catch {
        data = raw;
      }
    }
    if (response.status === 401 && auth && document.body.dataset.auth === "required") {
      clearSession();
      window.location.replace("login.html");
    }
    return { ok: response.ok, status: response.status, data };
  };

  const newIdempotencyKey = () => {
    const value =
      typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
        ? crypto.randomUUID()
        : `${Date.now()}-${Math.random().toString(16).slice(2)}`;
    return `web-ui-${value}`;
  };

  const setupLogout = () => {
    document.querySelectorAll("[data-logout]").forEach((button) => {
      button.addEventListener("click", () => {
        clearSession();
        window.location.href = "index.html";
      });
    });
  };

  const initLogin = () => {
    const form = $("login-form");
    const params = new URLSearchParams(window.location.search);
    const email = params.get("email");
    if (email && form.elements.email) {
      form.elements.email.value = email;
    }
    if (params.get("registered") === "1") {
      showNotice("login-notice", "Account created. Please sign in.", "ok");
    }
    form.addEventListener("submit", async (event) => {
      event.preventDefault();
      const body = Object.fromEntries(new FormData(form).entries());
      showNotice("login-notice", "Signing in...");
      const result = await api("POST", "/api/v1/auth/login", { body, auth: false });
      form.elements.password.value = "";
      if (!result.ok) {
        showNotice("login-notice", errorMessage(result), "err");
        return;
      }
      saveSession({
        token: result.data.accessToken,
        accountId: result.data.accountId,
        verificationLevel: result.data.verificationLevel,
        status: result.data.status,
      });
      window.location.href = "dashboard.html";
    });
  };

  const initRegister = () => {
    const form = $("register-form");
    form.addEventListener("submit", async (event) => {
      event.preventDefault();
      const body = Object.fromEntries(new FormData(form).entries());
      showNotice("register-notice", "Creating account...");
      const result = await api("POST", "/api/v1/auth/register", { body, auth: false });
      form.elements.password.value = "";
      if (!result.ok) {
        showNotice("register-notice", errorMessage(result), "err");
        return;
      }
      window.location.href = `login.html?registered=1&email=${encodeURIComponent(body.email)}`;
    });
  };

  const renderTransactions = (transactions) => {
    const body = $("transactions-body");
    if (!body) {
      return;
    }
    body.replaceChildren();
    if (!transactions || transactions.length === 0) {
      const row = document.createElement("tr");
      const cell = document.createElement("td");
      cell.colSpan = 4;
      cell.className = "hint";
      cell.textContent = "No transactions yet.";
      row.appendChild(cell);
      body.appendChild(row);
      return;
    }
    for (const item of transactions) {
      const row = document.createElement("tr");
      for (const value of [item.reference, item.type, item.amount, item.time]) {
        const cell = document.createElement("td");
        cell.textContent = value ?? "-";
        row.appendChild(cell);
      }
      body.appendChild(row);
    }
  };

  const refreshWallet = async () => {
    showNotice("wallet-notice", "Loading wallet...");
    const wallet = await api("GET", "/api/v1/wallet");
    if (!wallet.ok) {
      showNotice("wallet-notice", errorMessage(wallet), "err");
      return;
    }
    $("wallet-available").textContent = `${wallet.data.available} ${wallet.data.currency}`;
    $("wallet-held").textContent = `${wallet.data.held} ${wallet.data.currency}`;
    $("wallet-currency").textContent = wallet.data.currency;
    const transactions = await api("GET", "/api/v1/wallet/transactions?page=0&size=20");
    if (!transactions.ok) {
      showNotice("wallet-notice", errorMessage(transactions), "err");
      return;
    }
    renderTransactions(transactions.data.content);
    showNotice("wallet-notice", "Wallet updated.", "ok");
  };

  const updateAccountPanel = (session) => {
    $("account-id").textContent = session.accountId || "-";
    $("account-status").textContent = session.status || "ACTIVE";
    const level = $("account-level");
    level.textContent = session.verificationLevel || "-";
    level.className = session.verificationLevel === "VERIFIED" ? "badge ok" : "badge warn";
    const verifyButton = $("verify-button");
    verifyButton.disabled = session.verificationLevel === "VERIFIED";
    if (verifyButton.disabled) {
      verifyButton.textContent = "Verified";
    }
  };

  const initDashboard = () => {
    const session = requireSession();
    if (!session) {
      return;
    }
    updateAccountPanel(session);
    $("verify-button").addEventListener("click", async () => {
      showNotice("verify-notice", "Verifying...");
      const result = await api("POST", "/api/v1/me/verification", {
        body: { mockId: "demo-verified-id" },
      });
      if (result.ok) {
        session.verificationLevel = result.data.verificationLevel;
        saveSession(session);
        updateAccountPanel(session);
        const chip = $("account-chip");
        if (chip) {
          chip.textContent = `${session.verificationLevel} | ${session.status}`;
        }
        showNotice("verify-notice", "Your account is now VERIFIED.", "ok");
      } else if (result.data && result.data.code === "ALREADY_VERIFIED") {
        session.verificationLevel = "VERIFIED";
        saveSession(session);
        updateAccountPanel(session);
        showNotice("verify-notice", "Your account was already VERIFIED.", "ok");
      } else {
        showNotice("verify-notice", errorMessage(result), "err");
      }
    });
    $("refresh-wallet").addEventListener("click", refreshWallet);
    refreshWallet();
  };

  const initTopup = () => {
    const session = requireSession();
    if (!session) {
      return;
    }
    let idempotencyKey = newIdempotencyKey();
    const form = $("topup-form");
    form.addEventListener("submit", async (event) => {
      event.preventDefault();
      const amount = form.elements.amount.value.trim();
      const paymentToken = form.elements.paymentToken.value;
      showNotice("topup-notice", "Submitting top-up...");
      const result = await api("POST", "/api/v1/wallet/topups/card", {
        body: { amount, paymentToken },
        headers: { "Idempotency-Key": idempotencyKey },
      });
      if (result.status !== null) {
        idempotencyKey = newIdempotencyKey();
      }
      if (!result.ok) {
        showNotice("topup-notice", errorMessage(result), "err");
        return;
      }
      showNotice(
        "topup-notice",
        `Top-up ${result.data.status}: ${result.data.amount} EGP added to your wallet.`,
        "ok",
      );
    });
  };

  const loadBillers = async () => {
    showNotice("billers-notice", "Loading billers...");
    const result = await api("GET", "/api/v1/billers");
    if (!result.ok) {
      showNotice("billers-notice", errorMessage(result), "err");
      return;
    }
    const list = $("billers-list");
    list.replaceChildren();
    $("services-list").replaceChildren();
    if (!result.data.length) {
      showNotice("billers-notice", "No active billers available.", "warn");
      return;
    }
    for (const biller of result.data) {
      const button = document.createElement("button");
      button.type = "button";
      button.className = "biller-button";
      const name = document.createElement("strong");
      name.textContent = biller.name;
      const code = document.createElement("span");
      code.textContent = biller.code;
      button.append(name, code);
      button.addEventListener("click", () => loadServices(biller, button));
      list.appendChild(button);
    }
    showNotice("billers-notice", "Choose a biller to view its services.", "ok");
  };

  const loadServices = async (biller, button) => {
    document
      .querySelectorAll(".biller-button")
      .forEach((item) => item.classList.remove("active"));
    button.classList.add("active");
    showNotice("billers-notice", `Loading services for ${biller.name}...`);
    const result = await api(
      "GET",
      `/api/v1/billers/${encodeURIComponent(biller.code)}/services`,
    );
    if (!result.ok) {
      showNotice("billers-notice", errorMessage(result), "err");
      return;
    }
    const container = $("services-list");
    container.replaceChildren();
    if (!result.data.length) {
      showNotice("billers-notice", `${biller.name} has no active services.`, "warn");
      return;
    }
    for (const service of result.data) {
      const card = document.createElement("div");
      card.className = "service";
      const title = document.createElement("h3");
      title.textContent = `${service.name} (${service.code})`;
      card.appendChild(title);
      const meta = document.createElement("p");
      meta.textContent = `${service.category} | ${service.minAmount} - ${service.maxAmount} ${service.currency} | ${service.inquirySupported ? "Bill inquiry supported" : "Bill inquiry not supported"}`;
      card.appendChild(meta);
      const fields = document.createElement("div");
      fields.className = "field-chips";
      for (const field of service.fields || []) {
        const chip = document.createElement("span");
        chip.className = "field-chip";
        chip.textContent = `${field.fieldCode}${field.required ? " (required)" : ""}`;
        fields.appendChild(chip);
      }
      card.appendChild(fields);
      container.appendChild(card);
    }
    showNotice("billers-notice", `${biller.name}: ${result.data.length} service(s).`, "ok");
  };

  const initBillers = () => {
    if (!requireSession()) {
      return;
    }
    $("refresh-billers").addEventListener("click", loadBillers);
    loadBillers();
  };

  const renderDetails = (id, rows) => {
    const list = $(id);
    if (!list) {
      return;
    }
    list.replaceChildren();
    for (const [label, value] of rows) {
      const term = document.createElement("dt");
      term.textContent = label;
      const detail = document.createElement("dd");
      detail.textContent = value ?? "-";
      list.append(term, detail);
    }
  };

  const initPayBill = () => {
    const session = requireSession();
    if (!session) {
      return;
    }

    const form = $("pay-bill-form");
    const billerSelect = $("biller-select");
    const serviceSelect = $("service-select");
    const serviceFields = $("service-fields");
    const inquiryButton = $("inquiry-submit");
    const payButton = $("pay-submit");
    const refreshStatusButton = $("refresh-status");
    const TERMINAL_STATUSES = new Set(["Completed", "Failed", "Refunded", "Rejected"]);
    const MAX_POLL_ATTEMPTS = 30;

    let servicesByCode = new Map();
    let activeFieldInputs = [];
    let currentQuote = null;
    let currentPaymentKey = null;
    let currentReference = null;
    let pollAttempts = 0;
    let pollTimer = null;

    const stopPolling = () => {
      if (pollTimer !== null) {
        clearTimeout(pollTimer);
        pollTimer = null;
      }
    };

    const failureSuffix = (data) => {
      const parts = [];
      if (data.failureCode) {
        parts.push(data.failureCode);
      }
      if (data.reason) {
        parts.push(data.reason);
      }
      return parts.length ? ` (${parts.join(": ")})` : "";
    };

    const statusMessage = (status, data) => {
      switch (status) {
        case "Completed":
          return {
            text: "Payment completed. The bill amount and fee were captured from your wallet.",
            kind: "ok",
          };
        case "Failed":
          return {
            text: `Biller refused the payment${failureSuffix(data)}. The held amount is being released back to your wallet.`,
            kind: "err",
          };
        case "Refunded":
          return {
            text: `Payment was refused and the held amount was returned to your wallet${failureSuffix(data)}.`,
            kind: "warn",
          };
        case "Rejected":
          return {
            text: `Payment was rejected before being sent to the biller${failureSuffix(data)}. No funds were held.`,
            kind: "err",
          };
        case "Unknown":
          return {
            text: "The biller has not confirmed the payment yet. The held amount stays held while PayLink retries the status check.",
            kind: "warn",
          };
        case "SentToBiller":
          return { text: "Sent to the biller. Waiting for confirmation.", kind: "warn" };
        case "FundsHeld":
          return {
            text: "Funds are held in your wallet while the payment is sent to the biller.",
            kind: "warn",
          };
        case "Initiated":
          return { text: "Payment initiated. Waiting for funds to be held.", kind: "warn" };
        default:
          return { text: `Payment status is ${status || "unknown"}.`, kind: "" };
      }
    };

    const renderPayment = (data) => {
      const panel = $("payment-panel");
      const badge = $("payment-status-badge");
      const status = data.status || "-";
      const info = statusMessage(status, data);
      const currency = data.currency || "EGP";
      panel.hidden = false;
      badge.textContent = status;
      badge.className = `badge ${info.kind}`.trim();
      renderDetails("payment-details", [
        ["Reference", data.reference || currentReference || "-"],
        ["Status", status],
        ["Bill amount", data.billAmount ? `${data.billAmount} ${currency}` : "-"],
        ["Fee", data.fee ? `${data.fee} ${currency}` : "-"],
        ["Total", data.total ? `${data.total} ${currency}` : "-"],
        ["Failure code", data.failureCode || "-"],
        ["Reason", data.reason || "-"],
      ]);
      showNotice("status-notice", info.text, info.kind);
    };

    const resetQuoteAndPayment = () => {
      stopPolling();
      currentQuote = null;
      currentPaymentKey = null;
      currentReference = null;
      pollAttempts = 0;
      $("quote-panel").hidden = true;
      $("payment-panel").hidden = true;
      $("quote-details").replaceChildren();
      $("payment-details").replaceChildren();
      $("payment-status-badge").textContent = "-";
      $("payment-status-badge").className = "badge";
      payButton.disabled = true;
      payButton.textContent = "Pay from wallet";
      showNotice("payment-notice", "");
      showNotice("status-notice", "");
    };

    const loadPaymentStatus = async (reference) => {
      const result = await api("GET", `/api/v1/payments/${encodeURIComponent(reference)}`);
      if (!result.ok) {
        showNotice("status-notice", errorMessage(result), "err");
        return null;
      }
      renderPayment(result.data);
      return result.data;
    };

    const pollPayment = async (reference) => {
      pollTimer = null;
      const data = await loadPaymentStatus(reference);
      if (data && TERMINAL_STATUSES.has(data.status)) {
        return;
      }
      if (pollAttempts >= MAX_POLL_ATTEMPTS) {
        if (data) {
          const info = statusMessage(data.status, data);
          showNotice(
            "status-notice",
            `${info.text} Still ${data.status} after 60 seconds; use Check status to refresh.`,
            "warn",
          );
        }
        return;
      }
      pollAttempts += 1;
      pollTimer = setTimeout(() => {
        pollPayment(reference);
      }, 2000);
    };

    const clearServiceFields = () => {
      activeFieldInputs = [];
      serviceFields.replaceChildren();
    };

    const renderServiceFields = (service) => {
      clearServiceFields();
      for (const field of service.fields || []) {
        const label = document.createElement("label");
        label.textContent = `${field.label}${field.required ? " (required)" : " (optional)"}`;
        const input = document.createElement("input");
        input.name = field.fieldCode;
        input.dataset.fieldCode = field.fieldCode;
        input.required = Boolean(field.required);
        input.autocomplete = "off";
        if (field.validationPattern) {
          input.pattern = field.validationPattern;
        }
        if (field.dataType === "DECIMAL") {
          input.inputMode = "decimal";
        }
        label.appendChild(input);
        serviceFields.appendChild(label);
        activeFieldInputs.push({ field, input });
      }
    };

    const clearSelectedService = () => {
      servicesByCode = new Map();
      serviceSelect.replaceChildren();
      const placeholder = document.createElement("option");
      placeholder.value = "";
      placeholder.textContent = "Choose a biller first";
      serviceSelect.appendChild(placeholder);
      serviceSelect.disabled = true;
      $("service-meta").textContent = "";
      clearServiceFields();
      inquiryButton.disabled = true;
      resetQuoteAndPayment();
    };

    const loadServices = async (billerCode) => {
      clearSelectedService();
      if (!billerCode) {
        showNotice("inquiry-notice", "Choose a biller and service.", "ok");
        return;
      }
      showNotice("inquiry-notice", "Loading services...");
      const result = await api(
        "GET",
        `/api/v1/billers/${encodeURIComponent(billerCode)}/services`,
      );
      if (!result.ok) {
        showNotice("inquiry-notice", errorMessage(result), "err");
        return;
      }
      servicesByCode = new Map(result.data.map((service) => [service.code, service]));
      serviceSelect.replaceChildren();
      const placeholder = document.createElement("option");
      placeholder.value = "";
      placeholder.textContent = result.data.length ? "Choose a service" : "No active services";
      serviceSelect.appendChild(placeholder);
      for (const service of result.data) {
        const option = document.createElement("option");
        option.value = service.code;
        option.textContent = `${service.name} (${service.code})`;
        serviceSelect.appendChild(option);
      }
      serviceSelect.disabled = result.data.length === 0;
      showNotice(
        "inquiry-notice",
        result.data.length ? "Choose a service to enter bill details." : "This biller has no active services.",
        result.data.length ? "ok" : "warn",
      );
    };

    const selectService = (serviceCode) => {
      clearServiceFields();
      resetQuoteAndPayment();
      const service = servicesByCode.get(serviceCode);
      if (!service) {
        $("service-meta").textContent = "";
        inquiryButton.disabled = true;
        showNotice("inquiry-notice", "Choose a service to enter bill details.", "ok");
        return;
      }
      $("service-meta").textContent = `${service.category} | ${service.minAmount} - ${service.maxAmount} ${service.currency} | ${service.inquirySupported ? "Bill inquiry supported" : "Bill inquiry not supported"}`;
      renderServiceFields(service);
      inquiryButton.disabled = !service.inquirySupported;
      if (service.inquirySupported) {
        showNotice("inquiry-notice", "Enter the bill details and request a quote.", "ok");
      } else {
        showNotice("inquiry-notice", "This service does not support bill inquiry.", "warn");
      }
    };

    const loadBillers = async () => {
      showNotice("inquiry-notice", "Loading billers...");
      const result = await api("GET", "/api/v1/billers");
      if (!result.ok) {
        showNotice("inquiry-notice", errorMessage(result), "err");
        return;
      }
      billerSelect.replaceChildren();
      const placeholder = document.createElement("option");
      placeholder.value = "";
      placeholder.textContent = result.data.length ? "Choose a biller" : "No active billers";
      billerSelect.appendChild(placeholder);
      for (const biller of result.data) {
        const option = document.createElement("option");
        option.value = biller.code;
        option.textContent = `${biller.name} (${biller.code})`;
        billerSelect.appendChild(option);
      }
      clearSelectedService();
      showNotice(
        "inquiry-notice",
        result.data.length ? "Choose a biller and service." : "No active billers available.",
        result.data.length ? "ok" : "warn",
      );
    };

    billerSelect.addEventListener("change", () => {
      loadServices(billerSelect.value);
    });

    serviceSelect.addEventListener("change", () => {
      selectService(serviceSelect.value);
    });

    form.addEventListener("submit", async (event) => {
      event.preventDefault();
      const billerCode = billerSelect.value;
      const serviceCode = serviceSelect.value;
      const service = servicesByCode.get(serviceCode);
      if (!billerCode || !service || !service.inquirySupported) {
        showNotice("inquiry-notice", "Choose an active service that supports bill inquiry.", "err");
        return;
      }
      const inputs = {};
      for (const { field, input } of activeFieldInputs) {
        const value = input.value.trim();
        if (field.required && !value) {
          showNotice("inquiry-notice", `${field.label} is required.`, "err");
          input.focus();
          return;
        }
        if (value) {
          inputs[field.fieldCode] = value;
        }
      }
      resetQuoteAndPayment();
      inquiryButton.disabled = true;
      showNotice("inquiry-notice", "Requesting bill quote...");
      const result = await api("POST", "/api/v1/bill-inquiries", {
        body: { billerCode, serviceCode, inputs },
      });
      inquiryButton.disabled = false;
      if (!result.ok) {
        showNotice("inquiry-notice", errorMessage(result), "err");
        return;
      }
      currentQuote = result.data;
      currentPaymentKey = newIdempotencyKey();
      $("quote-panel").hidden = false;
      renderDetails("quote-details", [
        ["Biller", result.data.billerCode],
        ["Service", result.data.serviceCode],
        ["Biller reference", result.data.billerReference || "-"],
        ["Bill amount", `${result.data.billAmount} EGP`],
        ["Fee", `${result.data.fee} EGP`],
        ["Total", `${result.data.total} EGP`],
        ["Quote expires", result.data.expiresAt || "-"],
      ]);
      payButton.disabled = false;
      payButton.textContent = `Pay ${result.data.total} EGP from wallet`;
      showNotice("inquiry-notice", "Quote ready. Review it and confirm payment.", "ok");
    });

    payButton.addEventListener("click", async () => {
      if (!currentQuote || !currentPaymentKey) {
        showNotice("payment-notice", "Request a bill quote first.", "err");
        return;
      }
      if (currentQuote.expiresAt && Date.parse(currentQuote.expiresAt) <= Date.now()) {
        showNotice("payment-notice", "This quote has expired. Request a new bill quote.", "err");
        return;
      }
      payButton.disabled = true;
      showNotice("payment-notice", "Submitting payment...");
      const result = await api("POST", "/api/v1/payments", {
        body: { quoteId: currentQuote.quoteId },
        headers: { "Idempotency-Key": currentPaymentKey },
      });
      if (result.status === null) {
        payButton.disabled = false;
        showNotice("payment-notice", errorMessage(result), "err");
        return;
      }
      currentPaymentKey = null;
      if (result.status === 200 || result.status === 202) {
        currentReference = result.data.reference;
        renderPayment({ ...result.data, currency: "EGP" });
        pollAttempts = 0;
        showNotice("payment-notice", "Payment admitted. Tracking its status below.", "ok");
        pollPayment(currentReference);
        return;
      }
      if (result.data && result.data.paymentReference) {
        currentReference = result.data.paymentReference;
        const statusResult = await api(
          "GET",
          `/api/v1/payments/${encodeURIComponent(currentReference)}`,
        );
        if (statusResult.ok) {
          renderPayment(statusResult.data);
        } else {
          renderPayment({
            reference: currentReference,
            status: "Rejected",
            currency: "EGP",
            failureCode: result.data.code,
            reason: result.data.message,
          });
        }
      }
      showNotice("payment-notice", errorMessage(result), "err");
    });

    refreshStatusButton.addEventListener("click", () => {
      if (!currentReference) {
        showNotice("status-notice", "No payment to check yet.", "warn");
        return;
      }
      stopPolling();
      pollAttempts = 0;
      pollPayment(currentReference);
    });

    loadBillers();
  };

  setupLogout();

  switch (document.body.dataset.page) {
    case "login":
      initLogin();
      break;
    case "register":
      initRegister();
      break;
    case "dashboard":
      initDashboard();
      break;
    case "topup":
      initTopup();
      break;
    case "billers":
      initBillers();
      break;
    case "pay-bill":
      initPayBill();
      break;
    default:
      break;
  }
})();
