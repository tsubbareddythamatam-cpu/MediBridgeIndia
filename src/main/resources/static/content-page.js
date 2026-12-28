(() => {
  const slug = decodeURIComponent(location.pathname.split("/").pop() || "");
  const title = document.querySelector("#pageTitle");
  const summary = document.querySelector("#pageSummary");
  const body = document.querySelector("#pageBody");
  async function load() {
    if (!slug) throw new Error("A guide identifier is required.");
    const response = await fetch(`/api/v1/content/pages/${encodeURIComponent(slug)}`);
    const result = await response.json();
    if (!response.ok) throw new Error(result?.error?.message || "Published guide was not found.");
    const page = result.page;
    if (page.contentType !== "COUNTRY_GUIDE") throw new Error("This guide is not available.");
    title.textContent = page.title;
    summary.textContent = page.summary;
    body.textContent = page.body;
    document.title = page.seoTitle || `${page.title} | MediBridge India`;
    document.querySelector('meta[name="description"]').content = page.seoDescription || page.summary;
    document.querySelector('meta[name="robots"]').content = "index,follow";
    const canonical = document.createElement("link");
    canonical.rel = "canonical";
    canonical.href = `${location.origin}${location.pathname}`;
    document.head.append(canonical);
  }
  load().catch(error => {
    title.textContent = "Guide unavailable";
    summary.textContent = error.message;
  });
})();
