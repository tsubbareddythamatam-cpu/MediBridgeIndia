const STATUS_LABELS = {
  SUBMITTED: "Submitted",
  UNDER_REVIEW: "Under review",
  CONSENT_VERIFIED: "Consent verified",
  SENT_TO_HOSPITAL: "Sent to hospital",
  HOSPITAL_REVIEWING: "Hospital reviewing",
  OPINION_RECEIVED: "Response received",
  ESTIMATE_RECEIVED: "Estimate received",
  PATIENT_DECISION_PENDING: "Your decision",
  PATIENT_CONFIRMED: "Confirmed",
  APPOINTMENT_PLANNED: "Appointment planned",
  TRAVEL_COORDINATION: "Travel coordination",
  ARRIVED: "Arrived",
  TREATMENT_IN_PROGRESS: "In progress",
  COMPLETED: "Coordination complete",
  DECLINED: "Declined",
  CANCELLED: "Cancelled",
  ON_HOLD: "On hold",
  NEEDS_MORE_INFORMATION: "More information needed"
};
const labels = {
  SUBMITTED: "Enquiry submitted",
  UNDER_REVIEW: "Admin review started",
  CONSENT_VERIFIED: "Processing consent verified",
  SENT_TO_HOSPITAL: "Case assigned to hospital",
  HOSPITAL_REVIEWING: "Hospital opened case",
  OPINION_RECEIVED: "Hospital response received",
  ESTIMATE_RECEIVED: "Hospital estimate received",
  PATIENT_DECISION_PENDING: "Estimate presented to patient",
  PATIENT_CONFIRMED: "Patient confirmed coordination",
  APPOINTMENT_PLANNED: "Appointment coordinated",
  TRAVEL_COORDINATION: "Travel support requested",
  ARRIVED: "Arrival recorded",
  TREATMENT_IN_PROGRESS: "Progress recorded",
  COMPLETED: "Journey marked complete"
};

