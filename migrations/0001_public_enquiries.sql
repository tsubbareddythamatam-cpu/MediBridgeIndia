-- MediBridge India — public enquiries (Cloudflare D1)
-- Apply in D1 dashboard Console, or: wrangler d1 migrations apply medibridge-enquiries --remote

CREATE TABLE IF NOT EXISTS public_enquiries (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  reference_number TEXT NOT NULL UNIQUE,
  client_request_id TEXT UNIQUE,
  name TEXT NOT NULL,
  email TEXT NOT NULL,
  country TEXT NOT NULL,
  phone TEXT NOT NULL,
  treatment_id TEXT NOT NULL,
  preferred_city TEXT NOT NULL,
  message TEXT NOT NULL,
  consent_to_process INTEGER NOT NULL DEFAULT 1,
  status TEXT NOT NULL DEFAULT 'SUBMITTED',
  mail_status TEXT NOT NULL DEFAULT 'PENDING',
  team_mail_status TEXT,
  patient_mail_status TEXT,
  email_notifications_sent INTEGER NOT NULL DEFAULT 0,
  mail_error TEXT,
  ip_hash TEXT,
  created_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_public_enquiries_created_at
  ON public_enquiries (created_at);
CREATE INDEX IF NOT EXISTS idx_public_enquiries_email_created
  ON public_enquiries (email, created_at);
CREATE INDEX IF NOT EXISTS idx_public_enquiries_ip_created
  ON public_enquiries (ip_hash, created_at);
CREATE INDEX IF NOT EXISTS idx_public_enquiries_status
  ON public_enquiries (status, created_at);
