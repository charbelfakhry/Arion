// Removes the loading mark once Flutter paints. A file, not an inline script, so the page's
// Content-Security-Policy can forbid inline scripts outright.
window.addEventListener('flutter-first-frame', () => document.getElementById('loading')?.remove());