const state = { hospitals: [], treatments: [], countries: [], enquiries: [], auditLog: [], currentId: null, user: null, csrfToken: "", googleConfigured: false, emailOtpConfigured: false, authMode: "signin", otpCodeSent: false, registrationCodeSent: false, resetCodeSent: false, busy: false, noticeTimer: null };
const $ = selector => document.querySelector(selector);
const escapeHtml = value => String(value ?? "").replace(/[&<>"']/g, char => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[char]);
const fmtDate = value => value ? new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(new Date(value)) : "—";
const fmtDay = value => value ? new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(new Date(value)) : "—";

async function api(path, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (options.method && !["GET", "HEAD", "OPTIONS"].includes(options.method.toUpperCase()) && state.csrfToken) {
    headers["X-XSRF-TOKEN"] = state.csrfToken;
  }
  const response = await fetch(path, { ...options, credentials: "same-origin", headers });
  const result = response.headers.get("content-type")?.includes("application/json") ? await response.json() : null;
  if (!response.ok) throw new Error(result?.error?.message || `Request failed (${response.status}).`);
  return result;
}

function showNotice(message, error = false) {
  const notice = $("#notice");
  notice.textContent = message;
  notice.classList.toggle("error", error);
  notice.hidden = false;
  clearTimeout(state.noticeTimer);
  state.noticeTimer = setTimeout(() => { notice.hidden = true; }, 4400);
}

function showAuthFeedback(message, error = false) {
  const notice = $("#authNotice");
  notice.textContent = message;
  notice.classList.toggle("error", error);
  notice.hidden = false;
}

async function refresh() {
  try {
    const result = await api("/api/v1/workspace");
    Object.assign(state, result);
    render();
    if (state.currentId && $("#caseDialog").open) renderCase(state.currentId);
  } catch (error) {
    showNotice(error.message, true);
  }
}

function showAuthenticatedWorkspace(user) {
  state.user = user;
  $("#landingPage").hidden = true;
  $("#authPanel").hidden = true;
  $("#appContent").hidden = false;
  $("#publicHeaderActions").hidden = true;
  $("#landingNav").hidden = true;
  $("#mobileNavToggle").hidden = true;
  $("#refreshButton").hidden = false;
  $("#accountLabel").hidden = false;
  $("#accountLabel").innerHTML = `<span></span>${escapeHtml(user.email)} · ${escapeHtml(user.role)}`;
  $("#logoutButton").hidden = false;
  const isPatient = user.role === "PATIENT";
  $("#newEnquiryButton").hidden = !isPatient;
  $("#emptyNewButton").hidden = !isPatient;
  $("#newEnquiryButton").disabled = !isPatient;
  $("#enquiryForm").elements.email.value = user.email;
  $("#enquiryForm").elements.email.readOnly = true;
  $("#staffProvision").hidden = user.role !== "ADMIN";
  $("#publicLeadInbox").hidden = !["ADMIN", "COORDINATOR"].includes(user.role);
}

function showAuthentication(message = "") {
  state.user = null;
  state.otpCodeSent = false;
  state.registrationCodeSent = false;
  $("#appContent").hidden = true;
  const params = new URLSearchParams(location.search);
  const mfaRequired = params.get("mfa") === "required";
  const showLogin = mfaRequired || params.has("authError") || params.get("login") === "1" || location.hash === "#login";
  $("#landingPage").hidden = showLogin;
  $("#authPanel").hidden = !showLogin;
  $("#publicHeaderActions").hidden = false;
  $("#landingNav").hidden = showLogin;
  $("#mobileNavToggle").hidden = showLogin;
  $("#refreshButton").hidden = true;
  $("#accountLabel").hidden = true;
  $("#logoutButton").hidden = true;
  $("#staffMfaForm").hidden = !mfaRequired;
  $("#googleLogin").hidden = mfaRequired || !state.googleConfigured;
  $("#googleHeaderLogin").hidden = mfaRequired || !state.googleConfigured;
  $("#googleConfigNotice").hidden = mfaRequired || state.googleConfigured;
  $("#authModeTabs").hidden = mfaRequired;
  $("#emailOtpConfigNotice").hidden = mfaRequired || state.emailOtpConfigured;
  $("#otpRequestForm").querySelector("button").disabled = !state.emailOtpConfigured;
  $("#otpVerifyForm").querySelector("button").disabled = !state.emailOtpConfigured;
  $("#registerOtpRequestForm").querySelector("button").disabled = !state.emailOtpConfigured;
  $("#registerOtpVerifyForm").querySelector("button").disabled = !state.emailOtpConfigured;
  $("#authNotice").hidden = true;
  const authMessages = {
    mbi_012: "Google rejected the OAuth client. Verify the Web client ID and secret in server environment settings, and register http://localhost:3000/login/oauth2/code/google as an authorized redirect URI. Do not share the client secret.",
    mbi_013: "Google sign-in could not be completed. Check the OAuth client configuration and try again.",
    mbi_014: "Google sign-in succeeded, but MediBridge India could not finish setting up the account. Contact the administrator."
  };
  const authMessage = message || authMessages[params.get("authError")];
  if (mfaRequired) $("#staffMfaForm").elements.code.focus();
  if (authMessage) showAuthFeedback(authMessage);
  updateAuthMode();
}

function updateAuthMode() {
  const mfaRequired = new URLSearchParams(location.search).get("mfa") === "required";
  const registering = state.authMode === "register";
  const passwordReset = state.authMode === "reset";
  $("#signInTab").classList.toggle("active", !registering);
  $("#registerTab").classList.toggle("active", registering);
  $("#signInTab").setAttribute("aria-selected", String(!registering));
  $("#registerTab").setAttribute("aria-selected", String(registering));
  $("#authTitle").textContent = passwordReset ? "Reset your password" : registering ? "Create your account" : "Welcome back";
  $("#authSubtitle").textContent = passwordReset
    ? "Request a reset code by email, then choose a new password."
    : registering
    ? "Register with your email to start coordinating your care."
    : "Sign in to continue to your workspace.";
  $("#passwordLoginForm").hidden = mfaRequired || registering || passwordReset;
  $("#passwordResetRequestForm").hidden = mfaRequired || !passwordReset || state.resetCodeSent;
  $("#passwordResetVerifyForm").hidden = mfaRequired || !passwordReset || !state.resetCodeSent;
  $("#otpRequestForm").hidden = mfaRequired || registering || passwordReset || state.otpCodeSent;
  $("#otpVerifyForm").hidden = mfaRequired || registering || passwordReset || !state.otpCodeSent;
  $("#registerOtpRequestForm").hidden = mfaRequired || !registering || passwordReset || state.registrationCodeSent;
  $("#registerOtpVerifyForm").hidden = mfaRequired || !registering || passwordReset || !state.registrationCodeSent;
}

function hospitalName(id) {
  return state.hospitals.find(hospital => hospital.id === id)?.name || "Not assigned";
}

function treatmentName(id) {
  return state.treatments.find(treatment => treatment.id === id)?.name || "Enquiry";
}

function initials(name) {
  return String(name || "MB").split(/\s+/).slice(0, 2).map(part => part[0] || "").join("").toUpperCase();
}

function render() {
  $("#activeCount").textContent = state.enquiries.filter(enquiry => !["COMPLETED", "CANCELLED", "DECLINED"].includes(enquiry.status)).length;
  $("#hospitalCount").textContent = state.hospitals.length;
  renderPublicLeadInbox();
  const container = $("#enquiryList");
  container.innerHTML = "";
  $("#emptyState").hidden = state.enquiries.length > 0;
  for (const enquiry of state.enquiries) {
    const card = document.createElement("article");
    card.className = "enquiry-card";
    card.innerHTML = `
      <div class="enquiry-top">
        <button class="case-link" type="button" data-open="${escapeHtml(enquiry.id)}">
          <span class="avatar">${escapeHtml(initials(enquiry.patient.name))}</span>
          <span class="case-name"><strong>${escapeHtml(enquiry.patient.name)}</strong><small>${escapeHtml(enquiry.referenceNumber)} · ${escapeHtml(enquiry.patient.country)}</small></span>
        </button>
        <span class="status-pill">${escapeHtml(STATUS_LABELS[enquiry.status] || enquiry.status)}</span>
      </div>
      <div class="card-bottom"><span class="card-treatment"><span class="treatment-icon">✳</span>${escapeHtml(treatmentName(enquiry.treatmentId))}</span><span class="view-case">View journey&nbsp; →</span></div>`;
    container.append(card);
  }
  const treatmentSelect = $("#treatmentSelect");
  treatmentSelect.innerHTML = state.treatments.map(treatment => `<option value="${escapeHtml(treatment.id)}">${escapeHtml(treatment.name)}</option>`).join("");
  const countrySelect = $("#enquiryDialog [name='country']");
  countrySelect.replaceChildren(...state.countries.map(country => new Option(country.name, country.name)));
  const staffHospitalSelect = $("#staffHospitalSelect");
  staffHospitalSelect.innerHTML = state.hospitals.map(hospital =>
    `<option value="${escapeHtml(hospital.id)}">${escapeHtml(hospital.name)} · ${escapeHtml(hospital.city)}</option>`).join("");
}

function renderPublicLeadInbox() {
  const list = $("#publicLeadList");
  if (!list) return;
  const enquiries = state.publicEnquiries || [];
  list.replaceChildren();
  $("#publicLeadEmpty").hidden = enquiries.length > 0;
  for (const enquiry of enquiries) {
    const card = document.createElement("article");
    card.className = "lead-card";
    const details = document.createElement("div");
    details.className = "lead-card-details";
    const heading = document.createElement("strong");
    heading.textContent = `${enquiry.name} · ${enquiry.country}`;
    const summary = document.createElement("span");
    summary.textContent = [
      enquiry.referenceNumber,
      enquiry.treatment,
      enquiry.preferredCity ? `Preferred city: ${enquiry.preferredCity}` : "",
      enquiry.consultationMethod ? `Consultation: ${enquiry.consultationMethod}` : "",
      enquiry.travelTimeline ? `Travel: ${enquiry.travelTimeline}` : "",
      fmtDate(enquiry.createdAt)
    ].filter(Boolean).join(" · ");
    const message = document.createElement("p");
    message.textContent = enquiry.message;
    const consent = document.createElement("small");
    consent.textContent = `Processing consent: ${enquiry.consentNoticeVersion} · Hospital-sharing preference: ${enquiry.sharingConsentGranted ? "recorded; named-hospital consent still required" : "not granted"}`;
    details.append(heading, summary, message, consent);
    const contactEmail = document.createElement("a");
    contactEmail.className = "button button-quiet";
    contactEmail.href = `mailto:${enquiry.email}`;
    contactEmail.textContent = `Email ${enquiry.email}`;
    const contact = document.createElement("a");
    contact.className = "button button-quiet";
    contact.href = `https://wa.me/${enquiry.phone.replace(/\D/g, "")}`;
    contact.target = "_blank";
    contact.rel = "noopener noreferrer";
    contact.textContent = `WhatsApp ${enquiry.phone}`;
    const status = document.createElement("select");
    status.setAttribute("aria-label", `Status for ${enquiry.referenceNumber}`);
    for (const value of ["NEW", "CONTACTED", "CLOSED"]) {
      status.add(new Option(value, value));
    }
    status.value = enquiry.status;
    status.addEventListener("change", async () => {
      const previousStatus = enquiry.status;
      status.disabled = true;
      try {
        await api(`/api/v1/public-enquiries/${encodeURIComponent(enquiry.id)}/status`, {
          method: "PATCH",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ status: status.value })
        });
        showNotice(`Lead ${enquiry.referenceNumber} updated to ${status.value}.`);
        await refresh();
      } catch (error) {
        status.value = previousStatus;
        showNotice(error.message, true);
      } finally {
        status.disabled = false;
      }
    });
    card.append(details, ...(enquiry.email ? [contactEmail] : []), contact, status);
    list.append(card);
  }
}

