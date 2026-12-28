ALTER TABLE public_enquiries
  ADD COLUMN consultation_method TEXT NOT NULL DEFAULT 'UNSPECIFIED';

ALTER TABLE public_enquiries
  ADD COLUMN travel_timeline TEXT NOT NULL DEFAULT 'UNSPECIFIED';

ALTER TABLE public_enquiries
  ADD COLUMN sharing_consent INTEGER NOT NULL DEFAULT 0;

ALTER TABLE public_enquiries
  ADD COLUMN sharing_consent_notice_version TEXT NOT NULL DEFAULT 'public-enquiry-v1';

ALTER TABLE public_enquiries
  ADD COLUMN sharing_consent_at TEXT;

ALTER TABLE public_enquiries
  ADD COLUMN whatsapp_notifications_sent INTEGER NOT NULL DEFAULT 0;
