// MediBridge India — public enquiry endpoint (Cloudflare Pages Function)
// Route: POST /api/v1/public-enquiries  (same domain as the static site)
// Flow: validate -> save to D1 (binding: DB) -> team mail via Cloudflare
// Email Sending REST API (free to verified destination) and, when configured,
// patient confirmation via Resend.
// Secrets/vars (set in Cloudflare dashboard, never in code):
//   CF_EMAIL_TOKEN  (secret)  Cloudflare API token with Email Sending permission
//   CF_ACCOUNT_ID   (var)     Cloudflare account id
//   RESEND_API_KEY  (secret)  Resend API key with "Sending access"
//   MAIL_FROM       (var)     e.g. MediBridge India <care@medibridge-india.com>
//   TEAM_EMAIL      (var)     default: care.medibridgeindia@gmail.com

const MAX_BODY_BYTES = 16 * 1024;
const ALLOWED_CITIES = new Set([
  "Flexible / not sure yet",
  "New Delhi",
  "Mumbai",
  "Chennai",
  "Hyderabad",
  "Bengaluru",
]);
const RATE_LIMIT_PER_IP_PER_HOUR = 5;
const RATE_LIMIT_PER_EMAIL_PER_DAY = 3;
const CONSULTATION_METHODS = new Set(["WHATSAPP", "PHONE", "EMAIL", "VIDEO_CALL"]);
const TRAVEL_TIMELINES = new Set(["ASAP", "WITHIN_1_MONTH", "1_TO_3_MONTHS", "OVER_3_MONTHS", "UNSURE"]);

function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
    },
  });
}

function clean(value, max) {
  return typeof value === "string" ? value.trim().slice(0, max) : "";
}

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, (ch) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
  }[ch]));
}

function validate(input) {
  const errors = [];
  const data = {
    name: clean(input.name, 120),
    email: clean(input.email, 254).toLowerCase(),
    country: clean(input.country, 2).toUpperCase(),
    phone: clean(input.phone, 25),
    treatmentId: clean(input.treatmentId, 50),
    preferredCity: clean(input.preferredCity, 100),
    message: clean(input.message, 1000),
    consentToProcess: input.consentToProcess === true,
    clientRequestId: clean(input.clientRequestId, 64),
    consultationMethod: clean(input.consultationMethod, 40),
    travelTimeline: clean(input.travelTimeline, 40),
    consentToShareWithHospital: input.consentToShareWithHospital === true,
  };
  if (data.name.length < 2) errors.push("name");
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(data.email)) errors.push("email");
  if (!/^[A-Z]{2}$/.test(data.country)) errors.push("country");
  if (!/^\+?[0-9][0-9 ()-]{6,24}$/.test(data.phone)) errors.push("phone");
  if (!/^[A-Za-z0-9_-]{1,50}$/.test(data.treatmentId)) errors.push("treatmentId");
  if (!ALLOWED_CITIES.has(data.preferredCity)) errors.push("preferredCity");
  if (data.message.length < 5) errors.push("message");
  if (!data.consentToProcess) errors.push("consentToProcess");
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(data.clientRequestId)) errors.push("clientRequestId");
  if (!CONSULTATION_METHODS.has(data.consultationMethod)) errors.push("consultationMethod");
  if (!TRAVEL_TIMELINES.has(data.travelTimeline)) errors.push("travelTimeline");
  if (input.consentToShareWithHospital !== undefined && typeof input.consentToShareWithHospital !== "boolean") {
    errors.push("consentToShareWithHospital");
  }
  return { data, errors };
}

function formatSubmittedIst(isoUtc) {
  // Display-only conversion for enquiry mails. The stored created_at stays
  // UTC ISO in D1 (rate limits compare against UTC), only the mail shows IST.
  const formatted = new Intl.DateTimeFormat("en-IN", {
    timeZone: "Asia/Kolkata",
    day: "2-digit",
    month: "short",
    year: "numeric",
    hour: "numeric",
    minute: "2-digit",
    second: "2-digit",
    hour12: true,
  }).format(new Date(isoUtc)).replace(/\b(am|pm)\b/i, (s) => s.toUpperCase());
  return `${formatted} IST`;
}

function makeReference() {
  const alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
  const bytes = new Uint8Array(6);
  crypto.getRandomValues(bytes);
  const suffix = [...bytes].map((b) => alphabet[b % alphabet.length]).join("");
  const day = new Date().toISOString().slice(0, 10).replaceAll("-", "");
  return `MB-${day}-${suffix}`;
}

async function sha256Hex(text) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