function selectField(name, options, selected, ariaLabel) {
  return `<select name="${name}" aria-label="${escapeHtml(ariaLabel)}">${options.map(option => `<option value="${escapeHtml(option.value)}" ${option.value === selected ? "selected" : ""}>${escapeHtml(option.label)}</option>`).join("")}</select>`;
}

function btn(action, text, quiet = false) {
  return `<button type="button" class="button ${quiet ? "button-quiet" : "button-primary"}" data-action="${action}">${text}</button>`;
}

function step(title, copy, controls) {
  return `<div class="step"><span class="step-title">${title}</span><span class="step-copy">${copy}</span><div class="step-controls">${controls}</div></div>`;
}

function currentStep(enquiry) {
  const role = state.user?.role;
  if (role === "ADMIN") {
    if (enquiry.status === "SUBMITTED") return step("Admin review", "Review the patient enquiry and verify processing consent.", btn("review", "Verify consent →"));
    if (enquiry.status === "CONSENT_VERIFIED") {
      const options = state.hospitals.map(hospital => ({ value: hospital.id, label: `${hospital.name} · ${hospital.city}` }));
      const selected = enquiry.consent.hospitalSharing.recipientHospitalId || state.hospitals[0]?.id;
      return enquiry.consent.hospitalSharing.granted
        ? step("Admin assignment", "Share only with the hospital explicitly authorized by the patient.", `${selectField("hospitalId", options, selected, "Hospital")}${btn("assign", "Assign case →")}`)
        : `<div class="step"><span class="step-title">Waiting for patient authorization</span><span class="step-copy">The patient must grant hospital-specific sharing consent first.</span></div>`;
    }
    if (["PATIENT_CONFIRMED", "APPOINTMENT_PLANNED", "TRAVEL_COORDINATION", "ARRIVED", "TREATMENT_IN_PROGRESS"].includes(enquiry.status)) {
      return coordinatorStep(enquiry);
    }
    return `<div class="step"><span class="step-title">No admin action</span><span class="step-copy">This case is awaiting its next role-specific workflow step.</span></div>`;
  }
  if (role === "HOSPITAL") {
    if (enquiry.status === "SENT_TO_HOSPITAL") return step("Hospital review", "Open only cases assigned to your hospital.", `${btn("hospital-review", "Open case for review →")}${btn("decline", "Decline case", true)}`);
    if (enquiry.status === "HOSPITAL_REVIEWING") return step("Hospital response", "Submit an authorized hospital response.", `<textarea name="responseText" required minlength="10">The sample enquiry is received. In a real workflow, the hospital's authorized team would review the records and provide its own response.</textarea>${btn("response", "Submit hospital response →")}${btn("decline", "Decline case", true)}`);
    if (enquiry.status === "OPINION_RECEIVED") return step("Hospital estimate", "Issue a hospital estimate for this enquiry.", `<input name="amount" type="number" min="0" step="0.01" value="1250" aria-label="Estimate amount"><select name="currency" aria-label="Estimate currency"><option>USD</option><option>INR</option><option>GBP</option><option>EUR</option><option>KES</option><option>UGX</option><option>NGN</option></select><input name="validUntil" type="date" aria-label="Estimate valid until"><input name="exclusions" placeholder="Exclusions (optional)" aria-label="Exclusions">${btn("estimate", "Issue estimate →")}`);
    return `<div class="step"><span class="step-title">No hospital action</span><span class="step-copy">This case is awaiting its next workflow step.</span></div>`;
  }
  if (role === "COORDINATOR") return coordinatorStep(enquiry);
  const shared = enquiry.consent.hospitalSharing.granted;
  const hasDocuments = enquiry.documents.length > 0;
  const hospitalOptions = state.hospitals.map(hospital => ({ value: hospital.id, label: `${hospital.name} · ${hospital.city}` }));
  const selectedHospital = enquiry.assignedHospitalId || enquiry.consent.hospitalSharing.recipientHospitalId || state.hospitals[0]?.id;
  if (enquiry.status === "SUBMITTED") {
    const upload = `<label class="button button-quiet">Choose packaged sample<input hidden type="file" accept=".txt,text/plain" data-file></label>`;
    return step("1. Add a sample document", hasDocuments ? "Synthetic sample attached; not scanned in this prototype." : "Only the included synthetic file is accepted. Real records are blocked.", upload);
  }

  function coordinatorStep(enquiry) {
    if (enquiry.status === "PATIENT_CONFIRMED") return step("Appointment coordination", "Record the appointment details agreed with the patient and hospital.", `<input name="dateTime" type="datetime-local" required><input name="timeZone" value="Asia/Kolkata" aria-label="Time zone">${btn("appointment", "Record appointment →")}`);
    if (enquiry.status === "APPOINTMENT_PLANNED") return step("Travel & local logistics", "Record a coordination request; no booking or payment is made.", `<input name="originCity" required placeholder="Origin city" value="${escapeHtml(enquiry.patient.country)}"><input name="requestedDate" type="date" required>${btn("coordination", "Request travel coordination →")}`);
    if (enquiry.status === "TRAVEL_COORDINATION") return step("Journey progress", "Record sample progress milestones.", `${btn("ARRIVED", "Record arrival →", true)}${btn("TREATMENT_IN_PROGRESS", "Record progress →", true)}`);
    if (enquiry.status === "ARRIVED") return step("Journey progress", "Record the next milestone.", btn("TREATMENT_IN_PROGRESS", "Record progress →", true));
    if (enquiry.status === "TREATMENT_IN_PROGRESS") return step("Close the journey", "Mark the coordination journey complete.", btn("COMPLETED", "Complete journey ✓"));
    return `<div class="step"><span class="step-title">No coordination action</span><span class="step-copy">This case is awaiting its next workflow step.</span></div>`;
  }
  if (enquiry.status === "UNDER_REVIEW") return step("Admin review", "Review the enquiry and verify processing consent.", btn("review", "Verify consent →"));
  if (enquiry.status === "CONSENT_VERIFIED") {
    if (!shared) {
      return step("Patient authorization", "Choose the hospital, then explicitly authorize sharing before assignment.", `${selectField("hospitalId", hospitalOptions, selectedHospital, "Hospital")}<label class="share-choice"><input type="checkbox" data-consent> I authorize sharing this enquiry${hasDocuments ? " and attached sample" : ""} with this selected hospital.</label>${btn("share", "Grant sharing consent")}`);
    }
    return step("Admin assignment", "Consent is granted for the selected hospital. Assign only to that hospital.", `${selectField("hospitalId", hospitalOptions, selectedHospital, "Hospital")}${btn("assign", "Assign case →")}`);
  }
  if (enquiry.status === "SENT_TO_HOSPITAL") return step("Hospital review", `Assigned to ${escapeHtml(hospitalName(enquiry.assignedHospitalId))}. Open the assigned case as its hospital user.`, btn("hospital-review", "Open case for review →"));
  if (enquiry.status === "HOSPITAL_REVIEWING") return step("Hospital-authored response", "This illustrative text is not clinical advice.", `<textarea name="responseText">The sample enquiry is received. In a real workflow, the hospital's authorized team would review the records and provide its own response.</textarea>${btn("response", "Submit hospital response →")}`);
  if (enquiry.status === "OPINION_RECEIVED") return step("Hospital-issued estimate", "This amount is illustrative, not a real quote.", `<input name="amount" type="number" min="0" step="0.01" value="1250" aria-label="Estimate amount"><select name="currency" aria-label="Estimate currency"><option>USD</option><option>INR</option><option>GBP</option><option>EUR</option><option>KES</option><option>UGX</option><option>NGN</option></select><input name="validUntil" type="date" aria-label="Estimate valid until"><input name="exclusions" placeholder="Exclusions (optional)" aria-label="Exclusions">${btn("estimate", "Issue estimate →")}`);
  if (enquiry.status === "ESTIMATE_RECEIVED") return step("Patient decision", "Review the hospital's estimate and choose whether to continue coordination.", btn("decision", "Present estimate to patient →"));
  if (enquiry.status === "PATIENT_DECISION_PENDING") return step("Confirm coordination", "This confirms logistics coordination only, not a medical treatment decision.", btn("confirm", "Confirm next-step coordination →"));
  if (enquiry.status === "PATIENT_CONFIRMED") return step("Appointment coordination", "Enter a sample future date and a time zone.", `<input name="dateTime" type="datetime-local" required><input name="timeZone" value="Africa/Nairobi" aria-label="Time zone">${btn("appointment", "Record appointment →")}`);
  if (enquiry.status === "APPOINTMENT_PLANNED") return step("Travel & local logistics", "Record a coordination request; no booking or payment is made.", `<input name="originCity" required placeholder="Origin city" value="${escapeHtml(enquiry.patient.country)}"><input name="requestedDate" type="date" required>${btn("coordination", "Request travel coordination →")}`);
  if (enquiry.status === "TRAVEL_COORDINATION") return step("Journey progress", "The coordinator may record sample progress milestones.", `${btn("ARRIVED", "Record arrival →", true)}${btn("TREATMENT_IN_PROGRESS", "Record progress →", true)}`);
  if (enquiry.status === "ARRIVED") return step("Journey progress", "Record the next sample milestone.", btn("TREATMENT_IN_PROGRESS", "Record progress →", true));
  if (enquiry.status === "TREATMENT_IN_PROGRESS") return step("Close the journey", "Mark the coordination journey complete.", btn("COMPLETED", "Complete journey ✓"));
  return `<div class="step"><span class="step-title">${enquiry.status === "COMPLETED" ? "Journey complete" : "No further actions"}</span><span class="step-copy">This is a fictional workflow only. Clinical care and outcomes are outside this platform.</span></div>`;
}

