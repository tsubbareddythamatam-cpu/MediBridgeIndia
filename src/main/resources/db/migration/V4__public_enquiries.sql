INSERT INTO treatments(id,name,category) VALUES
    ('treatment-mbi-heart','Heart care (Cardiology)','Cardiology'),
    ('treatment-mbi-cancer','Cancer care (Oncology)','Oncology'),
    ('treatment-mbi-orthopaedics','Orthopaedic care','Orthopaedics'),
    ('treatment-mbi-ivf','IVF and fertility care','IVF'),
    ('treatment-mbi-kidney','Kidney care (Nephrology)','Nephrology'),
    ('treatment-mbi-eye','Eye care (Ophthalmology)','Ophthalmology')
ON DUPLICATE KEY UPDATE name=VALUES(name),category=VALUES(category);

CREATE TABLE public_enquiries (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    reference_number VARCHAR(40) NOT NULL UNIQUE,
    patient_name VARCHAR(120) NOT NULL,
    country VARCHAR(40) NOT NULL,
    phone VARCHAR(25) NOT NULL,
    treatment_id VARCHAR(50) NOT NULL,
    message VARCHAR(1000) NOT NULL,
    processing_consent BOOLEAN NOT NULL,
    consent_notice_version VARCHAR(40) NOT NULL,
    processing_consent_at DATETIME(6) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'NEW',
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_public_enquiries_treatment FOREIGN KEY (treatment_id) REFERENCES treatments(id),
    CONSTRAINT chk_public_enquiry_consent CHECK (processing_consent = TRUE),
    CONSTRAINT chk_public_enquiry_status CHECK (status IN ('NEW','CONTACTED','CLOSED'))
);

CREATE INDEX idx_public_enquiries_status_created ON public_enquiries(status, created_at);
