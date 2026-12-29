(() => {
  const kind = document.body.dataset.providerKind;
  const queryId = new URLSearchParams(location.search).get("id");
  const pathId = location.pathname.split("/").pop();
  const id = queryId || (pathId && !pathId.endsWith(".html") ? decodeURIComponent(pathId) : "");
  const title = document.querySelector("#profileTitle");
  const intro = document.querySelector("#profileIntro");
  const details = document.querySelector("#profileDetails");
  const profileSection = document.querySelector(".sub-hero");
  function showError(message) {
    title.textContent = "Profile unavailable";
    intro.textContent = message;
    profileSection.setAttribute("aria-busy", "false");
  }
  function addDetail(label, value) {
    if (!value || (Array.isArray(value) && !value.length)) return;
    const row = document.createElement("p");
    const strong = document.createElement("strong");
    strong.textContent = `${label}: `;
    row.append(strong, document.createTextNode(Array.isArray(value) ? value.join(", ") : value));
    details.append(row);
  }
  async function load() {
    if (!id) return showError("A profile identifier is required. Browse the verified directory to select a profile.");
    const endpoint = kind === "doctor" ? `/api/v1/doctors/${encodeURIComponent(id)}` : `/api/v1/hospitals/${encodeURIComponent(id)}`;
    const response = await fetch(endpoint, { headers: { accept: "application/json" } });
    const result = await response.json();
    if (!response.ok) return showError(result?.error?.message || "This verified profile is not available.");
    const profile = result[kind];
    title.textContent = profile.name;
    intro.textContent = kind === "doctor"
      ? `${profile.specialty} · ${profile.experienceYears} years of experience`
      : `${profile.city}, ${profile.country} · Verified directory listing`;
    if (kind === "doctor") {
      addDetail("Qualifications", profile.qualifications);
      addDetail("Languages", profile.languages);
      addDetail("Consultation availability", profile.consultationAvailability);
      const hospitalsResponse = await fetch("/api/v1/hospitals");
      if (!hospitalsResponse.ok) throw new Error("Hospital information is temporarily unavailable.");
      const hospitals = await hospitalsResponse.json();
      const hospital = hospitals.hospitals.find(item => item.id === profile.hospitalId);
      addDetail("Hospital association", hospital ? `${hospital.name} · ${hospital.city}` : "");
    } else {
      addDetail("Location", `${profile.city}, ${profile.country}`);
      addDetail("Address", profile.address);
      addDetail("Specialties", profile.specialties);
      addDetail("Facilities", profile.facilities);
      addDetail("Accreditations", profile.accreditations);
      addDetail("International patient department", profile.internationalPatientDepartment ? "Available" : "");
      addDetail("Verified contact email", profile.verifiedContactEmail);
      addDetail("Verified contact phone", profile.verifiedContactPhone);
    }
    profileSection.setAttribute("aria-busy", "false");
    document.querySelector('meta[name="robots"]').content = "index,follow";
    let canonical = document.querySelector('link[rel="canonical"]');
    if (!canonical) {
      canonical = document.createElement("link");
      canonical.rel = "canonical";
      document.head.append(canonical);
    }
    canonical.href = `${location.origin}${location.pathname}`;
    document.title = `${profile.name} | MediBridge India`;
  }
  load().catch(error => {
    console.error("Could not load provider profile", error);
    showError("Profile information is temporarily unavailable. Please try again later.");
  });
})();