function extraWorkflowStep(enquiry) {
  const active = !["COMPLETED", "CANCELLED", "DECLINED"].includes(enquiry.status);
  if (!active) return "";
  if (state.user.role === "PATIENT") {
    return step("Cancel enquiry", "Cancelling removes hospital access and closes this request.", btn("cancel", "Cancel enquiry", true));
  }
  if (["ADMIN", "COORDINATOR"].includes(state.user.role)) {
    if (["ON_HOLD", "NEEDS_MORE_INFORMATION"].includes(enquiry.status)) {
      return step("Workflow controls", "Resume this case after the hold or information request is resolved.", btn("resume", "Resume workflow"));
    }
    return step("Workflow controls", "Pause the case or mark it as waiting for more information.", `${btn("hold", "Put on hold", true)}${btn("needs-information", "Request more information", true)}`);
  }
  return "";
}

function renderCase(id) {
  const enquiry = state.enquiries.find(item => item.id === id);
  if (!enquiry) return;
  state.currentId = id;
  const documents = enquiry.documents.map(document => `
    <div class="document-chip"><span>▤</span><strong>${escapeHtml(document.originalFilename)}</strong><small>${(document.sizeBytes / 1024).toFixed(1)} KB · ${escapeHtml(document.scanStatus)}</small>${state.user.role !== "HOSPITAL" ? `<a href="/api/v1/enquiries/${encodeURIComponent(id)}/documents/${encodeURIComponent(document.id)}">Download</a>` : `<small>Unavailable until security scanning is configured.</small>`}</div>`).join("") || `<small>No documents attached.</small>`;
  const timeline = enquiry.statusHistory.map(item => `<li><span class="timeline-dot"></span><div><strong>${escapeHtml(labels[item.to] || STATUS_LABELS[item.to] || item.to)}</strong><small>${escapeHtml(item.actor)}${item.reason ? ` · ${escapeHtml(item.reason)}` : ""}</small></div><time>${escapeHtml(fmtDate(item.occurredAt))}</time></li>`).join("");
  const response = enquiry.hospitalResponse ? `<p>${escapeHtml(enquiry.hospitalResponse.text)}</p><small>${escapeHtml(enquiry.hospitalResponse.disclaimer)}</small>` : `<small>No hospital response yet.</small>`;
  const estimate = enquiry.estimate ? `<div class="detail-row"><span>Reference</span><strong>${escapeHtml(enquiry.estimate.reference)}</strong></div><div class="detail-row"><span>Illustrative amount</span><strong>${escapeHtml(enquiry.estimate.currency)} ${Number(enquiry.estimate.amount).toLocaleString(undefined, { minimumFractionDigits: 2 })}</strong></div><div class="detail-row"><span>Valid until</span><strong>${escapeHtml(enquiry.estimate.validUntil || "Not specified")}</strong></div><small>${escapeHtml(enquiry.estimate.disclaimer)}</small>` : `<small>No estimate yet.</small>`;
  const appointment = enquiry.appointment ? `<div class="detail-row"><span>Appointment</span><strong>${escapeHtml(fmtDate(enquiry.appointment.dateTime))}</strong></div><div class="detail-row"><span>Time zone</span><strong>${escapeHtml(enquiry.appointment.timeZone)}</strong></div><div class="detail-row"><span>Reference</span><strong>${escapeHtml(enquiry.appointment.reference)}</strong></div>` : `<small>No appointment coordinated.</small>`;
  const coordination = enquiry.coordination ? `<div class="detail-row"><span>Origin</span><strong>${escapeHtml(enquiry.coordination.originCity)}</strong></div><div class="detail-row"><span>Requested date</span><strong>${escapeHtml(fmtDay(enquiry.coordination.requestedDate))}</strong></div><small>Requested only — no bookings: ${enquiry.coordination.services.map(escapeHtml).join(", ")}.</small>` : `<small>No travel support requested.</small>`;
  const extraStep = extraWorkflowStep(enquiry);
  $("#caseContent").innerHTML = `
    <div class="case-head"><div><div class="eyebrow">CASE ${escapeHtml(enquiry.referenceNumber)}</div><h2>${escapeHtml(enquiry.patient.name)}</h2><p>${escapeHtml(enquiry.patient.country)} · ${escapeHtml(treatmentName(enquiry.treatmentId))} · Created ${escapeHtml(fmtDate(enquiry.createdAt))}</p></div><button class="close-button" type="button" data-close aria-label="Close">×</button></div>
    <div class="case-body">
      <div class="case-status-line"><span class="status-pill">${escapeHtml(STATUS_LABELS[enquiry.status] || enquiry.status)}</span><small>${escapeHtml(enquiry.patient.language)} · ${escapeHtml(hospitalName(enquiry.assignedHospitalId))}</small></div>
      <div class="case-grid">
        <section class="panel"><h3><span>◎</span> Patient enquiry</h3><div class="detail-row"><span>Email</span><strong>${escapeHtml(enquiry.patient.email)}</strong></div><div class="detail-row"><span>Preferred city</span><strong>${escapeHtml(enquiry.preferredCity || "No preference")}</strong></div><p style="margin-top:10px">${escapeHtml(enquiry.message)}</p></section>
        <section class="panel"><h3><span>▤</span> Documents &amp; consent</h3><div class="detail-row"><span>Processing</span><strong>${enquiry.consent.processing.granted ? "Granted" : "Withdrawn"}</strong></div><div class="detail-row"><span>Hospital sharing</span><strong>${enquiry.consent.hospitalSharing.granted ? `Granted · ${escapeHtml(hospitalName(enquiry.consent.hospitalSharing.recipientHospitalId))}` : "Not granted"}</strong></div>${documents}${state.user.role === "PATIENT" && enquiry.consent.processing.granted ? btn("withdraw", "Withdraw consent and revoke access", true) : ""}</section>
        <section class="panel"><h3><span>✳</span> Hospital response</h3>${response}</section>
        <section class="panel"><h3><span>◈</span> Estimate</h3>${estimate}</section>
        <section class="panel"><h3><span>◷</span> Appointment</h3>${appointment}</section>
        <section class="panel"><h3><span>↗</span> Coordination</h3>${coordination}</section>
      </div>
      <section class="panel workflow-panel"><h3><span>◉</span> Workflow &amp; audit trail</h3><ol class="timeline">${timeline}</ol></section>
      <section class="panel workflow-panel"><h3><span>→</span> Next step</h3><div class="steps">${currentStep(enquiry)}${extraStep}</div></section>
    </div>`;
}

