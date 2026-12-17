# WhatsApp Configuration - MediBridge India

## Meta Business setup
1. Meta Business Suite: business "MediBridge India" - fill legal name, address, phone, website.
2. WhatsApp Manager: create WhatsApp Business Account, add phone number, set display name "MediBridge India".
3. developers.facebook.com: create app, add WhatsApp product, get Phone Number ID and Access Token.
4. Create utility templates (English):
   - medibridge_enquiry_confirmation: Hello {{1}}, we received your enquiry (reference {{2}}). Our team will follow up. Do not send medical records. For emergencies, contact local emergency services. Reply STOP to opt out.
   - medibridge_new_enquiry: New enquiry from {{1}} ({{2}}). Reference: {{3}}. Review it in the MediBridgeIndia staff workspace.
5. Set environment variables from .env.example. Never commit tokens.
