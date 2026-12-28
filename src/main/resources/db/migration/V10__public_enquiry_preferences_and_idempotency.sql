ALTER TABLE public_enquiries
    ADD COLUMN client_request_id VARCHAR(36),
    ADD COLUMN consultation_method VARCHAR(40) NOT NULL DEFAULT 'UNSPECIFIED',
    ADD COLUMN travel_timeline VARCHAR(40) NOT NULL DEFAULT 'UNSPECIFIED',
    ADD COLUMN sharing_consent BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN sharing_consent_notice_version VARCHAR(40) NOT NULL DEFAULT 'public-enquiry-v1',
    ADD COLUMN sharing_consent_at DATETIME(6),
    ADD COLUMN email_notifications_sent BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN whatsapp_notifications_sent BOOLEAN NOT NULL DEFAULT FALSE;

CREATE UNIQUE INDEX uq_public_enquiries_client_request_id
    ON public_enquiries(client_request_id);