function openCase(id) {
  renderCase(id);
  $("#caseDialog").showModal();
}

function activeEnquiry() {
  const enquiry = state.enquiries.find(item => item.id === state.currentId);
  if (!enquiry) throw new Error("This enquiry is no longer available.");
  return enquiry;
}

function selectedValue(name) {
  return $("#caseContent").querySelector(`[name="${name}"]`)?.value || "";
}

async function runAction(action, formData = {}) {
  const enquiry = activeEnquiry();
  const id = enquiry.id;
  const route = action === "withdraw"
    ? `/api/v1/enquiries/${encodeURIComponent(id)}/consent/withdraw`
    : `/api/v1/enquiries/${encodeURIComponent(id)}/${action}`;
  let payload = {};
  if (action === "share") {
    if (!$("#caseContent [data-consent]").checked) throw new Error("Please grant explicit hospital-sharing consent.");
    payload = { granted: true, hospitalId: selectedValue("hospitalId") };
  } else if (action === "assign") {
    payload = { hospitalId: selectedValue("hospitalId") };
  } else if (action === "hospital-review") {
    payload = { hospitalId: enquiry.assignedHospitalId };
  } else if (action === "response") {
    payload = { hospitalId: enquiry.assignedHospitalId, responseText: selectedValue("responseText") };
  } else if (action === "estimate") {
    payload = { hospitalId: enquiry.assignedHospitalId, amount: selectedValue("amount"), currency: selectedValue("currency"), validUntil: selectedValue("validUntil"), exclusions: selectedValue("exclusions") };
  } else if (action === "confirm") {
    payload = { confirmed: true };
  } else if (action === "appointment") {
    const localDate = selectedValue("dateTime");
    payload = { dateTime: localDate ? new Date(localDate).toISOString() : "", timeZone: selectedValue("timeZone"), type: "Hospital appointment" };
  } else if (action === "coordination") {
    payload = { originCity: selectedValue("originCity"), requestedDate: selectedValue("requestedDate") };
  } else if (action === "progress") {
    payload = { status: formData.status, reason: `Sample milestone: ${formData.status}` };
  }
  const response = await api(route, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(payload) });
  await refresh();
  if (response.enquiry?.status === "COMPLETED") showNotice("Journey completed. The entire workflow is recorded in its audit trail.");
  else showNotice("Workflow step saved.");
}

