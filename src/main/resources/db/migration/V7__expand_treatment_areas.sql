INSERT INTO treatments(id,name,category) VALUES
    ('treatment-mbi-neurology','Neurology care','Neurology'),
    ('treatment-mbi-gastroenterology','Digestive and liver care','Gastroenterology'),
    ('treatment-mbi-urology','Urology care','Urology'),
    ('treatment-mbi-pulmonology','Lung and respiratory care','Pulmonology'),
    ('treatment-mbi-dental','Dental care','Dental'),
    ('treatment-mbi-dermatology','Skin care','Dermatology'),
    ('treatment-mbi-ent','Ear, nose and throat care','ENT'),
    ('treatment-mbi-transplant','Organ transplant care','Transplant'),
    ('treatment-mbi-general-surgery','General surgery','General Surgery'),
    ('treatment-mbi-pediatrics','Child health care','Pediatrics'),
    ('treatment-mbi-liver','Liver care','Hepatology'),
    ('treatment-mbi-weight-loss','Weight-loss surgery','Bariatric Surgery')
ON DUPLICATE KEY UPDATE name=VALUES(name),category=VALUES(category);