async function sendResendMail(env, { to, replyTo, subject, text, html }) {
  const response = await fetch("https://api.resend.com/emails", {
    method: "POST",
    headers: {
      authorization: `Bearer ${env.RESEND_API_KEY}`,
      "content-type": "application/json",
    },
    body: JSON.stringify({
      from: String(env.MAIL_FROM || "").replace(/medibridgeindia\.dpdns\.org/g, "medibridge-india.com"),
      to: [to],
      reply_to: replyTo,
      subject,
      text,
      html,
    }),
  });
  if (!response.ok) {
    const detail = (await response.text()).slice(0, 300);
    throw new Error(`Resend ${response.status}: ${detail}`);
  }
  const result = await response.json().catch(() => ({}));
  return result.id || "";
}

function parseMailFrom(value) {
  const match = String(value || "").match(/^(.*?)\s*<([^>]+)>$/);
  if (match) return { name: match[1].trim(), address: match[2].trim() };
  return { name: "MediBridge India", address: String(value || "").trim() };
}

async function sendAppsScriptMail(env, { to, subject, text, html }) {
  const response = await fetch(env.APPS_SCRIPT_URL, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ secret: env.APPS_SCRIPT_SECRET, to, subject, text, html }),
    redirect: "follow",
  });
  const result = await response.json().catch(() => ({}));
  if (!response.ok || result.ok !== true) {
    throw new Error(`Apps Script mail ${response.status}: ${String(result.error || "unknown").slice(0, 200)}`);
  }
  return "apps-script";
}

async function sendCloudflareMail(env, { to, replyTo, subject, text, html }) {
  const from = parseMailFrom(String(env.MAIL_FROM || "").replace(/medibridgeindia\.dpdns\.org/g, "medibridge-india.com"));
  const response = await fetch(
    `https://api.cloudflare.com/client/v4/accounts/${env.CF_ACCOUNT_ID}/email/sending/send`,
    {
      method: "POST",
      headers: {
        authorization: `Bearer ${env.CF_EMAIL_TOKEN}`,
        "content-type": "application/json",
      },
      body: JSON.stringify({
        from: { address: from.address, name: from.name },
        to: [{ address: to }],
        reply_to: replyTo ? { address: replyTo } : undefined,
        subject,
        text,
        html,
      }),
    },
  );
  const result = await response.json().catch(() => ({}));
  if (!response.ok || result.success === false) {
    const detail = JSON.stringify(result.errors || result).slice(0, 300);
    throw new Error(`Cloudflare Email ${response.status}: ${detail}`);
  }
  return result.result?.message_id || result.result?.id || "";
}