function confirmAction(title, message, action) {
  $("#confirmTitle").textContent = title;
  $("#confirmText").textContent = message;
  const overlay = $("#confirmDialog");
  overlay.hidden = false;
  $("#confirmCancel").focus();
  return new Promise(resolve => {
    const finish = value => {
      overlay.hidden = true;
      $("#confirmAccept").removeEventListener("click", accept);
      $("#confirmCancel").removeEventListener("click", cancel);
      resolve(value);
    };
    const accept = () => finish(true);
    const cancel = () => finish(false);
    $("#confirmAccept").addEventListener("click", accept, { once: true });
    $("#confirmCancel").addEventListener("click", cancel, { once: true });
    overlay.addEventListener("click", event => { if (event.target === overlay) finish(false); }, { once: true });
    document.addEventListener("keydown", event => { if (event.key === "Escape" && !overlay.hidden) finish(false); }, { once: true });
  }).then(accepted => accepted ? action() : undefined);
}

async function handleActionClick(action, button) {
  const messages = {
    share: ["Authorize sharing?", "Your enquiry will be shared only with this selected hospital. You can later withdraw processing consent to revoke access."],
    withdraw: ["Withdraw consent?", "Processing will stop, hospital access will be revoked and this enquiry will be cancelled."],
    assign: ["Assign this case?", "The case will be routed only to the hospital for which the patient granted sharing consent."],
    "hospital-review": ["Open assigned case?", "The assigned hospital user is opening this sample case."],
    response: ["Submit hospital response?", "This response will be recorded as hospital-authored content. It is not clinical advice."],
    estimate: ["Issue estimate?", "This illustrative amount is not a real quote or guarantee."],
    decision: ["Present estimate?", "The patient will be asked to decide whether to continue logistics coordination."],
    confirm: ["Confirm coordination?", "This confirms coordination only. It is not a medical treatment decision or promise of admission."],
    cancel: ["Cancel enquiry?", "This closes the request and immediately removes hospital assignment and sharing access."],
    decline: ["Decline this case?", "This closes hospital review for this case and removes the assignment."],
    hold: ["Put this case on hold?", "The current workflow status will be retained in the audit history."],
    "needs-information": ["Request more information?", "The case will pause until an authorized user resumes it."],
    resume: ["Resume this case?", "The case will return to its previous workflow status."]
  };
  if (messages[action]) {
    await confirmAction(messages[action][0], messages[action][1], () => runAction(action));
  } else if (action === "review") {
    await runAction("review");
  } else if (action === "appointment" || action === "coordination") {
    const form = $("#caseContent");
    const required = action === "appointment" ? ["dateTime", "timeZone"] : ["originCity", "requestedDate"];
    if (required.some(name => !selectedValue(name).trim())) {
      showNotice("Complete all required fields before continuing.", true);
      return;
    }
    await runAction(action);
  } else if (["ARRIVED", "TREATMENT_IN_PROGRESS", "COMPLETED"].includes(action)) {
    const message = action === "COMPLETED" ? ["Complete the journey?", "This marks only the sample coordination workflow complete, not medical treatment."] : ["Record progress?", `Record the ${action.toLowerCase().replaceAll("_", " ")} milestone in the timeline.`];
    await confirmAction(message[0], message[1], () => runAction("progress", { status: action }));
  }
}

