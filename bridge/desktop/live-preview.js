let previous;

async function checkPreview() {
  if (!document.hidden) {
    try {
      const response = await fetch("/__preview/revision", { cache: "no-store" });
      if (!response.ok) return;
      const latest = await response.json();
      if (previous) {
        if (latest.page !== previous.page) {
          const currentView = document.getElementById("navigation")?.dataset.active;
          if (currentView) history.replaceState(null, "", "#" + currentView);
          location.reload();
          return;
        }
        for (const stylesheet of document.querySelectorAll('link[rel="stylesheet"]')) {
          const url = new URL(stylesheet.href);
          if (latest.styles[url.pathname] === previous.styles[url.pathname]) continue;
          url.searchParams.set("v", latest.styles[url.pathname]);
          stylesheet.href = url;
        }
      }
      previous = latest;
    } catch { /* An editor may replace a file between two writes. Try again. */ }
  }
}

async function monitor() {
  await checkPreview();
  setTimeout(monitor, 750);
}

void monitor();
