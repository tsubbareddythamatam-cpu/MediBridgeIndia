CREATE TABLE referrals (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    reference_number VARCHAR(40) NOT NULL UNIQUE,
    enquiry_id VARCHAR(36) NOT NULL UNIQUE,
    patient_user_id VARCHAR(36),
    hospital_id VARCHAR(50),
    treatment_id VARCHAR(50) NOT NULL,
    coordinator_user_id VARCHAR(36),
    status VARCHAR(40) NOT NULL,
    consent_at DATETIME(6),
    consent_notice_version VARCHAR(40),
    referred_at DATETIME(6),
    estimate_status VARCHAR(20) NOT NULL DEFAULT 'NOT_STARTED',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_referral_enquiry FOREIGN KEY (enquiry_id) REFERENCES enquiries(id) ON DELETE CASCADE,
    CONSTRAINT fk_referral_patient FOREIGN KEY (patient_user_id) REFERENCES user_accounts(id),
    CONSTRAINT fk_referral_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id),
    CONSTRAINT fk_referral_treatment FOREIGN KEY (treatment_id) REFERENCES treatments(id),
    CONSTRAINT fk_referral_coordinator FOREIGN KEY (coordinator_user_id) REFERENCES user_accounts(id),
    CONSTRAINT chk_referral_status CHECK (
        status IN ('NEW','CONTACTED','CONSENT_RECEIVED','REFERRED_TO_HOSPITAL','HOSPITAL_REVIEW',
          'ESTIMATE_RECEIVED','PATIENT_DECISION','TRAVEL_PLANNING','TREATMENT_IN_PROGRESS',
          'FOLLOW_UP','CLOSED','ON_HOLD','CANCELLED','REJECTED')),
    CONSTRAINT chk_referral_estimate_status CHECK (
        estimate_status IN ('NOT_STARTED','PENDING','RECEIVED'))
);

CREATE INDEX idx_referrals_status ON referrals(status, updated_at);
CREATE INDEX idx_referrals_patient ON referrals(patient_user_id, created_at);
CREATE INDEX idx_referrals_coordinator ON referrals(coordinator_user_id, status);
CREATE INDEX idx_referrals_hospital ON referrals(hospital_id, status);

CREATE TABLE referral_history (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    referral_id VARCHAR(36) NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    previous_status VARCHAR(40),
    new_status VARCHAR(40) NOT NULL,
    actor_user_id VARCHAR(36),
    actor_role VARCHAR(30) NOT NULL,
    note VARCHAR(240) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_referral_history_referral FOREIGN KEY (referral_id) REFERENCES referrals(id) ON DELETE CASCADE,
    CONSTRAINT fk_referral_history_actor FOREIGN KEY (actor_user_id) REFERENCES user_accounts(id)
);

CREATE INDEX idx_referral_history_order ON referral_history(referral_id, occurred_at);

INSERT INTO referrals (
    id, reference_number, enquiry_id, patient_user_id, hospital_id, treatment_id, status,
    consent_at, consent_notice_version, referred_at, estimate_status, created_at, updated_at
)
SELECT
    UUID(),
    CONCAT('RF-', YEAR(e.created_at), '-', UPPER(SUBSTRING(REPLACE(UUID(), '-', ''), 1, 8))),
    e.id,
    e.owner_user_id,
    CASE WHEN e.sharing_consent = TRUE AND e.assigned_hospital_id IS NOT NULL
         THEN e.assigned_hospital_id ELSE NULL END,
    e.treatment_id,
    CASE
        WHEN e.status = 'CANCELLED' THEN 'CANCELLED'
        WHEN e.status = 'DECLINED' THEN 'REJECTED'
        WHEN e.status = 'COMPLETED' THEN 'CLOSED'
        WHEN e.status IN ('ON_HOLD','NEEDS_MORE_INFORMATION') THEN 'ON_HOLD'
        WHEN e.status = 'TREATMENT_IN_PROGRESS' THEN 'TREATMENT_IN_PROGRESS'
        WHEN e.status IN ('ARRIVED','TRAVEL_COORDINATION','APPOINTMENT_PLANNED','PATIENT_CONFIRMED') THEN 'TRAVEL_PLANNING'
        WHEN e.status = 'PATIENT_DECISION_PENDING' THEN 'PATIENT_DECISION'
        WHEN e.status = 'ESTIMATE_RECEIVED' THEN 'ESTIMATE_RECEIVED'
        WHEN e.status IN ('OPINION_RECEIVED','HOSPITAL_REVIEWING') THEN 'HOSPITAL_REVIEW'
        WHEN e.status = 'SENT_TO_HOSPITAL' THEN 'REFERRED_TO_HOSPITAL'
        WHEN e.sharing_consent = TRUE THEN 'CONSENT_RECEIVED'
        WHEN e.status IN ('UNDER_REVIEW','CONSENT_VERIFIED') THEN 'CONTACTED'
        ELSE 'NEW'
    END,
    CASE WHEN e.sharing_consent = TRUE THEN e.sharing_consent_at ELSE NULL END,
    CASE WHEN e.sharing_consent = TRUE THEN 'medibridge-1.0' ELSE NULL END,
    (SELECT MIN(h.occurred_at) FROM enquiry_status_history h
     WHERE h.enquiry_id=e.id AND h.new_status='SENT_TO_HOSPITAL'),
    CASE
        WHEN e.estimate_reference IS NOT NULL THEN 'RECEIVED'
        WHEN e.assigned_hospital_id IS NOT NULL THEN 'PENDING'
        ELSE 'NOT_STARTED'
    END,
    e.created_at,
    e.created_at
FROM enquiries e;

INSERT INTO referral_history (
    id, referral_id, event_type, previous_status, new_status, actor_role, note, occurred_at
)
SELECT UUID(), r.id, 'MIGRATED', NULL, r.status, 'SYSTEM',
       'Referral status mapped from the existing enquiry workflow during migration.',
       r.created_at
FROM referrals r;