$("#newEnquiryButton").addEventListener("click", () => $("#enquiryDialog").showModal());
$("#emptyNewButton").addEventListener("click", () => $("#enquiryDialog").showModal());
$("#refreshButton").addEventListener("click", refresh);
$("#openLoginButton").addEventListener("click", () => {
  location.hash = "login";
  $("#landingPage").hidden = true;
  $("#authPanel").hidden = false;
  $("#landingNav").hidden = true;
  $("#mobileNavToggle").hidden = true;
});
window.addEventListener("hashchange", () => {
  if (!state.user && location.hash !== "#login" && !$("#authPanel").hidden) showAuthentication();
});
$("#logoutButton").addEventListener("click", async () => {
  try {
    await api("/api/v1/auth/logout", { method: "POST" });
    state.enquiries = [];
    showAuthentication("You have signed out.");
    const csrf = await api("/api/v1/auth/csrf");
    state.csrfToken = csrf.token;
  } catch (error) {
    showNotice(error.message, true);
  }
});
$("#staffAccountForm").addEventListener("submit", async event => {
  event.preventDefault();
  const values = Object.fromEntries(new FormData(event.currentTarget).entries());
  if (values.role !== "HOSPITAL") delete values.hospitalId;
  try {
    await api("/api/v1/auth/accounts", {
      method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(values)
    });
    event.currentTarget.reset();
    $("#staffHospitalField").hidden = false;
    $("#staffHospitalSelect").required = true;
    showNotice("Staff account provisioned. The user must sign in with Google and verify email MFA.");
  } catch (error) {
    showNotice(error.message, true);
  }
});
$("#staffAccountForm").elements.role.addEventListener("change", event => {
  $("#staffHospitalField").hidden = event.currentTarget.value !== "HOSPITAL";
  $("#staffHospitalSelect").required = event.currentTarget.value === "HOSPITAL";
});
$("#signInTab").addEventListener("click", () => {
  state.authMode = "signin";
  updateAuthMode();
});
$("#registerTab").addEventListener("click", () => {
  state.authMode = "register";
  updateAuthMode();
});
$("#forgotPasswordButton").addEventListener("click", () => {
  state.authMode = "reset";
  updateAuthMode();
});
let pendingOtpEmail = "";
$("#otpRequestForm").addEventListener("submit", async event => {
  event.preventDefault();
  const email = new FormData(event.currentTarget).get("email");
  try {
    await api("/api/v1/auth/otp/request", {
      method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ email })
    });
    pendingOtpEmail = String(email);
    state.otpCodeSent = true;
    updateAuthMode();
    $("#otpVerifyForm").elements.code.focus();
    showAuthFeedback("If this address has a patient account, a sign-in code has been sent. Check your inbox.");
  } catch (error) {
    showAuthFeedback(error.message, true);
  }
});
let pendingRegistrationEmail = "";
$("#registerOtpRequestForm").addEventListener("submit", async event => {
  event.preventDefault();
  const email = new FormData(event.currentTarget).get("email");
  try {
    await api("/api/v1/auth/register/otp/request", {
      method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ email })
    });
    pendingRegistrationEmail = String(email);
    state.registrationCodeSent = true;
    updateAuthMode();
    $("#registerOtpVerifyForm").elements.code.focus();
    showAuthFeedback("If this email is eligible, a registration code has been sent. Check your inbox.");
  } catch (error) {
    showAuthFeedback(error.message, true);
  }
});
$("#registerOtpVerifyForm").addEventListener("submit", async event => {
  event.preventDefault();
  const data = Object.fromEntries(new FormData(event.currentTarget).entries());
  const code = data.code;
  const password = data.password;
  try {
    await api("/api/v1/auth/register/otp/verify", {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ email: pendingRegistrationEmail, code, password })
    });
    const user = await api("/api/v1/auth/me");
    showAuthenticatedWorkspace(user);
    event.currentTarget.reset();
    await refresh();
    history.replaceState(null, "", "/");
  } catch (error) {
    showAuthFeedback(error.message, true);
  }
});
let pendingPasswordResetEmail = "";
$("#passwordLoginForm").addEventListener("submit", async event => {
  event.preventDefault();
  const data = Object.fromEntries(new FormData(event.currentTarget).entries());
  try {
    await api("/api/v1/auth/password/login", {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify(data)
    });
    const user = await api("/api/v1/auth/me");
    showAuthenticatedWorkspace(user);
    event.currentTarget.reset();
    await refresh();
  } catch (error) {
    showAuthFeedback(error.message, true);
  }
});
$("#passwordResetRequestForm").addEventListener("submit", async event => {
  event.preventDefault();
  const email = new FormData(event.currentTarget).get("email");
  try {
    await api("/api/v1/auth/password/reset/request", {
      method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ email })
    });
    pendingPasswordResetEmail = String(email);
    state.resetCodeSent = true;
    updateAuthMode();
    $("#passwordResetVerifyForm").elements.code.focus();
    showAuthFeedback("If an active account exists, a password reset code has been sent.");
  } catch (error) {
    showAuthFeedback(error.message, true);
  }
});
$("#passwordResetVerifyForm").addEventListener("submit", async event => {
  event.preventDefault();
  const data = Object.fromEntries(new FormData(event.currentTarget).entries());
  try {
    await api("/api/v1/auth/password/reset/verify", {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ email: pendingPasswordResetEmail, code: data.code, password: data.password })
    });
    const user = await api("/api/v1/auth/me");
    showAuthenticatedWorkspace(user);
    event.currentTarget.reset();
    await refresh();
  } catch (error) {
    showAuthFeedback(error.message, true);
  }
});
$("#otpVerifyForm").addEventListener("submit", async event => {
  event.preventDefault();
  const code = new FormData(event.currentTarget).get("code");
  try {
    await api("/api/v1/auth/otp/verify", {
      method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ email: pendingOtpEmail, code })
    });
    const user = await api("/api/v1/auth/me");
    showAuthenticatedWorkspace(user);
    event.currentTarget.reset();
    await refresh();
    history.replaceState(null, "", "/");
  } catch (error) {
    showAuthFeedback(error.message, true);
  }
});
$("#staffMfaForm").addEventListener("submit", async event => {
  event.preventDefault();
  const code = new FormData(event.currentTarget).get("code");
  try {
    await api("/api/v1/auth/otp/mfa/verify", {
      method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ code })
    });
    const user = await api("/api/v1/auth/me");
    showAuthenticatedWorkspace(user);
    event.currentTarget.reset();
    await refresh();
    history.replaceState(null, "", "/");
  } catch (error) {
    showAuthFeedback(error.message, true);
  }
});
document.querySelectorAll("[data-close]").forEach(button => button.addEventListener("click", () => button.closest("dialog").close()));
$("#enquiryForm").addEventListener("submit", async event => {
  event.preventDefault();
  const form = event.currentTarget;
  if (state.busy) return;
  state.busy = true;
  const data = Object.fromEntries(new FormData(form).entries());
  data.consentToProcess = form.elements.consentToProcess.checked;
  try {
    const result = await api("/api/v1/enquiries", { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(data) });
    form.reset();
    $("#enquiryDialog").close();
    await refresh();
    openCase(result.enquiry.id);
    showNotice(`Enquiry ${result.enquiry.referenceNumber} submitted. Add the synthetic sample document to continue.`);
  } catch (error) {
    showNotice(error.message, true);
  } finally {
    state.busy = false;
  }
});

