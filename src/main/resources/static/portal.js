(() => {
  const $ = (selector, root = document) => root.querySelector(selector);
  const authView = $("#authView");
  const workspaceView = $("#workspaceView");
  let csrfToken = "";
  let user = null;
  const showNotice = (selector, text, error = false) => {
    const node = $(selector);
    node.textContent = text;
    node.classList.toggle("error", error);
    node.hidden = false;
  };
  async function loadCsrf() {
    const response = await fetch("/api/v1/auth/csrf", { credentials: "same-origin" });
    if (!response.ok) throw new Error("Could not initialize secure session. Reload and try again.");
    csrfToken = (await response.json()).token;
  }
  async function api(path, options = {}) {
    const headers = { ...(options.headers || {}) };
    if (options.method && options.method !== "GET") {
      if (!csrfToken) await loadCsrf();
      headers["X-XSRF-TOKEN"] = csrfToken;
    }
    const response = await fetch(path, { ...options, credentials: "same-origin", headers });
    const data = response.headers.get("content-type")?.includes("application/json") ? await response.json() : null;
    if (!response.ok) throw new Error(data?.error?.message || `Request failed (${response.status}).`);
    return data;
  }
  const submitJson = (path, body) => api(path, {
    method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body)
  });
  function formatDate(value) {
    if (!value) return "Not scheduled";
    const date = new Date(value);
    return Number.isNaN(date.getTime()) ? String(value) : new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(date);
  }
  function setAuthenticated(account) {
    user = account;
    authView.hidden = true;
    workspaceView.hidden = false;
    $("#accountLabel").textContent = `${account.email} · ${account.role}`;
  }
  async function renderWorkspace() {
    const result = await api("/api/v1/workspace");
    const countrySelect = $("#newEnquiryForm [name=country]");
    const countries = await api("/api/v1/countries");
    countrySelect.replaceChildren(new Option("Select country", ""));
    countries.countries.forEach(country => countrySelect.add(new Option(country.name, country.name)));
    const treatmentSelect = $("#newEnquiryForm [name=treatmentId]");
    treatmentSelect.replaceChildren(new Option("Select treatment", ""));
    result.treatments.forEach(treatment => treatmentSelect.add(new Option(treatment.name, treatment.id)));
    const healthcareResult = await api("/api/v1/home-healthcare-requests");
    const healthcareRoot = $("#healthcareRequests");
    healthcareRoot.replaceChildren();
    if (!healthcareResult.requests.length) {
      const empty = document.createElement("p");
      empty.className = "empty";
      empty.textContent = "No home healthcare requests yet.";
      healthcareRoot.append(empty);
    }
    healthcareResult.requests.forEach(request => {
      const card = document.createElement("article");
      card.className = "case-card";
      const heading = document.createElement("h3");
      heading.textContent = request.referenceNumber;
      const status = document.createElement("span");
      status.className = "status";
      status.textContent = request.status.replaceAll("_", " ");
      const meta = document.createElement("p");
      meta.className = "case-meta";
      meta.textContent = `${request.serviceType.replaceAll("_", " ")} · ${request.city} · Preferred date ${request.preferredDate || "flexible"}`;
      card.append(heading, status, meta);
      healthcareRoot.append(card);
    });
    const root = $("#enquiries");
    root.replaceChildren();
    if (!result.enquiries.length) {
      const empty = document.createElement("p");
      empty.className = "empty";
      empty.textContent = "No enquiries yet. Your submitted enquiries and updates will appear here.";
      root.append(empty);
      return;
    }
    result.enquiries.forEach(enquiry => {
      const card = document.createElement("article");
      card.className = "case-card";
      const title = document.createElement("h2");
      title.textContent = enquiry.referenceNumber;
      const status = document.createElement("span");
      status.className = "status";
      status.textContent = enquiry.status.replaceAll("_", " ");
      const meta = document.createElement("p");
      meta.className = "case-meta";
      const treatment = result.treatments.find(item => item.id === enquiry.treatmentId);
      meta.textContent = `${treatment?.name || "Enquiry"} · ${enquiry.preferredCity || "City flexible"} · Received ${formatDate(enquiry.createdAt)}`;
      card.append(title, status, meta);
      if (enquiry.referral) {
        const referral = document.createElement("p");
        referral.className = "case-meta";
        referral.textContent = `Referral ${enquiry.referral.referenceNumber} · ${enquiry.referral.status.replaceAll("_", " ")}`
          + (enquiry.referral.coordinatorEmail ? ` · Coordinator ${enquiry.referral.coordinatorEmail}` : "");
        card.append(referral);
      }
      const workflowAction = (action, label, body = {}) => {
        const button = document.createElement("button");
        button.type = "button";
        button.className = "quiet case-block";
        button.textContent = label;
        button.addEventListener("click", async () => {
          button.disabled = true;
          try {
            await submitJson(`/api/v1/enquiries/${encodeURIComponent(enquiry.id)}/${action}`, body);
            showNotice("#workspaceNotice", "Your referral was updated.");
            await renderWorkspace();
          } catch (error) { showNotice("#workspaceNotice", error.message, true); }
          finally { button.disabled = false; }
        });
        card.append(button);
      };
      if (enquiry.hospitalResponse) {
        const block = document.createElement("section");
        block.className = "case-block";
        const heading = document.createElement("strong");
        heading.textContent = "Hospital response";
        const text = document.createElement("p");
        text.textContent = `${enquiry.hospitalResponse.text} — ${enquiry.hospitalResponse.disclaimer}`;
        block.append(heading, text);
        card.append(block);
      }
      if (enquiry.estimate) {
        const block = document.createElement("section");
        block.className = "case-block";
        const heading = document.createElement("strong");
        heading.textContent = `Hospital estimate ${enquiry.estimate.reference}`;
        const text = document.createElement("p");
        text.textContent = `${enquiry.estimate.currency} ${enquiry.estimate.amount}; valid until ${enquiry.estimate.validUntil || "not specified"}. ${enquiry.estimate.disclaimer}`;
        block.append(heading, text);
        card.append(block);
      }
      if (enquiry.status === "ESTIMATE_RECEIVED") {
        workflowAction("decision", "Review estimate and continue to patient decision");
      } else if (enquiry.status === "PATIENT_DECISION_PENDING") {
        const confirmLabel = document.createElement("label");
        confirmLabel.className = "check case-block";
        const confirm = document.createElement("input");
        confirm.type = "checkbox";
        confirmLabel.append(confirm, document.createTextNode(" I confirm that I want the coordination team to proceed with planning. This is not consent to clinical treatment."));
        card.append(confirmLabel);
        const button = document.createElement("button");
        button.type = "button";
        button.className = "primary case-block";
        button.textContent = "Confirm to proceed";
        button.addEventListener("click", async () => {
          if (!confirm.checked) return showNotice("#workspaceNotice", "Confirm your choice before continuing.", true);
          button.disabled = true;
          try {
            await submitJson(`/api/v1/enquiries/${encodeURIComponent(enquiry.id)}/confirm`, { confirmed: true });
            showNotice("#workspaceNotice", "Your confirmation was recorded.");
            await renderWorkspace();
          } catch (error) { showNotice("#workspaceNotice", error.message, true); }
          finally { button.disabled = false; }
        });
        card.append(button);
      }
      if (enquiry.appointment) {
        const block = document.createElement("section");
        block.className = "case-block";
        const heading = document.createElement("strong");
        heading.textContent = "Appointment";
        const text = document.createElement("p");
        text.textContent = `${enquiry.appointment.type} · ${formatDate(enquiry.appointment.dateTime)} (${enquiry.appointment.timeZone})`;
        block.append(heading, text);
        card.append(block);
      }
      const consent = enquiry.consent?.hospitalSharing;
      if (enquiry.status === "CONSENT_VERIFIED" && !consent?.granted) {
        const verified = result.hospitals.filter(hospital => hospital.verificationStatus === "VERIFIED");
        if (verified.length) {
          const label = document.createElement("label");
          label.textContent = "Choose the hospital you authorize";
          const select = document.createElement("select");
          select.add(new Option("Select a verified hospital", ""));
          verified.forEach(hospital => select.add(new Option(`${hospital.name} · ${hospital.city}`, hospital.id)));
          label.append(select);
          const button = document.createElement("button");
          button.className = "primary case-block";
          button.type = "button";
          button.textContent = "Give hospital-specific consent";
          button.addEventListener("click", async () => {
            if (!select.value) return showNotice("#workspaceNotice", "Choose a verified hospital first.", true);
            try {
              await submitJson(`/api/v1/enquiries/${encodeURIComponent(enquiry.id)}/consent/share`, {
                granted: true, hospitalId: select.value
              });
              showNotice("#workspaceNotice", "Your hospital-specific consent was recorded.");
              await renderWorkspace();
            } catch (error) { showNotice("#workspaceNotice", error.message, true); }
          });
          const block = document.createElement("section");
          block.className = "case-block";
          block.append(label, button);
          card.append(block);
        } else {
          const note = document.createElement("p");
          note.className = "case-block";
          note.textContent = "There are no verified hospitals available to authorize at this time.";
          card.append(note);
        }
      }
      if (enquiry.consent?.processing?.granted) {
        const button = document.createElement("button");
        button.type = "button";
        button.className = "quiet case-block";
        button.textContent = "Withdraw enquiry processing consent";
        button.addEventListener("click", async () => {
          if (!window.confirm("Withdraw processing consent and cancel this enquiry? Hospital access will be revoked.")) return;
          try {
            await api(`/api/v1/enquiries/${encodeURIComponent(enquiry.id)}/consent/withdraw`, { method: "POST" });
            showNotice("#workspaceNotice", "Consent was withdrawn and access revoked.");
            await renderWorkspace();
          } catch (error) { showNotice("#workspaceNotice", error.message, true); }
        });
        card.append(button);
      }
      if (!["COMPLETED", "CANCELLED", "DECLINED"].includes(enquiry.status)) {
        workflowAction("cancel", "Cancel this enquiry", { reason: "Patient requested cancellation." });
      }
      root.append(card);
    });
  }
  async function init() {
    try { await loadCsrf(); } catch (error) { showNotice("#authNotice", error.message, true); }
    try {
      const account = await api("/api/v1/auth/me");
      if (account.role !== "PATIENT") {
        showNotice("#authNotice", "This is the patient portal. Staff should use their authorized staff workspace.", true);
        return;
      }
      setAuthenticated(account);
      await renderWorkspace();
    } catch { authView.hidden = false; }
  }
  $("#loginForm").addEventListener("submit", async event => {
    event.preventDefault();
    try {
      const body = Object.fromEntries(new FormData(event.currentTarget));
      const account = await submitJson("/api/v1/auth/password/login", body);
      setAuthenticated(account);
      await renderWorkspace();
    } catch (error) { showNotice("#authNotice", error.message, true); }
  });
  $("#registerRequestForm").addEventListener("submit", async event => {
    event.preventDefault();
    try {
      const email = new FormData(event.currentTarget).get("email");
      await submitJson("/api/v1/auth/register/otp/request", { email });
      $("#registerVerifyForm [name=email]").value = email;
      $("#registerVerifyForm").hidden = false;
      showNotice("#authNotice", "If the email is eligible, a verification code has been sent.");
    } catch (error) { showNotice("#authNotice", error.message, true); }
  });
  $("#registerVerifyForm").addEventListener("submit", async event => {
    event.preventDefault();
    try {
      const account = await submitJson("/api/v1/auth/register/otp/verify", Object.fromEntries(new FormData(event.currentTarget)));
      setAuthenticated(account);
      await renderWorkspace();
    } catch (error) { showNotice("#authNotice", error.message, true); }
  });
  $("#newEnquiryForm").addEventListener("submit", async event => {
    event.preventDefault();
    if (!event.currentTarget.reportValidity()) return;
    const form = event.currentTarget;
    const values = Object.fromEntries(new FormData(form));
    values.consentToProcess = form.elements.consentToProcess.checked;
    values.email = user.email;
    try {
      const result = await submitJson("/api/v1/enquiries", values);
      showNotice("#workspaceNotice", `Enquiry submitted: ${result.enquiry.referenceNumber}`);
      form.reset();
      await renderWorkspace();
    } catch (error) { showNotice("#workspaceNotice", error.message, true); }
  });
  $("#healthcareRequestForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    if (!form.reportValidity()) return;
    const values = Object.fromEntries(new FormData(form));
    values.consentToProcess = form.elements.consentToProcess.checked;
    try {
      const result = await submitJson("/api/v1/home-healthcare-requests", values);
      showNotice("#workspaceNotice", `Request submitted: ${result.request.referenceNumber}. The team will confirm availability.`);
      form.reset();
      await renderWorkspace();
    } catch (error) { showNotice("#workspaceNotice", error.message, true); }
  });
  $("#logoutButton").addEventListener("click", async () => {
    try { await api("/api/v1/auth/logout", { method: "POST" }); }
    finally { window.location.reload(); }
  });
  $("#deletionRequestButton").addEventListener("click", async event => {
    if (!window.confirm("Request review to permanently erase your account and patient data? The request is reviewed before deletion.")) return;
    event.currentTarget.disabled = true;
    try {
      const result = await submitJson("/api/v1/account/deletion-requests", {});
      showNotice("#workspaceNotice", `Privacy request ${result.request.id} is ${result.request.status.toLowerCase()}.`);
    } catch (error) { showNotice("#workspaceNotice", error.message, true); }
    finally { event.currentTarget.disabled = false; }
  });
  init();
})();

// Show-password toggles (login + create account)
document.querySelectorAll("[data-show-password]").forEach((box) => {
  box.addEventListener("change", () => {
    const input = box.closest("form")?.querySelector('input[name="password"]');
    if (input) input.type = box.checked ? "text" : "password";
  });
});
