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

  const initPayBill = () => {
    requireSession();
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
