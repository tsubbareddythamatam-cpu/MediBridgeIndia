(() => {
  const page = document.body.dataset.page;
  const main = document.querySelector("main");
  const items = {
    about: ["About MediBridge India", "We help international patients coordinate enquiries and practical next steps with healthcare providers in India. We do not provide clinical advice, diagnosis, treatment, or guaranteed outcomes.", "Our role", "Coordinate communication, explain process steps, and help patients request information. Hospitals make all clinical decisions and provide their own estimates."],
    treatments: ["Treatments", "Browse treatment categories currently available for coordination. Hospital recommendations depend on each provider’s independent review.", "Available categories", ""],
    hospitals: ["Verified hospitals", "Only providers with verified records are listed here. A listing is not a clinical recommendation or guarantee of availability.", "Partner directory", ""],
    doctors: ["Find a doctor", "Doctor profiles appear only after credentials and publication permission are verified.", "Verified profiles", ""],
    countries: ["Country guides", "Start with general coordination information for patients travelling to India. Confirm current entry and visa requirements through official government sources.", "Guides", ""],
    services: ["Patient services", "Ask about coordination support for hospital communication, medical travel planning, interpretation coordination, and follow-up.", "Support", "Availability is confirmed individually. MediBridge India is not a medical provider."],
    home: ["Home healthcare", "Request information about home nursing, doctor visits, physiotherapy, sample collection, elderly care, or post-surgery follow-up in Hyderabad.", "Availability", "Services and providers are not yet listed as verified in this directory. Submit a coordination enquiry and the team can confirm whether a service is available. This page does not place a clinical booking."],
    contact: ["Contact MediBridge India", "For non-urgent care coordination, submit an enquiry and the team will follow up. Do not send medical records through the public form.", "Get in touch", "The service is not monitored for emergencies. Contact local emergency services for urgent care."]
  };
  const [title, intro, section, extra] = items[page] || items.about;
  const safe = value => String(value).replace(/[&<>"']/g, ch => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[ch]));
  main.innerHTML = `<section class="sub-hero"><p class="eyebrow">MEDIBRIDGE INDIA · CARE COORDINATION</p><h1>${safe(title)}</h1><p>${safe(intro)}</p><a class="button" href="/#enquiryFormSection">Get Free Treatment Assistance</a></section><section><h2>${safe(section)}</h2><div id="catalog" class="grid"></div>${extra ? `<p class="empty">${safe(extra)}</p>` : ""}</section>`;
  const catalog = document.querySelector("#catalog");
  catalog.setAttribute("aria-live", "polite");
  catalog.setAttribute("aria-busy", "true");
  catalog.innerHTML = '<p class="catalog-state catalog-loading" role="status">Loading directory information…</p>';
  function card(titleText, detail, href) {
    if (catalog.querySelector(".catalog-loading")) catalog.replaceChildren();
    const node = document.createElement("article");
    node.className = "card";
    const heading = document.createElement("h3");
    heading.textContent = titleText;
    const copy = document.createElement("p");
    copy.textContent = detail;
    node.append(heading, copy);
    if (href) {
      const link = document.createElement("a");
      link.href = href;
      link.textContent = "Learn more";
      node.append(link);
    }
    catalog.append(node);
  }
  async function load() {
    if (page === "treatments") {
      const result = await (await fetch("/api/v1/treatments")).json();
      if (result.treatments.length) {
        result.treatments.forEach(treatment => card(treatment.name, treatment.category, `/#enquiryFormSection`));
      } else {
        catalog.innerHTML = '<p class="empty">Treatment categories are not available right now.</p>';
      }
    } else if (page === "hospitals") {
      const result = await (await fetch("/api/v1/hospitals")).json();
      result.hospitals.forEach(hospital => card(hospital.name, `${hospital.city}, ${hospital.country} · Verified listing`, `/hospital/${encodeURIComponent(hospital.id)}`));
      if (!result.hospitals.length) catalog.innerHTML = '<p class="empty">There are no verified hospital profiles available for public listing yet.</p>';
    } else if (page === "doctors") {
      const result = await (await fetch("/api/v1/doctors")).json();
      result.doctors.forEach(doctor => card(
        doctor.name,
        `${doctor.specialty} · ${doctor.experienceYears} years · Verified profile`,
        `/doctor/${encodeURIComponent(doctor.id)}`
      ));
      if (!result.doctors.length) catalog.innerHTML = '<p class="empty">There are no verified doctor profiles available for public listing yet. Profiles are published only after credential and permission checks.</p>';
    } else if (page === "countries") {
      const result = await (await fetch("/api/v1/content/pages?type=COUNTRY_GUIDE")).json();
      result.pages.forEach(guide => card(guide.title, guide.summary, `/country-guide/${encodeURIComponent(guide.slug)}`));
      if (!result.pages.length) catalog.innerHTML = '<p class="empty">Country guides are being prepared and will appear here after editorial review.</p>';
    } else if (page === "home") {
      ["Nursing","Doctor home visits","Physiotherapy","Home sample collection","Elderly care","Post-surgery follow-up"].forEach(name => card(name,"Request coordination information; availability and provider credentials must be confirmed before booking."));
    } else if (page === "services") {
      ["Hospital communication","Medical travel planning","Language coordination","Follow-up coordination"].forEach(name => card(name,"Availability and any charges are confirmed individually."));
    } else if (page === "contact") {
      card("Email","care@medibridge-india.com","mailto:care@medibridge-india.com");
    } else {
      card("Coordination, not clinical care","We facilitate communication. Treating providers decide diagnosis, treatment, admission, and costs.");
    }
  }
  load().then(() => {
    catalog.setAttribute("aria-busy", "false");
  }).catch(error => {
    console.error("Could not load directory data", error);
    catalog.setAttribute("aria-busy", "false");
    catalog.innerHTML = '<p class="empty catalog-state" role="status">Directory information is temporarily unavailable. Please try again later.</p>';
  });
})();
