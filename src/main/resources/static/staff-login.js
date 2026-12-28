(() => {
  const notice = document.querySelector("#staffNotice");
  const params = new URLSearchParams(location.search);
  const form = document.querySelector("#mfaForm");
  const google = document.querySelector("#googleStaffLogin");
  let csrfToken = "";
  function show(message, error = false) {
    notice.textContent = message;
    notice.classList.toggle("error", error);
    notice.hidden = false;
  }
  async function getCsrf() {
    const response = await fetch("/api/v1/auth/csrf", { credentials: "same-origin" });
    if (!response.ok) throw new Error("Could not initialize secure sign-in. Reload this page.");
    csrfToken = (await response.json()).token;
  }
  if (params.get("mfa") === "required") {
    form.hidden = false;
    google.hidden = true;
    document.querySelector("#staffNotice").hidden = false;
    notice.textContent = "Enter the one-time code sent to your provisioned staff email.";
    getCsrf().catch(error => show(error.message, true));
  }
  form.addEventListener("submit", async event => {
    event.preventDefault();
    try {
      if (!csrfToken) await getCsrf();
      const code = new FormData(form).get("code");
      const response = await fetch("/api/v1/auth/otp/mfa/verify", {
        method: "POST",
        credentials: "same-origin",
        headers: { "content-type": "application/json", "X-XSRF-TOKEN": csrfToken },
        body: JSON.stringify({ code })
      });
      const result = await response.json().catch(() => ({}));
      if (!response.ok) throw new Error(result?.error?.message || "Code verification failed.");
      location.assign("/staff.html");
    } catch (error) { show(error.message, true); }
  });
  if (params.has("authError")) show("Staff sign-in could not be completed. Contact the administrator.", true);
})();