document.addEventListener("click", async event => {
  const caseButton = event.target.closest("[data-open]");
  if (caseButton) return openCase(caseButton.dataset.open);
  const actionButton = event.target.closest("[data-action]");
  if (!actionButton || state.busy) return;
  const action = actionButton.dataset.action;
  state.busy = true;
  actionButton.disabled = true;
  try {
    await handleActionClick(action, actionButton);
  } catch (error) {
    showNotice(error.message, true);
  } finally {
    state.busy = false;
    if (actionButton.isConnected) actionButton.disabled = false;
  }
});

document.addEventListener("change", async event => {
  const input = event.target.closest("[data-file]");
  if (!input?.files?.length || state.busy) return;
  const file = input.files[0];
  if (file.size > 1024 * 1024) {
    showNotice("Sample document exceeds the 1 MB local limit.", true);
    input.value = "";
    return;
  }
  if (!file.name.toLowerCase().endsWith(".txt") || (file.type && file.type !== "text/plain")) {
    showNotice("This local prototype accepts synthetic .txt samples only.", true);
    input.value = "";
    return;
  }
  state.busy = true;
  try {
    const formData = new FormData();
    formData.append("file", file);
    const result = await api(`/api/v1/enquiries/${encodeURIComponent(state.currentId)}/documents`, {
      method: "POST",
      body: formData
    });
    await refresh();
    showNotice(`Packaged synthetic sample attached (${result.document.sha256.slice(0, 12)}…). It has not been malware-scanned.`);
  } catch (error) {
    showNotice(error.message, true);
  } finally {
    state.busy = false;
    input.value = "";
  }
});

$("#enquiryDialog").addEventListener("click", event => { if (event.target === event.currentTarget) event.currentTarget.close(); });
$("#caseDialog").addEventListener("click", event => { if (event.target === event.currentTarget) event.currentTarget.close(); });
async function initialize() {
  try {
    const config = await api("/api/v1/auth/config");
    state.googleConfigured = config.googleConfigured;
    state.emailOtpConfigured = config.emailOtpConfigured;
    const csrf = await api("/api/v1/auth/csrf");
    state.csrfToken = csrf.token;
    const countries = await api("/api/v1/countries");
    state.countries = countries.countries || [];
    const user = await api("/api/v1/auth/me");
    showAuthenticatedWorkspace(user);
    await refresh();
  } catch (error) {
    showAuthentication();
  }
}

initialize();