export async function onRequestPost(context) {
  const { request, env } = context;

  if (!env.DB) {
    return json({ error: { message: "Enquiry storage is not configured yet." } }, 503);
  }

  // Same-domain only: reject cross-site POSTs when an Origin header is present.
  const origin = request.headers.get("origin");
  if (origin) {
    try {
      if (new URL(origin).host !== new URL(request.url).host) {
        return json({ error: { message: "Invalid origin." } }, 403);
      }
    } catch {
      return json({ error: { message: "Invalid origin." } }, 403);
    }
  }

  if (!(request.headers.get("content-type") || "").includes("application/json")) {
    return json({ error: { message: "Expected JSON." } }, 415);
  }

  const raw = await request.text();
  if (raw.length > MAX_BODY_BYTES) {
    return json({ error: { message: "Enquiry is too large." } }, 413);
  }

  let input;
  try {
    input = JSON.parse(raw);
  } catch {
    return json({ error: { message: "Invalid JSON." } }, 400);
  }
  if (!input || typeof input !== "object" || Array.isArray(input)) {
    return json({ error: { message: "Expected an enquiry object." } }, 400);
  }

  // Honeypot: real users never fill the hidden "website" field.
  // Silently drop bot submissions without saving or mailing.
  if (clean(input.website, 200)) {
    return json({ referenceNumber: makeReference(), emailNotificationsSent: false, saved: false }, 201);
  }

  // Too-fast submit (< 2.5s after form render) is almost certainly a bot.
  const startedAt = Number(input.formStartedAt);
  if (Number.isFinite(startedAt) && startedAt > 0 && Date.now() - startedAt < 2500) {
    return json({ error: { message: "Please wait a moment and submit again." } }, 429);
  }

  const { data, errors } = validate(input);
  if (errors.length) {
    return json(
      { error: { message: "Please check the highlighted fields and try again.", fields: errors } },
      422,
    );
  }

  const ip = request.headers.get("cf-connecting-ip") || "unknown";
  const ipHash = await sha256Hex(`medibridge:${ip}`);

  // Idempotency: a double-click / retry with the same clientRequestId
  // returns the original reference instead of creating a duplicate row.
  const existing = await env.DB.prepare(
    "SELECT reference_number, email_notifications_sent FROM public_enquiries WHERE client_request_id = ?",
  ).bind(data.clientRequestId).first();
  if (existing) {
    return json({
      referenceNumber: existing.reference_number,
      emailNotificationsSent: existing.email_notifications_sent === 1,
      saved: true,
      duplicate: true,
    }, 201);
  }

  // Basic rate limits (D1 counts; no raw IP is stored).
  const hourAgo = new Date(Date.now() - 60 * 60 * 1000).toISOString();
  const dayAgo = new Date(Date.now() - 24 * 60 * 60 * 1000).toISOString();
  const ipCount = await env.DB.prepare(
    "SELECT COUNT(*) AS n FROM public_enquiries WHERE ip_hash = ? AND created_at >= ?",
  ).bind(ipHash, hourAgo).first();
  if ((ipCount?.n ?? 0) >= RATE_LIMIT_PER_IP_PER_HOUR) {
    return json({ error: { message: "Too many enquiries from this connection. Please try again later." } }, 429);
  }
  const emailCount = await env.DB.prepare(
    "SELECT COUNT(*) AS n FROM public_enquiries WHERE email = ? AND created_at >= ?",
  ).bind(data.email, dayAgo).first();
  if ((emailCount?.n ?? 0) >= RATE_LIMIT_PER_EMAIL_PER_DAY) {
    return json({ error: { message: "We already received your enquiry today. Our team will follow up." } }, 429);
  }

  // 1) Save FIRST. Mail problems must never lose an enquiry.
  const createdAt = new Date().toISOString();
  let referenceNumber = "";
  let saved = false;
  for (let attempt = 0; attempt < 3 && !saved; attempt++) {
    referenceNumber = makeReference();
    try {
      await env.DB.prepare(
        `INSERT INTO public_enquiries
           (reference_number, client_request_id, name, email, country, phone,
            treatment_id, preferred_city, message, consent_to_process,
            consultation_method, travel_timeline, sharing_consent,
            sharing_consent_notice_version, sharing_consent_at,
            status, mail_status, ip_hash, created_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, 'public-enquiry-v1',
                 CASE WHEN ? = 1 THEN ? ELSE NULL END, 'SUBMITTED', 'PENDING', ?, ?)`,
      ).bind(
        referenceNumber,
        data.clientRequestId || null,
        data.name,
        data.email,
        data.country,
        data.phone,
        data.treatmentId,
        data.preferredCity,
        data.message,
        data.consultationMethod,
        data.travelTimeline,
        data.consentToShareWithHospital ? 1 : 0,
        data.consentToShareWithHospital ? 1 : 0,
        createdAt,
        ipHash,
        createdAt,
      ).run();
      saved = true;
    } catch (error) {
      if (data.clientRequestId && String(error?.message || error).includes("public_enquiries.client_request_id")) {
        const duplicate = await env.DB.prepare(
          "SELECT reference_number, email_notifications_sent FROM public_enquiries WHERE client_request_id = ?",
        ).bind(data.clientRequestId).first();
        if (duplicate) {
          return json({
            referenceNumber: duplicate.reference_number,
            emailNotificationsSent: duplicate.email_notifications_sent === 1,
            saved: true,
            duplicate: true,
          }, 201);
        }
      }
      // Retry only on reference-number collision; anything else is a real failure.
      if (!String(error?.message || error).includes("reference_number")) throw error;
    }
  }
  if (!saved) {
    return json({ error: { message: "Could not save your enquiry. Please try again." } }, 500);
  }

  // 2) Then mail: team notification + patient confirmation.
  const teamEmail = env.TEAM_EMAIL || "care.medibridgeindia@gmail.com";
  let teamStatus = "NOT_CONFIGURED";
  let patientStatus = "NOT_CONFIGURED";
  let mailError = "";

  const canCloudflareMail = Boolean(env.CF_EMAIL_TOKEN && env.CF_ACCOUNT_ID && env.MAIL_FROM);
  const canResendMail = Boolean(env.RESEND_API_KEY && env.MAIL_FROM);
  const canAppsScriptMail = Boolean(env.APPS_SCRIPT_URL && env.APPS_SCRIPT_SECRET);
  if (canCloudflareMail || canResendMail || canAppsScriptMail) {
    const rows = [
      ["Reference", referenceNumber],
      ["Name", data.name],
      ["Email", data.email],
      ["Country", data.country],
      ["Phone / WhatsApp", data.phone],
      ["Treatment area", data.treatmentId],
      ["Preferred city", data.preferredCity],
      ["Preferred consultation method", data.consultationMethod],
      ["Expected travel timeline", data.travelTimeline],
      ["Permission for hospital sharing", data.consentToShareWithHospital ? "Granted" : "Not granted"],
      ["Message", data.message],
      ["Submitted (IST)", formatSubmittedIst(createdAt)],
    ];
    const teamText = rows.map(([k, v]) => `${k}: ${v}`).join("\n");
    const teamHtml = `<h2>New MediBridge India enquiry ${escapeHtml(referenceNumber)}</h2>`
      + "<table cellpadding=\"6\" cellspacing=\"0\" border=\"1\">"
      + rows.map(([k, v]) => `<tr><td><strong>${escapeHtml(k)}</strong></td><td>${escapeHtml(v)}</td></tr>`).join("")
      + "</table><p>Reply to this email to respond to the patient.</p>";

    try {
      const sendTeam = canCloudflareMail ? sendCloudflareMail : sendResendMail;
      await sendTeam(env, {
        to: teamEmail,
        replyTo: data.email,
        subject: `New enquiry ${referenceNumber} — ${data.treatmentId} (${data.country})`,
        text: teamText,
        html: teamHtml,
      });
      teamStatus = "SENT";
    } catch (error) {
      teamStatus = "FAILED";
      mailError = String(error?.message || error).slice(0, 500);
    }

    const patientText = [
      `Hello ${data.name},`,
      "",
      "Thank you for contacting MediBridge India. We have received your enquiry.",
      `Your reference number is ${referenceNumber}. Please keep it for future communication.`,
      "",
      "Our coordination team will review your enquiry and follow up by email or WhatsApp.",
      "MediBridge India helps coordinate communication and travel planning; we do not provide",
      "medical advice, diagnosis, or treatment recommendations. For urgent medical help,",
      "contact your local emergency services.",
      "",
      "— MediBridge India",
      `https://${env.SITE_DOMAIN || "medibridgeindia.dpdns.org"}`,
    ].join("\n");
    const patientHtml = `<p>Hello ${escapeHtml(data.name)},</p>`
      + "<p>Thank you for contacting <strong>MediBridge India</strong>. We have received your enquiry.</p>"
      + `<p>Your reference number is <strong>${escapeHtml(referenceNumber)}</strong>. `
      + "Please keep it for future communication.</p>"
      + "<p>Our coordination team will review your enquiry and follow up by email or WhatsApp. "
      + "MediBridge India helps coordinate communication and travel planning; we do not provide "
      + "medical advice, diagnosis, or treatment recommendations. For urgent medical help, "
      + "contact your local emergency services.</p>"
      + `<p>— MediBridge India<br>https://${env.SITE_DOMAIN || "medibridgeindia.dpdns.org"}</p>`;

    try {
      if (!canAppsScriptMail && !canResendMail) throw new Error("Patient confirmation mail not configured yet.");
      const patientMail = {
        to: data.email,
        replyTo: teamEmail,
        subject: `We received your enquiry — ${referenceNumber} | MediBridge India`,
        text: patientText,
        html: patientHtml,
      };
      if (canAppsScriptMail) await sendAppsScriptMail(env, patientMail);
      else await sendResendMail(env, patientMail);
      patientStatus = "SENT";
    } catch (error) {
      patientStatus = (canAppsScriptMail || canResendMail) ? "FAILED" : "NOT_CONFIGURED";
      mailError = (mailError + " | " + String(error?.message || error)).slice(0, 500);
    }
  }

  const emailNotificationsSent = teamStatus === "SENT";
  const mailStatus = teamStatus === "SENT" && patientStatus === "SENT"
    ? "SENT"
    : teamStatus === "SENT"
      ? "TEAM_SENT_PATIENT_PENDING"
      : (teamStatus === "NOT_CONFIGURED" ? "NOT_CONFIGURED" : "PARTIAL_OR_FAILED");

  await env.DB.prepare(
    `UPDATE public_enquiries
        SET mail_status = ?, team_mail_status = ?, patient_mail_status = ?,
            email_notifications_sent = ?, mail_error = ?
      WHERE reference_number = ?`,
  ).bind(
    mailStatus,
    teamStatus,
    patientStatus,
    emailNotificationsSent ? 1 : 0,
    mailError || null,
    referenceNumber,
  ).run();

  return json({
    referenceNumber,
    emailNotificationsSent,
    whatsappNotificationsSent: false,
    saved: true,
  }, 201);
}

export function onRequest() {
  return json({ error: { message: "Method not allowed." } }, 405);
}
