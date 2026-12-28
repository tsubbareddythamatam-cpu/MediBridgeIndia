(() => {
  const $ = selector => document.querySelector(selector);
  let account = null;
  let csrfToken = "";
  function notify(message, error = false) {
    const node = $("#staffNotice");
    node.textContent = message;
    node.classList.toggle("error", error);
    node.hidden = false;
  }
  async function api(path, options = {}) {
    const headers = { ...(options.headers || {}) };
    if (options.method && options.method !== "GET") {
      if (!csrfToken) {
        const csrf = await fetch("/api/v1/auth/csrf", { credentials: "same-origin" });
        if (!csrf.ok) throw new Error("Secure session expired. Sign in again.");
        csrfToken = (await csrf.json()).token;
      }
      headers["X-XSRF-TOKEN"] = csrfToken;
    }
    const response = await fetch(path, { ...options, credentials: "same-origin", headers });
    const result = response.headers.get("content-type")?.includes("application/json") ? await response.json() : null;
    if (!response.ok) throw new Error(result?.error?.message || `Request failed (${response.status}).`);
    return result;
  }
  const post = (path, body = {}) => api(path, {
    method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(body)
  });
  const patch = (path, body) => api(path, {
    method: "PATCH", headers: { "content-type": "application/json" }, body: JSON.stringify(body)
  });
  function addText(parent, tag, text, className = "") {
    const node = document.createElement(tag);
    node.textContent = text;
    if (className) node.className = className;
    parent.append(node);
    return node;
  }
  function actionButton(card, id, action, label, body = {}) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "primary case-block";
    button.textContent = label;
    button.addEventListener("click", async () => {
      button.disabled = true;
      try {
        await post(`/api/v1/enquiries/${encodeURIComponent(id)}/${action}`, body);
        notify("Case updated.");
        await load();
      } catch (error) { notify(error.message, true); }
      finally { button.disabled = false; }
    });
    card.append(button);
  }
  function workflowForm(card, id, action, title, fields, normalize = body => body) {
    const form = document.createElement("form");
    form.className = "form-grid case-block";
    addText(form, "h3", title);
    fields.forEach(field => {
      const label = document.createElement("label");
      label.textContent = field.label;
      const control = document.createElement(field.multiline ? "textarea" : "input");
      control.name = field.name;
      if (!field.multiline) control.type = field.type || "text";
      control.required = Boolean(field.required);
      if (field.value) control.value = field.value;
      if (field.min !== undefined) control.min = String(field.min);
      if (field.step !== undefined) control.step = String(field.step);
      if (field.maxLength !== undefined) control.maxLength = field.maxLength;
      label.append(control);
      form.append(label);
    });
    const submit = document.createElement("button");
    submit.type = "submit";
    submit.className = "primary wide";
    submit.textContent = `Save ${title.toLowerCase()}`;
    form.append(submit);
    form.addEventListener("submit", async event => {
      event.preventDefault();
      if (!form.reportValidity()) return;
      const body = normalize(Object.fromEntries(new FormData(form)));
      submit.disabled = true;
      try {
        await post(`/api/v1/enquiries/${encodeURIComponent(id)}/${action}`, body);
        notify(`${title} saved.`);
        await load();
      } catch (error) { notify(error.message, true); }
      finally { submit.disabled = false; }
    });
    card.append(form);
  }
  function renderCase(enquiry, workspace) {
    const card = document.createElement("article");
    card.className = "case-card";
    addText(card, "h2", `${enquiry.referenceNumber} · ${enquiry.patient.name}`);
    addText(card, "span", enquiry.status.replaceAll("_", " "), "status");
    const referral = enquiry.referral;
    if (referral) {
      addText(card, "p", `Referral ${referral.referenceNumber} · ${referral.status.replaceAll("_", " ")}`, "case-meta");
      if (referral.coordinatorEmail) addText(card, "p", `Assigned coordinator: ${referral.coordinatorEmail}`);
      if (referral.hospitalId) addText(card, "p", `Hospital ID: ${referral.hospitalId}`);
    }
    const treatment = workspace.treatments.find(value => value.id === enquiry.treatmentId);
    addText(card, "p", `${enquiry.patient.country} · ${treatment?.name || "Enquiry"} · ${enquiry.preferredCity || "City flexible"}`, "case-meta");
    addText(card, "p", enquiry.message);
    const role = account.role;
    if (["ADMIN", "COORDINATOR"].includes(role) && referral?.status === "NEW") {
      actionButton(card, enquiry.id, "contact", "Mark patient contacted", { note: "Contact attempt recorded by coordination staff." });
    }
    if (["ADMIN", "COORDINATOR"].includes(role) && referral && workspace.coordinators.length) {
      const coordinator = document.createElement("select");
      coordinator.setAttribute("aria-label", `Coordinator for ${referral.referenceNumber}`);
      coordinator.add(new Option("Assign coordinator", ""));
      workspace.coordinators.forEach(value => coordinator.add(new Option(value.email, value.id)));
      coordinator.value = referral.coordinatorId || "";
      const assignCoordinator = document.createElement("button");
      assignCoordinator.type = "button";
      assignCoordinator.className = "quiet case-block";
      assignCoordinator.textContent = "Save coordinator";
      assignCoordinator.addEventListener("click", async () => {
        if (!coordinator.value) return notify("Choose a coordinator.", true);
        try {
          await post(`/api/v1/enquiries/${encodeURIComponent(enquiry.id)}/assign-coordinator`, {
            coordinatorId: coordinator.value
          });
          notify("Coordinator assigned.");
          await load();
        } catch (error) { notify(error.message, true); }
      });
      card.append(coordinator, assignCoordinator);
    }
    if (role === "ADMIN" && enquiry.status === "SUBMITTED") actionButton(card, enquiry.id, "review", "Review and verify processing consent");
    if (role === "ADMIN" && enquiry.status === "CONSENT_VERIFIED" && enquiry.consent.hospitalSharing.granted) {
      const hospital = workspace.hospitals.find(item => item.id === enquiry.consent.hospitalSharing.recipientHospitalId);
      if (hospital?.verificationStatus === "VERIFIED") actionButton(card, enquiry.id, "assign", `Refer to ${hospital.name}`, { hospitalId: hospital.id });
      else addText(card, "p", "The consented hospital is not verified for referral; no case was shared.");
    }
    if (role === "HOSPITAL" && enquiry.status === "SENT_TO_HOSPITAL") actionButton(card, enquiry.id, "hospital-review", "Start hospital review");
    if (role === "HOSPITAL" && enquiry.status === "HOSPITAL_REVIEWING") {
      workflowForm(card, enquiry.id, "response", "Hospital response", [
        { name: "responseText", label: "Response (10–2,000 characters)", multiline: true, required: true, maxLength: 2000 }
      ]);
    }
    if (role === "HOSPITAL" && enquiry.status === "OPINION_RECEIVED") {
      workflowForm(card, enquiry.id, "estimate", "Treatment estimate", [
        { name: "amount", label: "Amount", type: "number", min: 0, step: 0.01, required: true },
        { name: "currency", label: "Currency code", required: true, value: "USD", maxLength: 3 },
        { name: "validUntil", label: "Valid until", type: "date" },
        { name: "exclusions", label: "Exclusions and notes", multiline: true, maxLength: 1000 }
      ]);
    }
    if (["ADMIN", "COORDINATOR"].includes(role) && enquiry.status === "PATIENT_CONFIRMED") {
      workflowForm(card, enquiry.id, "appointment", "Appointment", [
        { name: "dateTime", label: "Date and time", type: "datetime-local", required: true },
        { name: "timeZone", label: "Time zone", required: true, value: "Asia/Kolkata", maxLength: 80 },
        { name: "type", label: "Appointment type", value: "Hospital appointment", maxLength: 80 }
      ], body => ({ ...body, dateTime: new Date(body.dateTime).toISOString() }));
    }
    if (["ADMIN", "COORDINATOR"].includes(role) && enquiry.status === "APPOINTMENT_PLANNED") {
      workflowForm(card, enquiry.id, "coordination", "Travel coordination", [
        { name: "originCity", label: "Origin city", required: true, maxLength: 100 },
        { name: "requestedDate", label: "Requested date", type: "date", required: true }
      ]);
    }
    const progressMilestone = {
      TRAVEL_COORDINATION: "ARRIVED",
      ARRIVED: "TREATMENT_IN_PROGRESS",
      TREATMENT_IN_PROGRESS: "COMPLETED"
    }[enquiry.status];
    if (progressMilestone && ["ADMIN", "COORDINATOR"].includes(role)) {
      actionButton(card, enquiry.id, "progress", `Record ${progressMilestone.replaceAll("_", " ").toLowerCase()}`,
        { status: progressMilestone, reason: "Updated by the assigned coordination team." });
    }
    if (role === "COORDINATOR" && ["PATIENT_CONFIRMED", "APPOINTMENT_PLANNED", "TRAVEL_COORDINATION"].includes(enquiry.status)) {
      actionButton(card, enquiry.id, "hold", "Put case on hold", { reason: "Coordinator review requested." });
    }
    if (role === "ADMIN" && enquiry.status === "DECLINED" && referral?.status === "REJECTED") {
      actionButton(card, enquiry.id, "reopen", "Reopen for new patient consent");
    }
    if (["ADMIN", "COORDINATOR"].includes(role) && referral?.status === "FOLLOW_UP") {
      actionButton(card, enquiry.id, "follow-up", "Record follow-up", { note: "Follow-up contact completed." });
      actionButton(card, enquiry.id, "close", "Close referral", { note: "Follow-up completed." });
    }
    if (referral?.history?.length) {
      const details = document.createElement("details");
      details.className = "case-block";
      const summary = document.createElement("summary");
      summary.textContent = `Referral history (${referral.history.length})`;
      details.append(summary);
      referral.history.forEach(event => {
        const line = document.createElement("p");
        line.textContent = `${event.eventType.replaceAll("_", " ")} · ${event.from || "—"} → ${event.to} · ${event.actorEmail || event.actorRole} · ${event.note}`;
        details.append(line);
      });
      card.append(details);
    }
    if (enquiry.hospitalResponse) addText(card, "p", `Hospital response: ${enquiry.hospitalResponse.text}`);
    if (enquiry.estimate) addText(card, "p", `Estimate: ${enquiry.estimate.currency} ${enquiry.estimate.amount} · ${enquiry.estimate.reference}`);
    return card;
  }
  function renderLead(lead) {
    const card = document.createElement("article");
    card.className = "case-card";
    addText(card, "h3", `${lead.referenceNumber} · ${lead.name}`);
    addText(card, "p", `${lead.country} · ${lead.treatment} · ${lead.preferredCity} · ${lead.consultationMethod} · ${lead.travelTimeline}`, "case-meta");
    addText(card, "p", lead.message);
    addText(card, "small", `Processing consent ${lead.consentNoticeVersion}; hospital-sharing preference ${lead.sharingConsentGranted ? "recorded (named-hospital consent still required)" : "not granted"}.`);
    const status = document.createElement("select");
    status.setAttribute("aria-label", `Enquiry status for ${lead.referenceNumber}`);
    ["NEW", "CONTACTED", "CLOSED"].forEach(value => status.add(new Option(value, value)));
    status.value = lead.status;
    status.addEventListener("change", async () => {
      try {
        await api(`/api/v1/public-enquiries/${encodeURIComponent(lead.id)}/status`, {
          method: "PATCH", headers: { "content-type": "application/json" }, body: JSON.stringify({ status: status.value })
        });
        notify("Public enquiry updated.");
      } catch (error) { notify(error.message, true); }
    });
    card.append(status);
    return card;
  }
  const healthcareTransitions = {
    REQUESTED: ["REVIEWING", "CANCELLED"],
    REVIEWING: ["ASSIGNED", "DECLINED", "CANCELLED"],
    ASSIGNED: ["CONFIRMED", "CANCELLED"],
    CONFIRMED: ["IN_PROGRESS", "CANCELLED"],
    IN_PROGRESS: ["COMPLETED"]
  };
  function renderHealthcareRequest(request, providers) {
    const card = document.createElement("article");
    card.className = "case-card";
    addText(card, "h3", request.referenceNumber);
    addText(card, "span", request.status.replaceAll("_", " "), "status");
    addText(card, "p", `${request.serviceType.replaceAll("_", " ")} · ${request.city} · Preferred date ${request.preferredDate || "flexible"}`, "case-meta");
    addText(card, "p", request.message || "No additional details.");
    const nextOptions = healthcareTransitions[request.status] || [];
    if (!nextOptions.length) return card;
    const status = document.createElement("select");
    status.setAttribute("aria-label", `Next status for ${request.referenceNumber}`);
    nextOptions.forEach(value => status.add(new Option(value.replaceAll("_", " "), value)));
    const providerSelect = document.createElement("select");
    providerSelect.setAttribute("aria-label", `Verified provider for ${request.referenceNumber}`);
    providerSelect.add(new Option("Select a matching verified provider", ""));
    providers.filter(provider => provider.verificationStatus === "VERIFIED"
      && provider.serviceType === request.serviceType && provider.city.toLowerCase() === request.city.toLowerCase())
      .forEach(provider => providerSelect.add(new Option(`${provider.name} · ${provider.city}`, provider.id)));
    providerSelect.hidden = status.value !== "ASSIGNED";
    status.addEventListener("change", () => { providerSelect.hidden = status.value !== "ASSIGNED"; });
    const note = document.createElement("input");
    note.maxLength = 240;
    note.placeholder = "Optional staff note";
    note.setAttribute("aria-label", `Staff note for ${request.referenceNumber}`);
    const button = document.createElement("button");
    button.type = "button";
    button.className = "primary case-block";
    button.textContent = "Update request";
    button.addEventListener("click", async () => {
      if (status.value === "ASSIGNED" && !providerSelect.value) {
        notify("Select a verified provider for this service and city.", true);
        return;
      }
      button.disabled = true;
      try {
        await patch(`/api/v1/home-healthcare-requests/${encodeURIComponent(request.id)}`, {
          status: status.value,
          providerId: status.value === "ASSIGNED" ? providerSelect.value : "",
          note: note.value
        });
        notify("Home healthcare request updated.");
        await load();
      } catch (error) { notify(error.message, true); }
      finally { button.disabled = false; }
    });
    card.append(status, providerSelect, note, button);
    return card;
  }
  function renderProvider(provider) {
    const card = document.createElement("article");
    card.className = "case-card";
    addText(card, "h3", provider.name);
    addText(card, "p", `${provider.serviceType.replaceAll("_", " ")} · ${provider.city} · ${provider.contactEmail}`, "case-meta");
    addText(card, "span", provider.verificationStatus, "status");
    if (provider.verificationStatus === "PENDING") {
      const verify = document.createElement("button");
      verify.type = "button";
      verify.className = "primary case-block";
      verify.textContent = "Verify provider";
      verify.addEventListener("click", async () => {
        try {
          await patch(`/api/v1/admin/home-healthcare/providers/${encodeURIComponent(provider.id)}/verification`, {
            verificationStatus: "VERIFIED"
          });
          notify("Provider verified.");
          await load();
        } catch (error) { notify(error.message, true); }
      });
      card.append(verify);
    }
    return card;
  }
  function renderDoctor(doctor, hospitals) {
    const card = document.createElement("article");
    card.className = "case-card";
    addText(card, "h3", doctor.name);
    const hospital = hospitals.find(item => item.id === doctor.hospitalId);
    addText(card, "p", `${doctor.qualifications} · ${doctor.specialty} · ${doctor.experienceYears} years · ${hospital?.name || "Hospital association not found"}`, "case-meta");
    addText(card, "p", `Publication permission: ${doctor.publicationConsent ? "recorded" : "not recorded"}`);
    addText(card, "span", doctor.credentialStatus, "status");
    const updateVerification = async (credentialStatus, publicationConsent) => {
      try {
        await patch(`/api/v1/admin/doctors/${encodeURIComponent(doctor.id)}/verification`, {
          credentialStatus, publicationConsent
        });
        notify("Doctor profile verification updated.");
        await load();
      } catch (error) { notify(error.message, true); }
    };
    if (doctor.credentialStatus === "PENDING" || doctor.credentialStatus === "REJECTED") {
      if (doctor.publicationConsent) {
        const verify = document.createElement("button");
        verify.type = "button";
        verify.className = "primary case-block";
        verify.textContent = "Verify and publish profile";
        verify.addEventListener("click", () => updateVerification("VERIFIED", true));
        card.append(verify);
      } else {
        addText(card, "p", "Record explicit publication permission before a profile can be published.");
      }
      if (doctor.credentialStatus !== "REJECTED") {
        const reject = document.createElement("button");
        reject.type = "button";
        reject.className = "quiet case-block";
        reject.textContent = "Reject profile";
        reject.addEventListener("click", () => updateVerification("REJECTED", false));
        card.append(reject);
      }
    } else if (doctor.publicationConsent) {
      const withdraw = document.createElement("button");
      withdraw.type = "button";
      withdraw.className = "quiet case-block";
      withdraw.textContent = "Withdraw publication permission";
      withdraw.addEventListener("click", () => updateVerification("VERIFIED", false));
      card.append(withdraw);
    }
    const edit = document.createElement("details");
    const editSummary = document.createElement("summary");
    editSummary.textContent = "Edit doctor profile";
    const form = document.createElement("form");
    form.className = "form-grid";
    labeledControl(form, "Name", "name", doctor.name, "text", true);
    labeledControl(form, "Qualifications", "qualifications", doctor.qualifications, "text", true);
    labeledControl(form, "Specialty", "specialty", doctor.specialty, "text", true);
    labeledControl(form, "Experience years", "experienceYears", doctor.experienceYears, "number", true);
    const hospitalLabel = document.createElement("label");
    hospitalLabel.textContent = "Hospital association";
    const hospitalSelect = document.createElement("select");
    hospitalSelect.name = "hospitalId";
    hospitalSelect.required = true;
    hospitals.filter(value => value.verificationStatus === "VERIFIED" && value.partnershipStatus === "ACTIVE")
      .forEach(value => hospitalSelect.add(new Option(`${value.name} · ${value.city}`, value.id)));
    hospitalSelect.value = doctor.hospitalId;
    hospitalLabel.append(hospitalSelect);
    form.append(hospitalLabel);
    labeledControl(form, "Languages, comma separated", "languages", doctor.languages.join(", "), "text", true);
    labeledControl(form, "Consultation availability", "consultationAvailability", doctor.consultationAvailability);
    const save = document.createElement("button");
    save.type = "submit";
    save.className = "primary wide";
    save.textContent = "Save and return to pending verification";
    form.append(save);
    form.addEventListener("submit", async event => {
      event.preventDefault();
      if (!form.reportValidity()) return;
      const body = Object.fromEntries(new FormData(form));
      body.experienceYears = Number(body.experienceYears);
      body.languages = csvValues(body.languages);
      try {
        await patch(`/api/v1/admin/doctors/${encodeURIComponent(doctor.id)}`, body);
        notify("Doctor profile updated and unpublished pending reverification.");
        await load();
      } catch (error) { notify(error.message, true); }
    });
    edit.append(editSummary, form);
    card.append(edit);
    return card;
  }
  const csvValues = value => value.split(",").map(item => item.trim()).filter(Boolean);
  function labeledControl(parent, title, name, value, type = "text", required = false) {
    const label = document.createElement("label");
    label.textContent = title;
    const input = document.createElement(type === "textarea" ? "textarea" : "input");
    input.name = name;
    if (type !== "textarea") input.type = type;
    if (value !== undefined && value !== null) input.value = String(value);
    input.required = required;
    label.append(input);
    parent.append(label);
    return input;
  }
  function renderManagedHospital(hospital) {
    const card = document.createElement("article");
    card.className = "case-card";
    addText(card, "h3", hospital.name);
    const form = document.createElement("form");
    form.className = "form-grid";
    labeledControl(form, "Name", "name", hospital.name, "text", true);
    labeledControl(form, "City", "city", hospital.city, "text", true);
    labeledControl(form, "Country", "country", hospital.country, "text", true);
    labeledControl(form, "Address", "address", hospital.address);
    labeledControl(form, "Specialties, comma separated", "specialties", hospital.specialties.join(", "), "text", true);
    labeledControl(form, "Facilities, comma separated", "facilities", hospital.facilities.join(", "));
    labeledControl(form, "Accreditations, comma separated", "accreditations", hospital.accreditations.join(", "));
    labeledControl(form, "Verified contact email", "verifiedContactEmail", hospital.verifiedContactEmail, "email");
    labeledControl(form, "Verified contact phone", "verifiedContactPhone", hospital.verifiedContactPhone, "tel");
    const verification = document.createElement("label");
    verification.textContent = "Verification";
    const verificationSelect = document.createElement("select");
    verificationSelect.name = "verificationStatus";
    ["PENDING", "VERIFIED", "REJECTED"].forEach(value => verificationSelect.add(new Option(value, value)));
    verificationSelect.value = ["PENDING", "VERIFIED", "REJECTED"].includes(hospital.verificationStatus)
      ? hospital.verificationStatus : "PENDING";
    verification.append(verificationSelect);
    form.append(verification);
    const partnership = document.createElement("label");
    partnership.textContent = "Partnership";
    const partnershipSelect = document.createElement("select");
    partnershipSelect.name = "partnershipStatus";
    ["PENDING", "ACTIVE", "SUSPENDED", "TERMINATED"].forEach(value => partnershipSelect.add(new Option(value, value)));
    partnershipSelect.value = hospital.partnershipStatus;
    partnership.append(partnershipSelect);
    form.append(partnership);
    const international = document.createElement("label");
    international.className = "check wide";
    const internationalInput = document.createElement("input");
    internationalInput.type = "checkbox";
    internationalInput.name = "internationalPatientDepartment";
    internationalInput.checked = hospital.internationalPatientDepartment;
    international.append(internationalInput, document.createTextNode(" International patient department"));
    form.append(international);
    const save = document.createElement("button");
    save.type = "submit";
    save.className = "primary wide";
    save.textContent = "Save hospital";
    form.append(save);
    form.addEventListener("submit", async event => {
      event.preventDefault();
      if (!form.reportValidity()) return;
      const body = Object.fromEntries(new FormData(form));
      body.specialties = csvValues(body.specialties);
      body.facilities = csvValues(body.facilities || "");
      body.accreditations = csvValues(body.accreditations || "");
      body.internationalPatientDepartment = internationalInput.checked;
      try {
        await patch(`/api/v1/admin/hospitals/${encodeURIComponent(hospital.id)}`, body);
        notify("Hospital record updated.");
        await load();
      } catch (error) { notify(error.message, true); }
    });
    card.append(form);
    return card;
  }
  function renderManagedTreatment(treatment) {
    const card = document.createElement("article");
    card.className = "case-card";
    const form = document.createElement("form");
    form.className = "form-grid";
    labeledControl(form, "Name", "name", treatment.name, "text", true);
    labeledControl(form, "Category", "category", treatment.category, "text", true);
    labeledControl(form, "Description", "description", treatment.description, "textarea");
    const statusLabel = document.createElement("label");
    statusLabel.textContent = "Publication";
    const status = document.createElement("select");
    status.name = "publicationStatus";
    ["DRAFT", "PUBLISHED", "ARCHIVED"].forEach(value => status.add(new Option(value, value)));
    status.value = treatment.publicationStatus;
    statusLabel.append(status);
    form.append(statusLabel);
    const activeLabel = document.createElement("label");
    activeLabel.className = "check";
    const active = document.createElement("input");
    active.type = "checkbox";
    active.name = "active";
    active.checked = treatment.active;
    activeLabel.append(active, document.createTextNode(" Active"));
    form.append(activeLabel);
    const save = document.createElement("button");
    save.type = "submit";
    save.className = "primary wide";
    save.textContent = "Save treatment";
    form.append(save);
    form.addEventListener("submit", async event => {
      event.preventDefault();
      const body = Object.fromEntries(new FormData(form));
      body.active = active.checked;
      try {
        await patch(`/api/v1/admin/treatments/${encodeURIComponent(treatment.id)}`, body);
        notify("Treatment saved.");
        await load();
      } catch (error) { notify(error.message, true); }
    });
    card.append(form);
    return card;
  }
  function renderManagedContent(page) {
    const card = document.createElement("article");
    card.className = "case-card";
    addText(card, "h3", `${page.title} · ${page.contentType} · ${page.publicationStatus}`);
    const edit = document.createElement("button");
    edit.type = "button";
    edit.className = "quiet";
    edit.textContent = "Edit";
    edit.addEventListener("click", () => {
      const form = $("#contentForm");
      ["id", "slug", "title", "summary", "body", "seoTitle", "seoDescription", "contentType", "publicationStatus"]
        .forEach(key => { form.elements[key].value = page[key] || ""; });
      form.scrollIntoView({ behavior: "smooth", block: "start" });
    });
    card.append(edit);
    return card;
  }
  function renderManagedUser(user, hospitals) {
    const card = document.createElement("article");
    card.className = "case-card";
    addText(card, "h3", user.email);
    const form = document.createElement("form");
    form.className = "form-grid";
    const roleLabel = document.createElement("label");
    roleLabel.textContent = "Role";
    const role = document.createElement("select");
    role.name = "role";
    ["ADMIN", "COORDINATOR", "CONTENT_MANAGER", "HOSPITAL"].forEach(value => role.add(new Option(value, value)));
    role.value = user.role;
    roleLabel.append(role);
    form.append(roleLabel);
    const hospitalLabel = document.createElement("label");
    hospitalLabel.textContent = "Hospital assignment";
    const hospital = document.createElement("select");
    hospital.name = "hospitalId";
    hospital.add(new Option("Select verified hospital", ""));
    hospitals.filter(value => value.verificationStatus === "VERIFIED" && value.partnershipStatus === "ACTIVE")
      .forEach(value => hospital.add(new Option(`${value.name} · ${value.city}`, value.id)));
    hospital.value = user.hospitalId || "";
    hospitalLabel.append(hospital);
    hospitalLabel.hidden = role.value !== "HOSPITAL";
    form.append(hospitalLabel);
    role.addEventListener("change", () => { hospitalLabel.hidden = role.value !== "HOSPITAL"; });
    const activeLabel = document.createElement("label");
    activeLabel.className = "check";
    const active = document.createElement("input");
    active.type = "checkbox";
    active.checked = user.active;
    activeLabel.append(active, document.createTextNode(" Active"));
    form.append(activeLabel);
    const save = document.createElement("button");
    save.type = "submit";
    save.className = "primary wide";
    save.textContent = "Update staff account";
    form.append(save);
    form.addEventListener("submit", async event => {
      event.preventDefault();
      try {
        await patch(`/api/v1/admin/users/${encodeURIComponent(user.id)}`, {
          role: role.value, active: active.checked, hospitalId: hospital.value
        });
        notify("Staff account updated.");
        await load();
      } catch (error) { notify(error.message, true); }
    });
    card.append(form);
    return card;
  }
  function renderDeletionRequest(request) {
    const card = document.createElement("article");
    card.className = "case-card";
    addText(card, "h3", `${request.status} · ${request.patientEmail}`);
    addText(card, "p", `Requested ${request.requestedAt || "date unavailable"} · ${request.reviewNote || "No review note."}`, "case-meta");
    if (request.status !== "REQUESTED") return card;
    const note = document.createElement("input");
    note.maxLength = 500;
    note.placeholder = "Review note";
    const reject = document.createElement("button");
    reject.type = "button";
    reject.className = "quiet case-block";
    reject.textContent = "Reject request";
    reject.addEventListener("click", () => reviewDeletion(request.id, "REJECTED", note.value));
    const complete = document.createElement("button");
    complete.type = "button";
    complete.className = "primary case-block";
    complete.textContent = "Approve and erase patient data";
    complete.addEventListener("click", () => {
      if (window.confirm("This permanently removes the patient's account, enquiries, documents, public leads, and home healthcare requests. Continue?")) {
        reviewDeletion(request.id, "COMPLETED", note.value);
      }
    });
    card.append(note, reject, complete);
    return card;
  }
  async function reviewDeletion(id, status, note) {
    try {
      await patch(`/api/v1/admin/privacy/deletion-requests/${encodeURIComponent(id)}`, { status, note });
      notify(status === "COMPLETED" ? "Patient data deletion completed." : "Deletion request rejected.");
      await load();
    } catch (error) { notify(error.message, true); }
  }
  async function load() {
    const workspace = await api("/api/v1/workspace");
    const caseManagers = ["ADMIN", "COORDINATOR"].includes(account.role);
    const admin = account.role === "ADMIN";
    const contentAccess = admin || account.role === "CONTENT_MANAGER";
    $("#contentManagement").hidden = !contentAccess;
    workspace.coordinators = caseManagers
      ? (await api("/api/v1/admin/coordinators")).coordinators
      : [];
    $("#activeCount").textContent = String(workspace.enquiries.filter(item => !["COMPLETED", "CANCELLED", "DECLINED"].includes(item.status)).length);
    $("#hospitalCount").textContent = String(workspace.hospitals.length);
    const cases = $("#staffCases");
    cases.replaceChildren(...workspace.enquiries.map(item => renderCase(item, workspace)));
    if (caseManagers) {
      $("#publicLeadSection").hidden = false;
      $("#publicLeads").replaceChildren(...(workspace.publicEnquiries || []).map(renderLead));
      $("#healthcareManagement").hidden = false;
      $("#providerManagement").hidden = account.role !== "ADMIN";
      $("#doctorManagement").hidden = account.role !== "ADMIN";
      const [requestsResult, providersResult] = await Promise.all([
        api("/api/v1/home-healthcare-requests"),
        api("/api/v1/admin/home-healthcare/providers")
      ]);
      $("#healthcareManagementList").replaceChildren(
        ...requestsResult.requests.map(request => renderHealthcareRequest(request, providersResult.providers)));
      $("#providers").replaceChildren(...providersResult.providers.map(renderProvider));
      if (account.role === "ADMIN") {
        const doctorResult = await api("/api/v1/admin/doctors");
        $("#doctorRecords").replaceChildren(...doctorResult.doctors.map(doctor => renderDoctor(doctor, workspace.hospitals)));
        const doctorHospital = $("#doctorForm [name=hospitalId]");
        doctorHospital.replaceChildren(new Option("Select hospital", ""),
            ...workspace.hospitals.filter(hospital => hospital.verificationStatus === "VERIFIED" && hospital.partnershipStatus === "ACTIVE")
            .map(hospital => new Option(`${hospital.name} · ${hospital.city}`, hospital.id)));
      }
      const referralCounts = new Map();
      workspace.enquiries.forEach(item => {
        const status = item.referral?.status || "UNKNOWN";
        referralCounts.set(status, (referralCounts.get(status) || 0) + 1);
      });
      $("#referralReport").hidden = false;
      $("#referralSummary").replaceChildren(...[...referralCounts.entries()].map(([status, count]) => {
        const summary = document.createElement("article");
        summary.className = "form-card";
        addText(summary, "h3", status.replaceAll("_", " "));
        addText(summary, "strong", String(count));
        return summary;
      }));
      $("#auditSection").hidden = false;
      $("#auditEvents").replaceChildren(...workspace.auditLog.map(event => {
        const card = document.createElement("article");
        card.className = "case-card";
        addText(card, "h3", `${event.action} · ${event.referenceNumber || "system event"}`);
        addText(card, "p", `${event.actor} · ${event.occurredAt}`);
        const details = document.createElement("pre");
        details.textContent = JSON.stringify(event.details, null, 2);
        card.append(details);
        return card;
      }));
    }
    if (contentAccess) {
      const content = await api("/api/v1/admin/content/pages");
      $("#managedContent").replaceChildren(...content.pages.map(renderManagedContent));
    }
    if (admin) {
      $("#hospitalManagement").hidden = false;
      $("#treatmentManagement").hidden = false;
      $("#adminUsersPanel").hidden = false;
      $("#patientManagement").hidden = false;
      $("#privacyManagement").hidden = false;
      $("#retentionManagement").hidden = false;
      const [hospitals, treatments, users, patients, deletion, retention, reports, retentionRuns] = await Promise.all([
        api("/api/v1/admin/hospitals"),
        api("/api/v1/admin/treatments"),
        api("/api/v1/admin/users"),
        api("/api/v1/admin/patients"),
        api("/api/v1/admin/privacy/deletion-requests"),
        api("/api/v1/admin/retention-policy"),
        api("/api/v1/admin/reports"),
        api("/api/v1/admin/retention-policy/runs")
      ]);
      $("#managedHospitals").replaceChildren(...hospitals.hospitals.map(renderManagedHospital));
      $("#managedTreatments").replaceChildren(...treatments.treatments.map(renderManagedTreatment));
      $("#managedUsers").replaceChildren(...users.users.map(item => renderManagedUser(item, hospitals.hospitals)));
      $("#managedPatients").replaceChildren(...patients.patients.map(patient => {
        const card = document.createElement("article");
        card.className = "case-card";
        addText(card, "h3", patient.email);
        addText(card, "p", `${patient.enquiryCount} enquiries · ${patient.homeHealthcareRequestCount} home healthcare requests · Account ${patient.id}`, "case-meta");
        if (patient.deletionPending) addText(card, "span", "Deletion request pending", "status");
        return card;
      }));
      $("#deletionRequests").replaceChildren(...deletion.requests.map(renderDeletionRequest));
      $("#retentionForm [name=retentionDays]").value = retention.configured ? retention.policy.retentionDays : "";
      $("#retentionForm [name=enabled]").checked = retention.configured && retention.policy.enabled;
      $("#retentionState").textContent = retention.configured
        ? `Retention ${retention.policy.enabled ? "enabled" : "disabled"} · ${retention.policy.retentionDays} days · last policy update ${retention.policy.updatedAt}`
        : "Retention is unconfigured and disabled.";
      $("#retentionRuns").replaceChildren(...retentionRuns.runs.map(run => {
        const card = document.createElement("article");
        card.className = "case-card";
        addText(card, "p", `${run.completedAt} · ${run.policyDays} days`, "case-meta");
        addText(card, "p", `${run.deletedEnquiries} enquiries · ${run.deletedPublicEnquiries} public enquiries · ${run.deletedHomeHealthcareRequests} home healthcare requests deleted.`);
        return card;
      }));
      $("#referralSummary").replaceChildren(...reports.referralsByStatus.map(({ status, count }) => {
        const summary = document.createElement("article");
        summary.className = "form-card";
        addText(summary, "h3", status.replaceAll("_", " "));
        addText(summary, "strong", String(count));
        return summary;
      }));
    }
    const hospitalSelect = $("#accountForm [name=hospitalId]");
    if (hospitalSelect) {
      hospitalSelect.replaceChildren(...workspace.hospitals
        .filter(item => item.verificationStatus === "VERIFIED" && item.partnershipStatus === "ACTIVE")
        .map(item => new Option(`${item.name} · ${item.city}`, item.id)));
    }
  }
  async function init() {
    try {
      account = await api("/api/v1/auth/me");
      if (!["ADMIN", "COORDINATOR", "HOSPITAL", "CONTENT_MANAGER"].includes(account.role)) {
        $("#staffAccessDenied").hidden = false;
        $("#staffCases").hidden = true;
        return;
      }
      $("#staffAccount").textContent = `${account.email} · ${account.role}`;
      $("#adminAccounts").hidden = account.role !== "ADMIN";
      $("#accountForm [name=role]").addEventListener("change", event => {
        $("#accountHospitalField").hidden = event.currentTarget.value !== "HOSPITAL";
        $("#accountForm [name=hospitalId]").required = event.currentTarget.value === "HOSPITAL";
      });
      await load();
    } catch {
      location.replace("/staff-login.html");
    }
  }
  $("#accountForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    try {
      const body = Object.fromEntries(new FormData(form));
      if (body.role !== "HOSPITAL") delete body.hospitalId;
      await post("/api/v1/auth/accounts", body);
      notify("Staff account provisioned.");
      form.reset();
    } catch (error) { notify(error.message, true); }
  });
  $("#providerForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    if (!form.reportValidity()) return;
    try {
      await post("/api/v1/admin/home-healthcare/providers", Object.fromEntries(new FormData(form)));
      notify("Provider record created in pending-verification status.");
      form.reset();
      await load();
    } catch (error) { notify(error.message, true); }
  });
  $("#doctorForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    if (!form.reportValidity()) return;
    const body = Object.fromEntries(new FormData(form));
    body.experienceYears = Number(body.experienceYears);
    body.languages = body.languages.split(",").map(value => value.trim()).filter(Boolean);
    body.publicationConsent = form.elements.publicationConsent.checked;
    try {
      await post("/api/v1/admin/doctors", body);
      notify("Doctor profile added in pending-verification status.");
      form.reset();
      await load();
    } catch (error) { notify(error.message, true); }
  });
  $("#hospitalCreateForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    if (!form.reportValidity()) return;
    const body = Object.fromEntries(new FormData(form));
    body.specialties = csvValues(body.specialties);
    body.facilities = csvValues(body.facilities || "");
    body.accreditations = csvValues(body.accreditations || "");
    try {
      await post("/api/v1/admin/hospitals", body);
      notify("Hospital record created pending verification and partnership review.");
      form.reset();
      await load();
    } catch (error) { notify(error.message, true); }
  });
  $("#treatmentCreateForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    if (!form.reportValidity()) return;
    try {
      await post("/api/v1/admin/treatments", Object.fromEntries(new FormData(form)));
      notify("Treatment created as a draft.");
      form.reset();
      await load();
    } catch (error) { notify(error.message, true); }
  });
  $("#contentForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    if (!form.reportValidity()) return;
    const values = Object.fromEntries(new FormData(form));
    const id = values.id;
    delete values.id;
    try {
      if (id) await patch(`/api/v1/admin/content/pages/${encodeURIComponent(id)}`, values);
      else await post("/api/v1/admin/content/pages", values);
      notify("Content saved.");
      form.reset();
      form.elements.id.value = "";
      await load();
    } catch (error) { notify(error.message, true); }
  });
  $("#contentNewButton").addEventListener("click", () => {
    $("#contentForm").reset();
    $("#contentForm").elements.id.value = "";
    $("#contentForm").elements.publicationStatus.value = "DRAFT";
  });
  $("#retentionForm").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.currentTarget;
    if (!form.reportValidity()) return;
    const values = Object.fromEntries(new FormData(form));
    try {
      await api("/api/v1/admin/retention-policy", {
        method: "PUT",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({
          retentionDays: Number(values.retentionDays),
          enabled: form.elements.enabled.checked
        })
      });
      notify("Retention policy saved.");
      await load();
    } catch (error) { notify(error.message, true); }
  });
  $("#staffLogout").addEventListener("click", async () => {
    try { await api("/api/v1/auth/logout", { method: "POST" }); }
    finally { location.replace("/staff-login.html"); }
  });
  init();
})();
